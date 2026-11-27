import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
import { Observable } from 'rxjs';

import { AdminTournamentService } from '../services/admin-tournament.service';
import {
  AdminEntry,
  AdminEvent,
  AdminTable,
  AdminTournamentDetail,
  AdminWaiting,
  entryStatusLabel,
  isInProgress,
  isOver,
  isPlaying,
  ordinal,
  statusLabel,
  typeLabel,
} from '../model/tournament';
import { AdminConfirmDialogComponent, AdminConfirmation } from './admin-confirm-dialog.component';
import { ADMIN_PAGE_STYLES } from './admin-page.styles';

/** How often a tournament in progress is read again; one that is not moves rarely. */
const LIVE_REFRESH_MS = 5_000;
const IDLE_REFRESH_MS = 20_000;

export type AdminTab = 'overview' | 'entries' | 'waitlist' | 'tables' | 'results' | 'events' | 'audit';

/** An action waiting for the administrator to confirm it, and give a reason. */
export interface PendingAction {
  title: string;
  message: string;
  confirmLabel: string;
  danger: boolean;
  reasonRequired: boolean;
  valueLabel?: string;
  valueMin?: number;
  initialValue?: number | null;
  /** What the action did, for the banner afterwards. */
  done: string;
  run: (confirmation: AdminConfirmation) => Observable<void>;
}

const ACTIVE_ENTRY = ['REGISTERED', 'PLAYING', 'AWAITING_REBUY'];

/**
 * One tournament, in full, for administrators: its settings and lifecycle, the entrants and
 * the waiting list, the live tables seat by seat, the registration and rebuy periods, the
 * results, the event log and the audit trail -- and the exceptional controls (disqualify,
 * correct a chip error, void a hand, run the director after an interruption).
 *
 * Nothing here changes chips or prizes directly. Each control is one call to the
 * administration API, which validates it, does it in one transaction, records it in the
 * audit log with the reason given, and refuses it when the tournament's state does not
 * allow it (a chip correction mid-hand, say).
 */
