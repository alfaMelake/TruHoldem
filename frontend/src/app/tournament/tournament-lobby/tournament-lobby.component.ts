import { Component, inject, OnInit, OnDestroy, ChangeDetectionStrategy, computed, signal } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { interval, map } from 'rxjs';

import { IconComponent } from '../../shared/icon/icon.component';
import { TournamentStore } from '../../store/tournament.store';
import { BlindTimerComponent } from '../blind-timer/blind-timer.component';
import { TournamentLeaderboardComponent } from '../tournament-leaderboard/tournament-leaderboard.component';
import { TournamentCreateComponent } from '../tournament-create/tournament-create.component';
import {
  MyTournamentStatus,
  TournamentDetail,
  breakAfterLevel,
  formatClock,
  isInProgress,
  isOver,
  isPlaying,
  ordinal,
  secondsLeftSince,
  statusLabel,
  typeLabel,
} from '../../model/tournament';

@Component({
  selector: 'app-tournament-lobby',
  standalone: true,
  imports: [DecimalPipe, DatePipe, FormsModule, RouterLink, IconComponent, BlindTimerComponent, TournamentLeaderboardComponent,
    TournamentCreateComponent],
  providers: [TournamentStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="tournament-lobby" data-cy="tournament-lobby">
      @if (isLoading() && !t()) {
        <div class="state" data-cy="loading"><div class="spinner"></div><p>Loading tournament…</p></div>
      }

      @if (!t() && !isLoading() && error()) {
        <div class="state" role="alert" data-cy="error-message">
          <app-icon name="warning" [size]="20" />
          <p>{{ error() }}</p>
          <a class="btn btn-secondary btn-sm" routerLink="/tournaments">Back to tournaments</a>
        </div>
      }

      @if (t(); as t) {
        <header class="lobby-header">
          <a class="back-link" routerLink="/tournaments" data-cy="back-btn">← Tournaments</a>
          <div class="title-row">
            <h1 data-cy="tournament-name">{{ t.name }}</h1>
            <span class="status-badge" [class]="'status-badge ' + statusClass()" data-cy="status-badge">
              {{ statusText() }}
            </span>
          </div>
          <p class="subtitle">
            {{ typeText() }} · {{ t.seatsPerTable }}-handed · play chips
            @if (t.createdByName) { · organised by {{ t.createdByName }} }
          </p>
          @if (t.description) { <p class="description" data-cy="tournament-description">{{ t.description }}</p> }
        </header>

        @if (error()) {
          <div class="banner danger" role="alert" data-cy="action-error">
            {{ error() }} <button type="button" class="btn-link" (click)="store.clearError()">Dismiss</button>
          </div>
        }

        <!-- What the viewer can do right now. -->
        <section class="action-bar panel" data-cy="action-bar">
          @if (t.status === 'COMPLETED') {
            <div class="result">
              <app-icon name="tournament" [size]="20" />
              <span>Won by <strong>{{ winnerName() }}</strong> · {{ t.duration }}</span>
              @if (me()?.registered && me()?.finishPosition) {
                <span class="muted">You finished {{ ordinal(me()!.finishPosition) }}
                  @if ((me()?.prizeWon ?? 0) > 0) { and won <strong class="money">{{ me()!.prizeWon | number }}</strong> }
                </span>
              }
            </div>
          } @else if (t.status === 'CANCELLED') {
            <span class="muted">This tournament was cancelled.</span>
          } @else {
            <div class="my-status">
              @if (me()?.registered) {
                @switch (me()!.status) {
                  @case ('REGISTERED') { <span class="ok">You are registered.</span> }
                  @case ('PLAYING') {
                    <span class="ok">You are in — {{ me()!.chips | number }} chips
                      @if (me()!.tableNumber) { at table {{ me()!.tableNumber }} }
                      @if (me()!.pendingChips > 0) { (+{{ me()!.pendingChips | number }} next hand) }
                    </span>
                  }
                  @case ('AWAITING_REBUY') {
                    <span class="warn" data-cy="rebuy-offer">You are out of chips — rebuy within {{ rebuyCountdown() }}s to stay in.</span>
                  }
                  @case ('DISQUALIFIED') {
                    <span class="warn" data-cy="my-disqualified">Your entry was disqualified.</span>
                  }
                  @default {
                    @if (me()!.finishPosition) {
                      <span class="muted">You finished {{ ordinal(me()!.finishPosition) }}
                        @if ((me()!.prizeWon) > 0) { — won <strong class="money">{{ me()!.prizeWon | number }}</strong> }
                      </span>
                    } @else {
                      <span class="muted" data-cy="my-place-pending">You are out. Your place is settled when late registration closes.</span>
                    }
                  }
                }
                @if (me()!.entryNumber > 1) { <span class="muted"> · entry {{ me()!.entryNumber }}</span> }
              } @else if (me()?.waitlisted) {
                <span class="ok" data-cy="waitlist-position">You are number {{ me()!.waitlistPosition }} on the waiting list.</span>
              } @else if (opensIn()) {
                <span class="muted" data-cy="registration-opens">Registration opens {{ t.registrationOpensAt | date:'EEE d MMM, HH:mm' }}
                  (in {{ opensIn() }}).</span>
              } @else if (canRegister()) {
                <span class="muted">{{ spotsLeft() }} of {{ t.maxPlayers }} seats left.</span>
              } @else if (t.status === 'REGISTERING' && spotsLeft() === 0) {
                <span class="muted">Full{{ t.waitlistEnabled ? ' · ' + t.waitlistCount + ' waiting' : '' }}.</span>
              } @else if (isInProgress(t.status)) {
                <span class="muted">Registration is closed. You can watch any table.</span>
              }
            </div>

            <div class="actions">
              @if (!me()?.registered && me()?.canRegister) {
                <button type="button" class="btn btn-primary" (click)="store.register(t.id)" [disabled]="busy()" data-cy="register-btn">
                  Register · {{ t.buyIn | number }}
                </button>
              }
              @if (me()?.canJoinWaitlist) {
                <button type="button" class="btn btn-secondary" (click)="store.joinWaitlist(t.id)" [disabled]="busy()" data-cy="join-waitlist-btn">
                  Join the waiting list
                </button>
              }
              @if (me()?.waitlisted) {
                <button type="button" class="btn btn-secondary" (click)="store.leaveWaitlist(t.id)" [disabled]="busy()" data-cy="leave-waitlist-btn">
                  Leave the waiting list
                </button>
              }
              @if (me()?.canReenter) {
                <button type="button" class="btn btn-primary" (click)="store.reenter(t.id)" [disabled]="busy()" data-cy="reenter-btn">
                  Re-enter · {{ t.buyIn | number }}
                  <span class="btn-sub">({{ me()!.reentriesLeft }} left)</span>
                </button>
              }
              @if (me()?.canUnregister) {
                <button type="button" class="btn btn-secondary" (click)="store.unregister(t.id)" [disabled]="busy()" data-cy="unregister-btn">
                  Unregister
                </button>
              }
              @if (me()?.canRebuy) {
                <button type="button" class="btn btn-success" (click)="store.rebuy(t.id)" [disabled]="busy()" data-cy="rebuy-btn">
                  Rebuy · {{ t.rebuyAmount | number }} for {{ t.startingChips | number }}
                </button>
              }
              @if (me()?.canAddOn) {
                <button type="button" class="btn btn-success" (click)="store.addOn(t.id)" [disabled]="busy()" data-cy="addon-btn">
                  Add-on · {{ t.addOnAmount | number }} for {{ t.addOnChips | number }}
                </button>
              }
              @if (me()?.gameId) {
                <a class="btn btn-primary" [routerLink]="['/tournaments', t.id, 'play']" data-cy="go-to-table-btn">
                  Go to my table
                </a>
              }

              <!-- The organiser runs it until it starts; after that, only an administrator can step in
                   (the server decides either way). -->
              @if (me()?.canControl) {
                @if (t.status === 'REGISTERING') {
                  <button type="button" class="btn btn-secondary" (click)="editing.set(true)" [disabled]="busy()" data-cy="edit-btn">
                    Edit
                  </button>
                  <button type="button" class="btn btn-secondary" (click)="store.start(t.id)"
                    [disabled]="busy() || t.registeredPlayers < t.minPlayers" data-cy="start-btn"
                    [title]="t.registeredPlayers < t.minPlayers ? 'Needs ' + t.minPlayers + ' players' : 'Start now'">
                    Start now
                  </button>
                }
                @if (me()?.admin && (isPlaying(t.status) || t.status === 'ON_BREAK')) {
                  <button type="button" class="btn btn-secondary" (click)="store.pause(t.id)" [disabled]="busy()" data-cy="pause-btn">Pause</button>
                }
                @if (me()?.admin && t.status === 'PAUSED') {
                  <button type="button" class="btn btn-secondary" (click)="store.resume(t.id)" [disabled]="busy()" data-cy="resume-btn">Resume</button>
                }
                <button type="button" class="btn btn-quiet" (click)="confirmingCancel.set(true)" [disabled]="busy()" data-cy="cancel-btn">
                  Cancel tournament
                </button>
              }
              @if (me()?.admin) {
                <a class="btn btn-ghost" [routerLink]="['/admin/tournaments', t.id]" data-cy="manage-btn">Manage</a>
              }
            </div>
          }
        </section>

        @if (t.handForHand) {
          <div class="banner warning" data-cy="hand-for-hand">
            On the bubble: hand-for-hand. Every table plays one hand at a time until someone busts.
          </div>
        }

        <div class="lobby-grid">
          <!-- The clock -->
          @if (isInProgress(t.status)) {
            <section class="panel clock-panel" data-cy="clock-panel">
              <app-blind-timer
                [currentBlinds]="t.currentBlinds"
                [nextBlinds]="t.nextBlinds"
                [secondsLeft]="clockSeconds()"
                [totalSeconds]="clockTotal()"
                [onBreak]="t.onBreak"
                [paused]="t.status === 'PAUSED'" />
              <dl class="stats">
                <div><dt>Players left</dt><dd class="numeric">{{ t.playersRemaining }}/{{ t.registeredPlayers }}</dd></div>
                <div><dt>Average stack</dt><dd class="numeric">{{ t.averageStack | number }}</dd></div>
                <div><dt>Chip leader</dt><dd>{{ t.chipLeaderName }} <span class="numeric muted">{{ t.chipLeaderStack | number }}</span></dd></div>
                <div><dt>Tables</dt><dd class="numeric">{{ t.tableCount }}</dd></div>
                <div><dt>Running for</dt><dd class="numeric">{{ t.duration }}</dd></div>
              </dl>
            </section>
          }

          <!-- The rules -->
          <section class="panel" data-cy="info-panel">
            <h2>Details</h2>
            <dl class="info-grid">
              <div><dt>Buy-in</dt><dd class="numeric gold" data-cy="buy-in">{{ t.buyIn | number }}</dd></div>
              <div><dt>Starting stack</dt><dd class="numeric" data-cy="starting-chips">{{ t.startingChips | number }}</dd></div>
              <div><dt>Prize pool</dt><dd class="numeric money" data-cy="prize-pool">{{ t.prizePool | number }}</dd></div>
              <div><dt>Players</dt><dd class="numeric" data-cy="player-count">{{ t.registeredPlayers }}/{{ t.maxPlayers }} (min {{ t.minPlayers }})</dd></div>
              <div><dt>Levels</dt><dd data-cy="level-duration">{{ t.levelDurationMinutes }} min</dd></div>
              <div><dt>Breaks</dt><dd>
                @if (t.breakEveryLevels > 0) { {{ t.breakDurationMinutes }} min every {{ t.breakEveryLevels }} levels } @else { None }
              </dd></div>
              @if (t.registrationOpensAt && t.status === 'REGISTERING') {
                <div><dt>Registration opens</dt><dd>{{ t.registrationOpensAt | date:'EEE d MMM, HH:mm' }}</dd></div>
              }
              @if (t.status === 'REGISTERING') {
                <div><dt>Starts</dt><dd>
                  @if (t.scheduledStartTime) {
                    {{ t.scheduledStartTime | date:'EEE d MMM, HH:mm' }}
                    <span class="muted">(in {{ startsIn() }})</span>
                  } @else if (t.type === 'SIT_AND_GO') { When full } @else { When it is started }
                </dd></div>
              }
              <div><dt>Late registration</dt><dd>
                @if (t.lateRegistrationLevels > 0) { Until the end of level {{ t.lateRegistrationLevels }} } @else { None }
              </dd></div>
              @if (t.type === 'REBUY') {
                <div><dt>Rebuys</dt><dd>{{ t.rebuyAmount | number }} for {{ t.startingChips | number }}, up to {{ t.maxRebuys }}, until level {{ t.rebuyDeadlineLevel }}
                  <span class="muted">({{ t.totalRebuys }} so far)</span></dd></div>
                @if (t.addOnAmount > 0) {
                  <div><dt>Add-on</dt><dd>{{ t.addOnAmount | number }} for {{ t.addOnChips | number }} at the break after level {{ t.rebuyDeadlineLevel }}
                    <span class="muted">({{ t.totalAddOns }} so far)</span></dd></div>
                }
              }
              @if (t.type === 'REENTRY') {
                <div><dt>Re-entries</dt><dd data-cy="reentries">Up to {{ t.maxReentries }} per player, while late registration is open</dd></div>
              }
              <div><dt>Time bank</dt><dd data-cy="time-bank">{{ t.timeBankSeconds ? t.timeBankSeconds + ' s per entry' : 'None' }}</dd></div>
              @if (t.waitlistEnabled) {
                <div><dt>Waiting list</dt><dd data-cy="waitlist-count">{{ t.waitlistCount }} waiting</dd></div>
              }
            </dl>
          </section>

          <!-- Prizes -->
          <section class="panel" data-cy="prize-structure">
            <h2>Prizes <span class="muted small">{{ t.paidPositions }} paid</span></h2>
            <div class="payouts">
              @for (payout of t.payouts; track payout.position) {
                <div class="payout-row" [attr.data-cy]="'prize-' + payout.position">
                  <span class="position">{{ ordinal(payout.position) }}</span>
                  <span class="percentage muted">{{ payout.percentage }}%</span>
                  <span class="amount numeric money">{{ payout.amount | number }}</span>
                </div>
              }
            </div>
            @if (!t.payoutsFinal) {
              <p class="hint" data-cy="payouts-provisional">Provisional: the pool grows with every entry{{ t.type === 'REBUY' ? ', rebuy and add-on' : '' }},
                and the payouts are fixed once late registration{{ t.type === 'REBUY' ? ' and the rebuy period' : '' }} closes.</p>
            } @else {
              <p class="hint" data-cy="payouts-final">Final: the field is complete.</p>
            }
          </section>

          <!-- Standings -->
          <section class="panel standings" data-cy="players-panel">
            <app-tournament-leaderboard [players]="t.players" [myPlayerId]="me()?.playerId ?? null" />
          </section>

          <!-- Tables -->
          @if (t.tables.length > 0) {
            <section class="panel" data-cy="tables-panel">
              <h2>Tables</h2>
              <div class="tables-list">
                @for (table of t.tables; track table.id) {
                  <div class="table-row" [class.mine]="table.id === me()?.tableId">
                    <span class="table-name">Table {{ table.tableNumber }}
                      @if (table.isFinalTable) { <span class="final-badge">Final</span> }
                    </span>
                    <span class="muted numeric">{{ table.playerCount }} players</span>
                    <a class="btn btn-ghost btn-sm" [routerLink]="['/tournaments', t.id, 'play']"
                      [queryParams]="{ table: table.gameId }" [attr.data-cy]="'watch-table-' + table.tableNumber">
                      {{ table.id === me()?.tableId ? 'Play' : 'Watch' }}
                    </a>
                  </div>
                }
              </div>
            </section>
          }

          <!-- Blind structure -->
          <section class="panel" data-cy="blinds-panel">
            <h2>Blind structure</h2>
            <div class="blinds-table" data-cy="blind-structure">
              <div class="blinds-header"><span>Level</span><span>Blinds</span><span>BB ante</span></div>
              @for (level of t.blindLevels; track level.level) {
                <div class="blinds-row"
                  [class.current]="isInProgress(t.status) && t.currentLevel === level.level"
                  [class.passed]="isInProgress(t.status) && t.currentLevel > level.level"
                  [attr.data-cy]="'blind-level-' + level.level">
                  <span class="numeric">{{ level.level }}</span>
                  <span class="numeric">{{ level.smallBlind | number }}/{{ level.bigBlind | number }}</span>
                  <span class="numeric">{{ level.ante ? (level.ante | number) : '–' }}</span>
                </div>
                @if (breakAfterLevel(t, level.level)) {
                  <div class="break-row" data-cy="break-indicator">
                    Break · {{ t.breakDurationMinutes }} min
                    @if (t.type === 'REBUY' && t.addOnAmount > 0 && level.level === t.rebuyDeadlineLevel) { · add-on }
                  </div>
                }
              }
              <p class="hint">Past the last level the blinds keep rising by the same steps.</p>
            </div>
          </section>
        </div>

        @if (confirmingCancel()) {
          <div class="modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="cancel-title">
            <div class="modal-panel">
              <div class="modal-header"><h2 class="modal-title" id="cancel-title">Cancel this tournament?</h2></div>
              <div class="modal-body">
                <p>Its tables close straight away and nobody is paid. This cannot be undone.</p>
                <label class="field-group">
                  <span class="field-label">Reason{{ me()?.admin && t.status !== 'REGISTERING' ? '' : ' (optional)' }}</span>
                  <textarea class="form-control" rows="2" maxlength="500" name="cancelReason"
                    [ngModel]="cancelReason()" (ngModelChange)="cancelReason.set($event)" data-cy="cancel-reason"></textarea>
                </label>
              </div>
              <div class="modal-footer">
                <button type="button" class="btn btn-secondary" (click)="confirmingCancel.set(false)">Keep it</button>
                <button type="button" class="btn btn-danger" (click)="cancel()" data-cy="confirm-cancel-btn">Cancel tournament</button>
              </div>
            </div>
          </div>
        }

        @if (editing()) {
          <app-tournament-create [editing]="t" (saved)="onSaved()" (closed)="editing.set(false)" />
        }
      }
    </div>
  `,
  styles: [`
    .tournament-lobby { max-width: 1280px; margin: 0 auto; padding: var(--space-6) var(--space-5) var(--space-10); }
    .state { display: flex; flex-direction: column; align-items: center; gap: var(--space-3); padding: var(--space-12); color: var(--text-muted); }

    .lobby-header { margin-bottom: var(--space-4); }
    .back-link { color: var(--text-muted); font-size: var(--text-sm); text-decoration: none; }
    .back-link:hover { color: var(--text-primary); }
    .title-row { display: flex; align-items: center; gap: var(--space-3); flex-wrap: wrap; margin-top: var(--space-2); }
    .title-row h1 { margin: 0; font-size: var(--text-xl); color: var(--text-primary); }
    .subtitle { margin: var(--space-1) 0 0; color: var(--text-muted); font-size: var(--text-sm); }
    .description { margin: var(--space-2) 0 0; color: var(--text-secondary); font-size: var(--text-sm); max-width: 70ch; }
    .btn-sub { font-weight: var(--weight-normal); opacity: 0.8; }
    .field-group { display: flex; flex-direction: column; gap: var(--space-1); margin-top: var(--space-3); }

    .status-badge { padding: 2px var(--space-3); border-radius: var(--radius-pill); font-size: var(--text-xs);
      font-weight: var(--weight-semibold); text-transform: uppercase; background: var(--fill-muted); color: var(--text-secondary); }
    .status-badge.open { background: var(--success-dim); color: var(--success); }
    .status-badge.live { background: var(--info-dim); color: var(--info); }
    .status-badge.hot { background: var(--warning-dim); color: var(--warning); }

    .panel { padding: var(--space-4); }
    .panel h2 { margin: 0 0 var(--space-3); font-size: var(--text-md); color: var(--text-primary); display: flex; align-items: baseline; gap: var(--space-2); }
    .small { font-size: var(--text-xs); font-weight: var(--weight-normal); }

    .action-bar { display: flex; align-items: center; justify-content: space-between; gap: var(--space-3); flex-wrap: wrap; margin-bottom: var(--space-4); }
    .actions { display: flex; gap: var(--space-2); flex-wrap: wrap; }
    .result { display: flex; align-items: center; gap: var(--space-3); flex-wrap: wrap; color: var(--text-primary); }
    .ok { color: var(--success); }
    .warn { color: var(--warning); font-weight: var(--weight-semibold); }
    .muted { color: var(--text-muted); }
    .money { color: var(--success); }
    .gold { color: var(--accent); }

    .banner { padding: var(--space-3) var(--space-4); border-radius: var(--radius-md); margin-bottom: var(--space-4); font-size: var(--text-sm); }
    .banner.warning { background: var(--warning-dim); color: var(--warning); }
    .banner.danger { background: var(--danger-dim); color: var(--danger); }

    .lobby-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(320px, 1fr)); gap: var(--space-4); align-items: start; }
    .standings { grid-row: span 2; }

    .clock-panel { display: flex; gap: var(--space-4); align-items: center; flex-wrap: wrap; }
    .stats { display: grid; gap: var(--space-2); margin: 0; flex: 1; min-width: 160px; }
    .stats div, .info-grid div { display: flex; flex-direction: column; gap: 2px; }
    dt { font-size: var(--text-2xs); color: var(--text-muted); text-transform: uppercase; letter-spacing: 0.05em; }
    dd { margin: 0; color: var(--text-primary); font-size: var(--text-sm); }
    .info-grid { display: grid; grid-template-columns: 1fr 1fr; gap: var(--space-3); margin: 0; }

    .payouts { display: flex; flex-direction: column; gap: 2px; max-height: 320px; overflow-y: auto; }
    .payout-row { display: grid; grid-template-columns: 3.5rem 3rem 1fr; padding: 6px var(--space-2); border-radius: var(--radius-sm);
      background: var(--fill-subtle); font-size: var(--text-sm); }
    .payout-row .amount { text-align: right; font-weight: var(--weight-semibold); }
    .hint { margin: var(--space-2) 0 0; color: var(--text-faint); font-size: var(--text-xs); }

    .tables-list { display: flex; flex-direction: column; gap: 2px; }
    .table-row { display: grid; grid-template-columns: 1fr auto auto; align-items: center; gap: var(--space-3);
      padding: 6px var(--space-2); border-radius: var(--radius-sm); background: var(--fill-subtle); font-size: var(--text-sm); }
    .table-row.mine { outline: 1px solid var(--success); }
    .table-name { color: var(--text-primary); }
    .final-badge { margin-left: var(--space-1); padding: 0 6px; border-radius: var(--radius-pill); background: var(--warning-dim); color: var(--warning); font-size: var(--text-2xs); }

    .blinds-table { display: flex; flex-direction: column; gap: 2px; max-height: 420px; overflow-y: auto; }
    .blinds-header, .blinds-row { display: grid; grid-template-columns: 3rem 1fr 4rem; gap: var(--space-2); padding: 6px var(--space-2); font-size: var(--text-sm); }
    .blinds-header { color: var(--text-muted); font-size: var(--text-2xs); text-transform: uppercase; position: sticky; top: 0; background: var(--bg-surface); }
    .blinds-row { background: var(--fill-subtle); border-radius: var(--radius-sm); color: var(--text-primary); }
    .blinds-row.current { background: var(--info-dim); outline: 1px solid var(--info); }
    .blinds-row.passed { opacity: 0.5; }
    .break-row { text-align: center; padding: 4px; color: var(--success); font-size: var(--text-xs); }

    @media (width <= 640px) {
      .tournament-lobby { padding: var(--space-4) var(--space-4) var(--space-8); }
      .info-grid { grid-template-columns: 1fr; }
      .standings { grid-row: auto; }
    }
  `]
})
export class TournamentLobbyComponent implements OnInit, OnDestroy {
  protected readonly store = inject(TournamentStore);
  private readonly route = inject(ActivatedRoute);

  readonly t = toSignal(this.store.detail$, { initialValue: null as TournamentDetail | null });
  readonly me = toSignal(this.store.me$, { initialValue: null as MyTournamentStatus | null });
  readonly receivedAt = toSignal(this.store.receivedAt$, { initialValue: 0 });
  readonly isLoading = toSignal(this.store.isLoading$, { initialValue: true });
  readonly busy = toSignal(this.store.busy$, { initialValue: false });
  readonly error = toSignal(this.store.error$, { initialValue: null as string | null });

  /** Ticks once a second, so the countdowns move between server updates. */
  private readonly now = toSignal(interval(1000).pipe(map(() => Date.now())), { initialValue: Date.now() });

  readonly confirmingCancel = signal(false);
  readonly cancelReason = signal('');
  /** The settings dialog is open: the organiser (or an administrator) changing them before the start. */
  readonly editing = signal(false);

  readonly isInProgress = isInProgress;
  readonly isPlaying = isPlaying;
  readonly ordinal = ordinal;
  readonly breakAfterLevel = breakAfterLevel;

  readonly statusText = computed(() => statusLabel(this.t()?.status));
  readonly typeText = computed(() => typeLabel(this.t()?.type));

  readonly statusClass = computed(() => {
    const status = this.t()?.status;
    if (status === 'REGISTERING' || status === 'LATE_REGISTRATION') return 'open';
    if (status === 'FINAL_TABLE' || status === 'HEADS_UP') return 'hot';
    return isInProgress(status) ? 'live' : '';
  });

  readonly canRegister = computed(() => {
    const t = this.t();
    if (!t) return false;
    return (t.status === 'REGISTERING' || t.lateRegistrationOpen) && t.registeredPlayers < t.maxPlayers;
  });

  readonly spotsLeft = computed(() => {
    const t = this.t();
    return t ? Math.max(0, t.maxPlayers - t.registeredPlayers) : 0;
  });

  /** Seconds on the clock: the break while on one, otherwise the level; frozen when paused. */
  readonly clockSeconds = computed(() => {
    const t = this.t();
    if (!t) return 0;
    const reported = t.onBreak ? t.secondsLeftInBreak : t.secondsToNextLevel;
    if (t.status === 'PAUSED') return reported;
    return secondsLeftSince(reported, this.receivedAt(), this.now());
  });

  readonly clockTotal = computed(() => {
    const t = this.t();
    if (!t) return 1;
    return (t.onBreak ? t.breakDurationMinutes : t.levelDurationMinutes) * 60;
  });

  readonly rebuyCountdown = computed(() => {
    const me = this.me();
    if (!me) return 0;
    return Math.ceil(secondsLeftSince(me.rebuySecondsLeft, this.receivedAt(), this.now()));
  });

  readonly startsIn = computed(() => {
    const start = this.t()?.scheduledStartTime;
    if (!start) return '';
    return formatClock((new Date(start).getTime() - this.now()) / 1000);
  });

  /** How long until registration opens, or '' once it has. */
  readonly opensIn = computed(() => {
    const t = this.t();
    if (!t?.registrationOpensAt || t.status !== 'REGISTERING') return '';
    const seconds = (new Date(t.registrationOpensAt).getTime() - this.now()) / 1000;
    return seconds > 0 ? formatClock(seconds) : '';
  });

  readonly winnerName = computed(() =>
    this.t()?.players.find(p => p.finishPosition === 1)?.playerName ?? '');

  ngOnInit(): void {
    const id = this.route.snapshot.paramMap.get('id');
    if (id) {
      this.store.loadTournament(id);
      this.store.follow(id);
    }
  }

  ngOnDestroy(): void {
    this.store.stopFollowing();
  }

  cancel(): void {
    const t = this.t();
    this.confirmingCancel.set(false);
    if (t) {
      this.store.cancel(t.id, this.cancelReason().trim() || null);
      this.cancelReason.set('');
    }
  }

  onSaved(): void {
    this.editing.set(false);
    const t = this.t();
    if (t) this.store.loadTournament(t.id);
  }

  isOverStatus(): boolean {
    return isOver(this.t()?.status);
  }
}