@Component({
  selector: 'app-admin-tournament-detail',
  standalone: true,
  imports: [DatePipe, DecimalPipe, FormsModule, RouterLink, AdminConfirmDialogComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-detail">
      <a class="muted small" routerLink="/admin/tournaments">← Tournaments</a>

      @if (loadError() && !detail()) {
        <div class="banner danger" role="alert" data-cy="admin-load-error">{{ loadError() }}</div>
      }

      @if (detail(); as d) {
        <header class="page-head">
          <div>
            <h1 data-cy="admin-tournament-name">{{ d.tournament.name }}</h1>
            <p class="muted">
              <span class="status" [attr.data-status]="d.tournament.status" data-cy="admin-status">{{ statusLabel(d.tournament.status) }}</span>
              {{ typeLabel(d.tournament.type) }} · {{ d.tournament.registeredPlayers }} entries
              · {{ d.tournament.playersRemaining }} left · organised by {{ d.tournament.createdByName ?? '—' }}
            </p>
          </div>
          <div class="actions">
            <a class="btn btn-ghost btn-sm" [routerLink]="['/tournaments', d.tournament.id]">Lobby</a>
            @if (inProgress()) {
              <a class="btn btn-ghost btn-sm" [routerLink]="['/tournaments', d.tournament.id, 'play']">Watch</a>
            }
          </div>
        </header>

        @if (notice()) {
          <div class="banner ok" role="status" data-cy="admin-notice">{{ notice() }}</div>
        }
        @if (actionError()) {
          <div class="banner danger" role="alert" data-cy="admin-action-error">{{ actionError() }}
            <button type="button" class="btn-link" (click)="actionError.set(null)">Dismiss</button></div>
        }
        @if (!d.integrity.ok) {
          <div class="banner warning" role="alert" data-cy="admin-integrity-warning">
            Integrity check failed: {{ integrityProblems().join(' ') }}
          </div>
        }

        <!-- Lifecycle -->
        <div class="toolbar" role="toolbar" aria-label="Tournament controls">
          @if (d.tournament.status === 'REGISTERING') {
            <a class="btn btn-secondary btn-sm" routerLink="edit" data-cy="admin-edit">Edit settings</a>
            <button type="button" class="btn btn-primary btn-sm" (click)="askStart()" [disabled]="busy()" data-cy="admin-start">Start now</button>
          }
          @if (isPlaying(d.tournament.status) || d.tournament.status === 'ON_BREAK') {
            <button type="button" class="btn btn-secondary btn-sm" (click)="askPause()" [disabled]="busy()" data-cy="admin-pause">Pause</button>
          }
          @if (d.tournament.status === 'PAUSED') {
            <button type="button" class="btn btn-primary btn-sm" (click)="askResume()" [disabled]="busy()" data-cy="admin-resume">Resume</button>
          }
          @if (inProgress()) {
            <button type="button" class="btn btn-secondary btn-sm" (click)="askRunDirector()" [disabled]="busy()"
              title="Run one round of the tournament director now, after an interruption" data-cy="admin-run-director">Run director</button>
          }
          @if (!over()) {
            <button type="button" class="btn btn-quiet btn-sm danger-text" (click)="askCancel()" [disabled]="busy()" data-cy="admin-cancel">
              Cancel tournament</button>
          }
          <button type="button" class="btn btn-ghost btn-sm" (click)="load()" [disabled]="busy()" data-cy="admin-refresh">Refresh</button>
        </div>

        <nav class="tabs" role="tablist" aria-label="Sections">
          @for (t of tabs; track t.id) {
            <button type="button" role="tab" class="tab" [class.is-active]="tab() === t.id" [attr.aria-selected]="tab() === t.id"
              (click)="tab.set(t.id)" [attr.data-cy]="'admin-tab-' + t.id">
              {{ t.label }}
              @if (t.id === 'entries') { <span class="count">{{ d.entries.length }}</span> }
              @if (t.id === 'waitlist' && d.waitlist.length) { <span class="count">{{ d.waitlist.length }}</span> }
              @if (t.id === 'tables' && d.tables.length) { <span class="count">{{ d.tables.length }}</span> }
            </button>
          }
        </nav>

        @switch (tab()) {
          @case ('overview') {
            <div class="grid">
              <section class="panel" data-cy="admin-settings">
                <h2>Settings</h2>
                <dl class="facts">
                  <div><dt>Buy-in</dt><dd class="numeric">{{ d.tournament.buyIn | number }} play chips</dd></div>
                  <div><dt>Starting stack</dt><dd class="numeric">{{ d.tournament.startingChips | number }}</dd></div>
                  <div><dt>Players</dt><dd>{{ d.tournament.minPlayers }}–{{ d.tournament.maxPlayers }}, {{ d.tournament.seatsPerTable }} a table</dd></div>
                  <div><dt>Levels</dt><dd>{{ d.tournament.levelDurationMinutes }} min · {{ d.tournament.blindLevels.length }} defined</dd></div>
                  <div><dt>Now</dt><dd class="numeric" data-cy="admin-current-level">Level {{ d.tournament.currentLevel }}:
                    {{ d.tournament.currentBlinds.smallBlind | number }}/{{ d.tournament.currentBlinds.bigBlind | number }}
                    @if (d.tournament.currentBlinds.ante > 0) { · BB ante {{ d.tournament.currentBlinds.ante | number }} }</dd></div>
                  <div><dt>Breaks</dt><dd>{{ d.tournament.breakEveryLevels > 0 ? d.tournament.breakDurationMinutes + ' min every ' + d.tournament.breakEveryLevels + ' levels' : 'None' }}</dd></div>
                  <div><dt>Start</dt><dd>{{ d.tournament.startTime ? (d.tournament.startTime | date: 'd MMM y, HH:mm') :
                    d.tournament.scheduledStartTime ? 'Scheduled ' + (d.tournament.scheduledStartTime | date: 'd MMM y, HH:mm') : 'Manual' }}</dd></div>
                  @if (d.tournament.registrationOpensAt) {
                    <div><dt>Registration opens</dt><dd>{{ d.tournament.registrationOpensAt | date: 'd MMM y, HH:mm' }}</dd></div>
                  }
                  <div><dt>Waiting list</dt><dd>{{ d.tournament.waitlistEnabled ? d.waitlist.length + ' waiting' : 'Off' }}</dd></div>
                  <div><dt>Time bank</dt><dd>{{ d.tournament.timeBankSeconds }} s per entry</dd></div>
                  @if (d.tournament.type === 'REENTRY') {
                    <div><dt>Re-entries</dt><dd>Up to {{ d.tournament.maxReentries }} per player</dd></div>
                  }
                  @if (d.tournament.type === 'REBUY') {
                    <div><dt>Rebuys</dt><dd>{{ d.tournament.rebuyAmount | number }}, up to {{ d.tournament.maxRebuys }}, until level {{ d.tournament.rebuyDeadlineLevel }}
                      ({{ d.tournament.totalRebuys }} taken)</dd></div>
                    <div><dt>Add-on</dt><dd>{{ d.tournament.addOnAmount > 0 ? (d.tournament.addOnAmount | number) + ' for ' + (d.tournament.addOnChips | number) + ' (' + d.tournament.totalAddOns + ' taken)' : 'None' }}</dd></div>
                  }
                  @if (d.tournament.description) {
                    <div class="wide"><dt>Description</dt><dd>{{ d.tournament.description }}</dd></div>
                  }
                </dl>
              </section>

              <section class="panel" data-cy="admin-periods">
                <h2>Registration and rebuys</h2>
                <dl class="facts">
                  <div><dt>Late registration</dt><dd data-cy="admin-late-reg">
                    @if (d.tournament.lateRegistrationOpen) { Open, to the end of level {{ d.tournament.lateRegistrationLevels }} }
                    @else if (d.tournament.lateRegistrationLevels > 0) { Closed (was to level {{ d.tournament.lateRegistrationLevels }}) }
                    @else { None }
                  </dd></div>
                  @if (d.tournament.type === 'REBUY') {
                    <div><dt>Rebuy period</dt><dd>{{ d.tournament.rebuyPeriodOpen ? 'Open' : 'Closed' }}</dd></div>
                  }
                  <div><dt>Field</dt><dd data-cy="admin-field-final">{{ d.integrity.fieldFinal ? 'Final' : 'Not final yet: places and payouts are provisional' }}</dd></div>
                  <div><dt>Hand-for-hand</dt><dd>{{ d.tournament.handForHand ? 'On' : 'Off' }}</dd></div>
                </dl>
                <div class="actions">
                  @if (d.tournament.lateRegistrationOpen) {
                    <button type="button" class="btn btn-secondary btn-sm" (click)="askCloseLateRegistration()" [disabled]="busy()"
                      data-cy="admin-close-late-reg">Close late registration</button>
                  }
                  @if (canExtendLateRegistration()) {
                    <button type="button" class="btn btn-secondary btn-sm" (click)="askExtendLateRegistration()" [disabled]="busy()"
                      data-cy="admin-extend-late-reg">Extend late registration</button>
                  }
                  @if (d.tournament.rebuyPeriodOpen) {
                    <button type="button" class="btn btn-secondary btn-sm" (click)="askEndRebuyPeriod()" [disabled]="busy()"
                      data-cy="admin-end-rebuys">End the rebuy period</button>
                  }
                </div>
              </section>

              <section class="panel" data-cy="admin-integrity">
                <h2>Integrity <span class="small" [class.ok]="d.integrity.ok" [class.bad]="!d.integrity.ok">{{ d.integrity.ok ? 'OK' : 'Check' }}</span></h2>
                <dl class="facts">
                  <div><dt>Chips in play</dt><dd class="numeric">{{ d.integrity.chipsAccountedFor | number }} of {{ d.integrity.chipsExpected | number }} expected</dd></div>
                  <div><dt>Prize pool</dt><dd class="numeric">{{ d.integrity.prizePool | number }} · {{ d.tournament.payoutsFinal ? 'final' : 'provisional' }}</dd></div>
                  <div><dt>Prizes awarded</dt><dd class="numeric">{{ d.integrity.prizesAwarded | number }}</dd></div>
                  @if (d.integrity.duplicatePlaces.length) {
                    <div><dt>Duplicate places</dt><dd class="bad">{{ d.integrity.duplicatePlaces.join(', ') }}</dd></div>
                  }
                  @if (d.integrity.missingPlaces.length) {
                    <div><dt>Missing places</dt><dd class="bad">{{ d.integrity.missingPlaces.join(', ') }}</dd></div>
                  }
                </dl>
              </section>

              <section class="panel" data-cy="admin-payouts">
                <h2>Payouts <span class="muted small">{{ d.tournament.paidPositions }} paid</span></h2>
                <div class="rows">
                  @for (p of d.tournament.payouts; track p.position) {
                    <div class="row payout"><span>{{ ordinal(p.position) }}</span><span class="muted">{{ p.percentage }}%</span>
                      <span class="num numeric">{{ p.amount | number }}</span></div>
                  }
                </div>
              </section>
            </div>
          }

          @case ('entries') {
            <section class="panel" data-cy="admin-entries">
              @if (canAddPlayer()) {
                <form class="inline-form" (ngSubmit)="askAddPlayer()">
                  <label class="field-group">
                    <span class="field-label">Register a player by username</span>
                    <input class="form-control" name="username" maxlength="100" [ngModel]="addUsername()"
                      (ngModelChange)="addUsername.set($event)" data-cy="admin-add-username" />
                  </label>
                  <button type="submit" class="btn btn-secondary btn-sm" [disabled]="busy() || !addUsername().trim()" data-cy="admin-add-player">Register</button>
                </form>
              }

              <div class="rows" role="table" aria-label="Entries">
                <div class="row entry head" role="row">
                  <span>Player</span><span>Status</span><span class="num">Chips</span><span class="num">Table</span>
                  <span class="num">Place</span><span class="num">Prize</span><span class="num">Rebuys</span><span></span>
                </div>
                @for (e of d.entries; track e.entryId) {
                  <div class="row entry" role="row" [attr.data-cy]="'admin-entry-' + e.playerName">
                    <span class="name">{{ e.playerName }}@if (e.entryNumber > 1) { <span class="muted small">entry {{ e.entryNumber }}</span> }</span>
                    <span>{{ entryStatusLabel(e.status) }}@if (e.disqualifiedReason) { <span class="muted small" [title]="e.disqualifiedReason">{{ e.disqualifiedReason }}</span> }</span>
                    <span class="num numeric">{{ e.chips | number }}@if (e.pendingChips) { <span class="muted small">+{{ e.pendingChips | number }}</span> }</span>
                    <span class="num numeric">{{ e.tableNumber ?? '—' }}</span>
                    <span class="num numeric">{{ e.finishPosition ? ordinal(e.finishPosition) : '—' }}</span>
                    <span class="num numeric">{{ e.prizeWon ? (e.prizeWon | number) : '—' }}@if (e.prizeWithheld) { <span class="muted small">withheld {{ e.prizeWithheld | number }}</span> }</span>
                    <span class="num numeric">{{ e.rebuysUsed }}/{{ e.addOnsUsed }}</span>
                    <span class="row-actions">
                      @if (d.tournament.status === 'REGISTERING') {
                        <button type="button" class="btn btn-ghost btn-xs" (click)="askRemoveEntry(e)" [disabled]="busy()" data-cy="admin-remove-entry">Remove</button>
                      }
                      @if (inProgress() && isActive(e)) {
                        <button type="button" class="btn btn-ghost btn-xs danger-text" (click)="askDisqualify(e)" [disabled]="busy()" data-cy="admin-disqualify">Disqualify</button>
                      }
                    </span>
                  </div>
                } @empty {
                  <p class="muted small">Nobody has registered yet.</p>
                }
              </div>

              @if (inProgress() && activeEntries().length >= 2) {
                <form class="inline-form transfer" (ngSubmit)="askTransfer()" data-cy="admin-transfer-form">
                  <span class="field-label wide">Correct a chip error: move chips from one entry to another (between hands; the total in play does not change)</span>
                  <label class="field-group">
                    <span class="field-label">From</span>
                    <select class="form-control" name="from" [ngModel]="transferFrom()" (ngModelChange)="transferFrom.set($event)" data-cy="admin-transfer-from">
                      <option [ngValue]="null">Choose…</option>
                      @for (e of activeEntries(); track e.entryId) { <option [ngValue]="e.entryId">{{ e.playerName }} ({{ e.chips | number }})</option> }
                    </select>
                  </label>
                  <label class="field-group">
                    <span class="field-label">To</span>
                    <select class="form-control" name="to" [ngModel]="transferTo()" (ngModelChange)="transferTo.set($event)" data-cy="admin-transfer-to">
                      <option [ngValue]="null">Choose…</option>
                      @for (e of activeEntries(); track e.entryId) { <option [ngValue]="e.entryId">{{ e.playerName }} ({{ e.chips | number }})</option> }
                    </select>
                  </label>
                  <button type="submit" class="btn btn-secondary btn-sm" data-cy="admin-transfer"
                    [disabled]="busy() || !transferFrom() || !transferTo() || transferFrom() === transferTo()">Move chips…</button>
                </form>
              }
            </section>
          }

          @case ('waitlist') {
            <section class="panel" data-cy="admin-waitlist">
              @if (!d.tournament.waitlistEnabled) { <p class="muted small">This tournament has no waiting list.</p> }
              <div class="rows">
                @for (w of d.waitlist; track w.id) {
                  <div class="row waiting" [attr.data-cy]="'admin-waiting-' + w.playerName">
                    <span class="numeric">{{ w.position }}</span>
                    <span class="name">{{ w.playerName }}</span>
                    <span class="muted small">{{ w.joinedAt | date: 'd MMM, HH:mm' }}</span>
                    <span class="row-actions">
                      <button type="button" class="btn btn-ghost btn-xs" (click)="askPromote(w)" [disabled]="busy()" data-cy="admin-promote">Register now</button>
                      <button type="button" class="btn btn-ghost btn-xs" (click)="askRemoveWaiting(w)" [disabled]="busy()" data-cy="admin-remove-waiting">Remove</button>
                    </span>
                  </div>
                } @empty {
                  @if (d.tournament.waitlistEnabled) { <p class="muted small">Nobody is waiting.</p> }
                }
              </div>
            </section>
          }

          @case ('tables') {
            <div class="tables" data-cy="admin-tables">
              @for (table of d.tables; track table.tableId) {
                <section class="panel table-card" [attr.data-cy]="'admin-table-' + table.tableNumber">
                  <h2>Table {{ table.tableNumber }}
                    @if (table.finalTable) { <span class="status">Final</span> }
                    <span class="muted small">{{ table.tableStatus }} · hand {{ table.handNumber }}{{ table.phase ? ' · ' + table.phase : '' }}</span>
                  </h2>
                  <p class="muted small">
                    {{ table.smallBlind | number }}/{{ table.bigBlind | number }}@if (table.ante) { · BB ante {{ table.ante | number }} }
                    · pot {{ table.pot | number }} · button seat {{ table.buttonSeat + 1 }}@if (table.deadButton) { (dead) }
                  </p>
                  <div class="rows">
                    @for (s of table.seats; track s.seat) {
                      <div class="row seat" [class.to-act]="s.toAct">
                        <span class="numeric">{{ s.seat + 1 }}</span>
                        <span class="name">{{ s.playerName }}</span>
                        <span class="num numeric">{{ s.chips | number }}</span>
                        <span class="num numeric">{{ s.bet ? (s.bet | number) : '' }}</span>
                        <span class="flags muted small">{{ seatFlags(s) }}</span>
                      </div>
                    }
                  </div>
                  @if (handInProgress(table)) {
                    <div class="actions">
                      <button type="button" class="btn btn-quiet btn-sm danger-text" (click)="askVoidHand(table)" [disabled]="busy()"
                        data-cy="admin-void-hand">Void this hand</button>
                    </div>
                  }
                </section>
              } @empty {
                <p class="muted small">No tables are open.</p>
              }
            </div>
          }

          @case ('results') {
            <section class="panel" data-cy="admin-results">
              @if (!d.integrity.fieldFinal) {
                <p class="muted small">Places are settled once the field is final (late registration and the rebuy period closed).</p>
              }
              <div class="rows">
                @for (e of placed(); track e.entryId) {
                  <div class="row result">
                    <span class="numeric">{{ ordinal(e.finishPosition) }}</span>
                    <span class="name">{{ e.playerName }}@if (e.entryNumber > 1) { <span class="muted small">entry {{ e.entryNumber }}</span> }</span>
                    <span class="num numeric">{{ e.prizeWon ? (e.prizeWon | number) : '—' }}</span>
                    <span class="muted small">{{ e.status === 'DISQUALIFIED' ? 'Disqualified' : '' }}</span>
                  </div>
                } @empty {
                  <p class="muted small">No places yet.</p>
                }
              </div>
            </section>
          }

          @case ('events') {
            <section class="panel" data-cy="admin-events">
              <div class="rows">
                @for (ev of events(); track ev.sequence) {
                  <div class="row event">
                    <span class="numeric muted">#{{ ev.sequence }}</span>
                    <span class="type">{{ ev.type }}</span>
                    <span class="data muted small" [title]="ev.data ?? ''">{{ ev.data }}</span>
                    <span class="muted small">{{ ev.createdAt | date: 'd MMM, HH:mm:ss' }}</span>
                  </div>
                } @empty {
                  <p class="muted small">No events yet.</p>
                }
              </div>
              <div class="actions"><button type="button" class="btn btn-ghost btn-sm" (click)="loadNewerEvents()" data-cy="admin-newer-events">Newer events</button></div>
            </section>
          }

          @case ('audit') {
            <section class="panel" data-cy="admin-audit">
              <div class="rows">
                @for (a of d.audit; track a.id) {
                  <div class="row audit">
                    <span class="muted small">{{ a.createdAt | date: 'd MMM, HH:mm:ss' }}</span>
                    <span>{{ a.actorName }}</span>
                    <span class="type">{{ a.action }}</span>
                    <span class="small">{{ a.reason ?? '' }}<span class="muted"> {{ a.details ?? '' }}</span></span>
                  </div>
                } @empty {
                  <p class="muted small">No administrative actions on this tournament.</p>
                }
              </div>
            </section>
          }
        }
      } @else if (!loadError()) {
        <div class="state"><div class="spinner"></div></div>
      }

      @if (pending(); as p) {
        <app-admin-confirm-dialog
          [title]="p.title" [message]="p.message" [confirmLabel]="p.confirmLabel" [danger]="p.danger"
          [reasonRequired]="p.reasonRequired" [valueLabel]="p.valueLabel ?? null" [valueMin]="p.valueMin ?? 1"
          [initialValue]="p.initialValue ?? null" [busy]="busy()" [error]="actionError()"
          (confirmed)="confirm($event)" (cancelled)="dismiss()" />
      }
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .actions, .toolbar { display: flex; gap: var(--space-2); flex-wrap: wrap; align-items: center; }
    .toolbar { margin-bottom: var(--space-4); }
    .danger-text { color: var(--danger); }
    .tabs { display: flex; gap: 2px; flex-wrap: wrap; border-bottom: 1px solid var(--border-subtle); margin-bottom: var(--space-4); }
    .tab { padding: var(--space-2) var(--space-3); background: none; border: 0; border-bottom: 2px solid transparent;
      color: var(--text-secondary); font-size: var(--text-sm); cursor: pointer; }
    .tab.is-active { border-bottom-color: var(--accent); color: var(--text-primary); }
    .count { margin-left: 4px; color: var(--text-muted); font-size: var(--text-2xs); }
    .grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(320px, 1fr)); gap: var(--space-4); align-items: start; }
    .grid .panel { margin-bottom: 0; }
    .facts { display: grid; grid-template-columns: 1fr 1fr; gap: var(--space-3); margin: 0 0 var(--space-3); }
    .facts div { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
    .facts .wide { grid-column: 1 / -1; }
    .ok { color: var(--success); }
    .bad { color: var(--danger); }
    .field-group { display: flex; flex-direction: column; gap: var(--space-1); min-width: 160px; }
    .field-label { color: var(--text-secondary); font-size: var(--text-xs); }
    .field-label.wide { flex-basis: 100%; }
    .inline-form { display: flex; gap: var(--space-2); align-items: flex-end; flex-wrap: wrap; margin-bottom: var(--space-3); }
    .inline-form.transfer { margin: var(--space-4) 0 0; padding-top: var(--space-3); border-top: 1px solid var(--border-subtle); }
    .row.entry { grid-template-columns: minmax(0, 1.6fr) minmax(0, 1.2fr) 6rem 3.5rem 3.5rem 6rem 4rem 9rem; }
    .row.waiting { grid-template-columns: 2.5rem minmax(0, 1fr) 8rem 12rem; }
    .row.seat { grid-template-columns: 2rem minmax(0, 1fr) 5rem 4rem minmax(0, 1fr); }
    .row.seat.to-act { outline: 1px solid var(--accent); }
    .row.result { grid-template-columns: 3.5rem minmax(0, 1fr) 6rem 7rem; }
    .row.event { grid-template-columns: 3.5rem 12rem minmax(0, 1fr) 8rem; }
    .row.audit { grid-template-columns: 8rem 8rem 12rem minmax(0, 1fr); }
    .row.payout { grid-template-columns: 3.5rem 3rem 1fr; }
    .row-actions { display: flex; gap: var(--space-1); justify-content: flex-end; }
    .btn-xs { padding: 2px var(--space-2); font-size: var(--text-xs); min-height: 0; }
    .tables { display: grid; grid-template-columns: repeat(auto-fit, minmax(340px, 1fr)); gap: var(--space-4); }
    .data { white-space: nowrap; }
    .type { font-family: var(--font-mono, ui-monospace, monospace); font-size: var(--text-xs); }
    @media (width <= 900px) {
      .row.entry { grid-template-columns: minmax(0, 1fr) 6rem 5rem; }
      .row.entry > :nth-child(4), .row.entry > :nth-child(5), .row.entry > :nth-child(6), .row.entry > :nth-child(7) { display: none; }
      .row.entry > :nth-child(8) { grid-column: 1 / -1; }
      .row.event { grid-template-columns: 3rem minmax(0, 1fr); }
      .row.event > :nth-child(3), .row.event > :nth-child(4) { grid-column: 1 / -1; }
      .row.audit { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); }
      .facts { grid-template-columns: 1fr; }
    }
  `],
})
export class AdminTournamentDetailComponent implements OnInit, OnDestroy {
  private readonly api = inject(AdminTournamentService);
  private readonly route = inject(ActivatedRoute);
  private timer: ReturnType<typeof setTimeout> | null = null;
  private destroyed = false;

  tournamentId = '';

  readonly detail = signal<AdminTournamentDetail | null>(null);
  readonly loadError = signal<string | null>(null);
  readonly actionError = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly busy = signal(false);
  readonly pending = signal<PendingAction | null>(null);
  readonly tab = signal<AdminTab>('overview');

  /** Events read after the ones the detail carried. */
  private readonly newerEvents = signal<AdminEvent[]>([]);

  readonly addUsername = signal('');
  readonly transferFrom = signal<string | null>(null);
  readonly transferTo = signal<string | null>(null);

  readonly tabs: { id: AdminTab; label: string }[] = [
    { id: 'overview', label: 'Overview' },
    { id: 'entries', label: 'Entries' },
    { id: 'waitlist', label: 'Waiting list' },
    { id: 'tables', label: 'Tables' },
    { id: 'results', label: 'Results' },
    { id: 'events', label: 'Events' },
    { id: 'audit', label: 'Audit' },
  ];

  readonly statusLabel = statusLabel;
  readonly typeLabel = typeLabel;
  readonly entryStatusLabel = entryStatusLabel;
  readonly ordinal = ordinal;
  readonly isPlaying = isPlaying;

  readonly inProgress = computed(() => isInProgress(this.detail()?.tournament.status));
  readonly over = computed(() => isOver(this.detail()?.tournament.status));

  readonly activeEntries = computed(() =>
    (this.detail()?.entries ?? []).filter(e => e.status === 'PLAYING' || e.status === 'AWAITING_REBUY'));

  readonly placed = computed(() =>
    (this.detail()?.entries ?? []).filter(e => e.finishPosition).sort((a, b) => a.finishPosition! - b.finishPosition!));

  readonly events = computed(() => {
    const seen = new Set<number>();
    return [...(this.detail()?.events ?? []), ...this.newerEvents()]
      .filter(e => (seen.has(e.sequence) ? false : (seen.add(e.sequence), true)))
      .sort((a, b) => b.sequence - a.sequence);
  });

  readonly integrityProblems = computed(() => {
    const i = this.detail()?.integrity;
    if (!i) return [];
    const problems: string[] = [];
    if (i.chipsAccountedFor !== i.chipsExpected) {
      problems.push(`${i.chipsAccountedFor.toLocaleString()} chips accounted for, ${i.chipsExpected.toLocaleString()} expected.`);
    }
    if (i.prizesAwarded > i.prizePool) problems.push('More prizes awarded than the pool holds.');
    if (i.duplicatePlaces.length) problems.push(`Places given twice: ${i.duplicatePlaces.join(', ')}.`);
    if (i.missingPlaces.length) problems.push(`Places missing: ${i.missingPlaces.join(', ')}.`);
    return problems;
  });

  readonly canAddPlayer = computed(() => {
    const t = this.detail()?.tournament;
    return !!t && (t.status === 'REGISTERING' || t.lateRegistrationOpen);
  });

  readonly canExtendLateRegistration = computed(() => {
    const t = this.detail()?.tournament;
    return !!t && this.inProgress() && !t.payoutsFinal && t.type !== 'SIT_AND_GO';
  });

  ngOnInit(): void {
    this.tournamentId = this.route.snapshot.paramMap.get('id') ?? '';
    this.load();
  }

  ngOnDestroy(): void {
    this.destroyed = true;
    if (this.timer) clearTimeout(this.timer);
  }

  load(): void {
    if (!this.tournamentId) return;
    if (this.timer) clearTimeout(this.timer);
    this.api.detail(this.tournamentId).subscribe({
      next: detail => {
        this.detail.set(detail);
        this.loadError.set(null);
        this.schedule();
      },
      error: (err: HttpErrorResponse) => {
        this.loadError.set(err.error?.message ?? 'The tournament could not be loaded.');
        this.schedule();
      },
    });
  }

  private schedule(): void {
    if (this.destroyed) return;
    if (this.timer) clearTimeout(this.timer);
    this.timer = setTimeout(() => this.load(), this.inProgress() ? LIVE_REFRESH_MS : IDLE_REFRESH_MS);
  }

  loadNewerEvents(): void {
    const latest = this.events()[0]?.sequence ?? 0;
    this.api.events(this.tournamentId, latest).subscribe({
      next: events => this.newerEvents.update(held => [...held, ...events]),
      error: (err: HttpErrorResponse) => this.actionError.set(err.error?.message ?? 'The events could not be loaded.'),
    });
  }

  isActive(e: AdminEntry): boolean {
    return ACTIVE_ENTRY.includes(e.status);
  }

  handInProgress(table: AdminTable): boolean {
    return table.tableStatus === 'RUNNING' && !!table.phase && table.phase !== 'SHOWDOWN';
  }

  seatFlags(s: AdminTable['seats'][number]): string {
    const flags: string[] = [];
    if (s.toAct) flags.push('to act');
    if (s.folded) flags.push('folded');
    if (s.allIn) flags.push('all in');
    if (s.sittingOut) flags.push('sitting out');
    if (s.consecutiveTimeouts >= 2) flags.push(`away (${s.consecutiveTimeouts} timeouts)`);
    flags.push(`bank ${s.timeBankSeconds}s`);
    return flags.join(' · ');
  }

  // ------------------------------------------------------------ the actions --

  askStart(): void {
    this.ask({ title: 'Start the tournament now?', message: 'Registration closes (late registration opens if it has any) and the tables are drawn.',
      confirmLabel: 'Start', danger: false, reasonRequired: false, done: 'Started.', run: () => this.api.start(this.tournamentId) });
  }

  askPause(): void {
    this.ask({ title: 'Pause the tournament?', message: 'Hands in progress finish; no new hands are dealt and the clock stops until it is resumed.',
      confirmLabel: 'Pause', danger: false, reasonRequired: false, done: 'Paused.',
      run: c => this.api.pause(this.tournamentId, c.reason || null) });
  }

  askResume(): void {
    this.ask({ title: 'Resume the tournament?', message: 'The clock starts again where it stopped, and the tables deal.',
      confirmLabel: 'Resume', danger: false, reasonRequired: false, done: 'Resumed.',
      run: c => this.api.resume(this.tournamentId, c.reason || null) });
  }

  askCancel(): void {
    this.ask({ title: 'Cancel this tournament?', message: 'Its tables close at once and nobody is paid. This cannot be undone.',
      confirmLabel: 'Cancel tournament', danger: true, reasonRequired: true, done: 'Cancelled.',
      run: c => this.api.cancel(this.tournamentId, c.reason) });
  }

  askRunDirector(): void {
    this.ask({ title: 'Run the director now?', message: 'One round of the tournament director: the clock, busts, places, seating and dealing, as it runs every second. For after an interruption.',
      confirmLabel: 'Run', danger: false, reasonRequired: false, done: 'The director ran.',
      run: c => this.api.runDirector(this.tournamentId, c.reason || null) });
  }

  askAddPlayer(): void {
    const username = this.addUsername().trim();
    if (!username) return;
    this.ask({ title: `Register ${username}?`, message: 'They are entered exactly as if they had registered themselves, buy-in and all.',
      confirmLabel: 'Register', danger: false, reasonRequired: false, done: `${username} is registered.`,
      run: c => this.api.addPlayer(this.tournamentId, username, c.reason || null) }, () => this.addUsername.set(''));
  }

  askRemoveEntry(e: AdminEntry): void {
    this.ask({ title: `Remove ${e.playerName}?`, message: 'Their registration is taken back before the start; the next on the waiting list, if any, takes the place.',
      confirmLabel: 'Remove', danger: true, reasonRequired: true, done: `${e.playerName} was removed.`,
      run: c => this.api.removeEntry(this.tournamentId, e.entryId, c.reason) });
  }

  askDisqualify(e: AdminEntry): void {
    this.ask({ title: `Disqualify ${e.playerName}?`, message: 'The entry is out now, between hands: its chips are taken out of play and any prize it reaches is withheld. This cannot be undone.',
      confirmLabel: 'Disqualify', danger: true, reasonRequired: true, done: `${e.playerName} was disqualified.`,
      run: c => this.api.disqualify(this.tournamentId, e.entryId, c.reason) });
  }

  askPromote(w: AdminWaiting): void {
    this.ask({ title: `Register ${w.playerName} from the waiting list?`, message: 'They take a free place now, ahead of anyone else waiting.',
      confirmLabel: 'Register', danger: false, reasonRequired: false, done: `${w.playerName} is registered.`,
      run: c => this.api.promoteWaitlisted(this.tournamentId, w.id, c.reason || null) });
  }

  askRemoveWaiting(w: AdminWaiting): void {
    this.ask({ title: `Take ${w.playerName} off the waiting list?`, message: 'They lose their place in the queue.',
      confirmLabel: 'Remove', danger: true, reasonRequired: false, done: `${w.playerName} is off the waiting list.`,
      run: c => this.api.removeWaitlisted(this.tournamentId, w.id, c.reason || null) });
  }

  askCloseLateRegistration(): void {
    this.ask({ title: 'Close late registration now?', message: 'No more entries or re-entries. Once the rebuy period is over too, the field is final and places and payouts are settled.',
      confirmLabel: 'Close', danger: true, reasonRequired: true, done: 'Late registration is closed.',
      run: c => this.api.closeLateRegistration(this.tournamentId, c.reason) });
  }

  askExtendLateRegistration(): void {
    const t = this.detail()!.tournament;
    this.ask({ title: 'Extend late registration?', message: 'Entries stay open to the end of the level given.',
      confirmLabel: 'Extend', danger: false, reasonRequired: true, valueLabel: 'Through level', valueMin: Math.max(1, t.currentLevel),
      initialValue: Math.max(t.currentLevel, t.lateRegistrationLevels) + 1, done: 'Late registration is extended.',
      run: c => this.api.extendLateRegistration(this.tournamentId, c.value ?? 0, c.reason) });
  }

  askEndRebuyPeriod(): void {
    this.ask({ title: 'End the rebuy period now?', message: 'No more rebuys; players waiting on one are out.',
      confirmLabel: 'End rebuys', danger: true, reasonRequired: true, done: 'The rebuy period is over.',
      run: c => this.api.endRebuyPeriod(this.tournamentId, c.reason) });
  }

  askTransfer(): void {
    const entries = this.detail()?.entries ?? [];
    const from = entries.find(e => e.entryId === this.transferFrom());
    const to = entries.find(e => e.entryId === this.transferTo());
    if (!from || !to || from === to) return;
    this.ask({ title: `Move chips from ${from.playerName} to ${to.playerName}?`,
      message: `Corrects a chip error between hands. ${from.playerName} has ${from.chips.toLocaleString()}; the total in play does not change.`,
      confirmLabel: 'Move chips', danger: true, reasonRequired: true, valueLabel: 'Chips to move', valueMin: 1, initialValue: null,
      done: `Chips moved from ${from.playerName} to ${to.playerName}.`,
      run: c => this.api.transferChips(this.tournamentId, from.entryId, to.entryId, c.value ?? 0, c.reason) },
      () => { this.transferFrom.set(null); this.transferTo.set(null); });
  }

  askVoidHand(table: AdminTable): void {
    this.ask({ title: `Void the hand at table ${table.tableNumber}?`,
      message: 'Every player dealt in gets back the stack they started the hand with, and the hand is not recorded as played. This cannot be undone.',
      confirmLabel: 'Void hand', danger: true, reasonRequired: true, done: `The hand at table ${table.tableNumber} was voided.`,
      run: c => this.api.voidHand(this.tournamentId, table.tableId, c.reason) });
  }

  private afterConfirm: (() => void) | null = null;

  private ask(action: PendingAction, after?: () => void): void {
    this.actionError.set(null);
    this.notice.set(null);
    this.afterConfirm = after ?? null;
    this.pending.set(action);
  }

  dismiss(): void {
    this.pending.set(null);
    this.actionError.set(null);
  }

  confirm(confirmation: AdminConfirmation): void {
    const action = this.pending();
    if (!action || this.busy()) return;
    this.busy.set(true);
    this.actionError.set(null);
    action.run(confirmation).subscribe({
      next: () => {
        this.busy.set(false);
        this.pending.set(null);
        this.notice.set(action.done);
        this.afterConfirm?.();
        this.afterConfirm = null;
        this.load();
      },
      error: (err: HttpErrorResponse) => {
        this.busy.set(false);
        this.actionError.set(err.error?.message ?? 'The server refused it.');
      },
    });
  }
}
