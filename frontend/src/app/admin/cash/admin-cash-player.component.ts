import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Observable } from 'rxjs';

import { CashCurrentSeat, CashPlayerDetail } from '../../model/admin-cash';
import { AdminCashService } from '../../services/admin-cash.service';
import { AdminConfirmDialogComponent, AdminConfirmation } from '../admin-confirm-dialog.component';
import { birr, chips, messageOf } from '../admin-format';
import { ADMIN_PAGE_STYLES } from '../admin-page.styles';

type PlayerAction =
  | { kind: 'remove'; seat: CashCurrentSeat }
  | { kind: 'restrict' }
  | { kind: 'lift' }
  | { kind: 'signOut' };

/**
 * One player's cash games: their wallet, the seats they hold, their stays and recent hands, and
 * what an administrator may do about them. Each action asks for a reason, which the server
 * writes to the audit log; none interrupts a hand.
 */
@Component({
  selector: 'app-admin-cash-player',
  standalone: true,
  imports: [DatePipe, RouterLink, AdminConfirmDialogComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-cash-player">
      <a routerLink="/admin/cash/players" class="small">← Players</a>
      @if (error()) {
        <div class="banner danger section-gap" role="alert">{{ error() }}</div>
      }
      @if (notice()) {
        <div class="banner ok section-gap" role="status">{{ notice() }}</div>
      }

      @if (detail(); as d) {
        <header class="page-head section-gap">
          <div>
            <h1>{{ d.player.username }}</h1>
            <p class="muted small mono">{{ d.player.userId }}</p>
          </div>
          <div class="actions">
            <a class="btn btn-ghost btn-sm" [routerLink]="['/admin/wallet/players', d.player.userId]">Wallet</a>
            <a class="btn btn-ghost btn-sm" routerLink="/admin/cash/activity" [queryParams]="{ userId: d.player.userId }">Ledger</a>
            <button type="button" class="btn btn-secondary btn-sm" (click)="ask({ kind: 'signOut' })" data-cy="admin-player-signout">
              Sign out everywhere</button>
          </div>
        </header>

        @if (d.player.cashBlockedUntil) {
          <div class="banner warning" role="status" data-cy="admin-player-restricted">
            Kept from cash tables until {{ d.player.cashBlockedUntil | date: 'd MMM y, HH:mm' }}{{ d.player.cashBlockReason ? ': ' + d.player.cashBlockReason : '' }}
            <button type="button" class="btn btn-secondary btn-sm" (click)="ask({ kind: 'lift' })" data-cy="admin-player-lift">Let back</button>
          </div>
        } @else {
          <div class="actions">
            <button type="button" class="btn btn-secondary btn-sm" (click)="ask({ kind: 'restrict' })" data-cy="admin-player-restrict">
              Keep from cash tables…</button>
          </div>
        }

        <h2 class="section-gap">Wallet <span class="muted small">birr</span></h2>
        <div class="tiles">
          <div class="panel tile"><span class="tile-label">Available</span><span class="tile-value">{{ birr(d.wallet.available) }}</span></div>
          <div class="panel tile"><span class="tile-label">Held for withdrawals</span><span class="tile-value">{{ birr(d.wallet.held) }}</span></div>
          <div class="panel tile"><span class="tile-label">At tables</span><span class="tile-value">{{ birr(d.wallet.atTables) }}</span></div>
          <div class="panel tile"><span class="tile-label">Deposits waiting</span><span class="tile-value">{{ birr(d.wallet.pendingDeposits) }}</span></div>
        </div>

        <h2>Cash games <span class="muted small">chips, finished real-money stays</span></h2>
        <div class="tiles">
          <div class="panel tile"><span class="tile-label">Bought in</span><span class="tile-value">{{ chips(d.player.realBoughtIn) }}</span></div>
          <div class="panel tile"><span class="tile-label">Cashed out</span><span class="tile-value">{{ chips(d.player.realCashedOut) }}</span></div>
          <div class="panel tile"><span class="tile-label">Net</span>
            <span class="tile-value" [class.up]="d.player.net > 0" [class.down]="d.player.net < 0">{{ d.player.net > 0 ? '+' : '' }}{{ chips(d.player.net) }}</span></div>
          <div class="panel tile"><span class="tile-label">Hands</span><span class="tile-value">{{ chips(d.player.hands) }}</span>
            <span class="tile-sub">{{ d.player.sessions }} {{ d.player.sessions === 1 ? 'stay' : 'stays' }}</span></div>
          <div class="panel tile"><span class="tile-label">Rake attributed</span><span class="tile-value">{{ chips(d.player.rakeAttributed) }}</span>
            <span class="tile-sub">their share of pots raked</span></div>
        </div>

        <h2>Seats now</h2>
        <section class="panel">
          <div class="rows">
            @for (s of d.seats; track s.tableId) {
              <div class="row seat-row" data-cy="admin-player-seat">
                <span class="name">{{ s.tableName }} <span class="muted small">seat {{ s.seat + 1 }} ·
                  <span class="mode" [attr.data-mode]="s.moneyMode">{{ s.moneyMode === 'REAL' ? 'Real money' : 'Free chips' }}</span></span></span>
                <span class="num numeric">{{ chips(s.stack) }}@if (s.pendingTopUp) {<span class="muted small"> +{{ chips(s.pendingTopUp) }}</span>}</span>
                <span class="small muted">{{ s.leaving ? 'leaving' : s.inHand ? 'in a hand' : s.away ? 'away' : 'between hands' }}</span>
                <span>@if (!s.leaving) {
                  <button type="button" class="btn btn-ghost btn-sm" (click)="ask({ kind: 'remove', seat: s })"
                    data-cy="admin-player-remove">Remove from table</button> }</span>
              </div>
            } @empty { <p class="muted small">No seat at a cash table.</p> }
          </div>
        </section>

        <h2>Stays at tables</h2>
        <section class="panel">
          <div class="rows">
            <div class="row head stay-row"><span>Table</span><span>From</span><span>To</span><span class="num">In</span>
              <span class="num">Out</span><span class="num">Net</span><span>Ended</span></div>
            @for (s of d.sessions; track s.id) {
              <div class="row stay-row">
                <span class="name">{{ s.tableName }} <span class="muted small">{{ chips(s.smallBlind) }}/{{ chips(s.bigBlind) }} ·
                  <span class="mode" [attr.data-mode]="s.moneyMode">{{ s.moneyMode === 'REAL' ? 'Real money' : 'Free chips' }}</span></span></span>
                <span class="small">{{ s.startedAt | date: 'd MMM, HH:mm' }}</span>
                <span class="small">{{ s.endedAt ? (s.endedAt | date: 'd MMM, HH:mm') : 'seated' }}</span>
                <span class="num numeric">{{ chips(s.boughtIn) }}</span>
                <span class="num numeric">{{ s.status === 'CLOSED' ? chips(s.cashedOut) : '—' }}</span>
                <span class="num numeric" [class.up]="s.net > 0" [class.down]="s.net < 0">{{ s.status === 'CLOSED' ? (s.net > 0 ? '+' : '') + chips(s.net) : '—' }}</span>
                <span class="muted small">{{ endReason(s.endReason) }}</span>
              </div>
            } @empty { <p class="muted small">None yet.</p> }
          </div>
        </section>

        <h2>Recent hands</h2>
        <section class="panel">
          <div class="rows">
            <div class="row head hand-row"><span>Hand</span><span>Settled</span><span class="num">Pot</span>
              <span class="num">Rake</span><span class="num">Their result</span></div>
            @for (h of d.recentHands; track h.settlementId) {
              <a class="row hand-row" [routerLink]="['/admin/hands', h.settlementId]">
                <span class="numeric">#{{ h.handNumber }} <span class="mode" [attr.data-mode]="h.moneyMode">{{ h.moneyMode === 'REAL' ? 'Real' : 'Free' }}</span></span>
                <span class="small">{{ h.settledAt | date: 'd MMM, HH:mm:ss' }}</span>
                <span class="num numeric">{{ chips(h.totalInPot) }}</span>
                <span class="num numeric">{{ chips(h.totalRake) }}</span>
                <span class="num numeric" [class.up]="h.net > 0" [class.down]="h.net < 0">{{ h.net > 0 ? '+' : '' }}{{ chips(h.net) }}</span>
              </a>
            } @empty { <p class="muted small">No hands yet.</p> }
          </div>
        </section>
      } @else if (loading()) {
        <div class="state"><span class="muted">Loading…</span></div>
      }

      @if (action(); as a) {
        @switch (a.kind) {
          @case ('remove') {
            <app-admin-confirm-dialog [title]="'Remove from ' + seatOf(a).tableName + '?'" confirmLabel="Remove" [danger]="true"
              message="As if they left: at once between hands; during a hand they are folded (an all-in hand plays on) and the seat goes when it ends. Their stack returns to their wallet."
              [busy]="busy()" [error]="dialogError()" (confirmed)="remove(seatOf(a), $event)" (cancelled)="action.set(null)" />
          }
          @case ('restrict') {
            <app-admin-confirm-dialog title="Keep from cash tables" confirmLabel="Restrict" [danger]="true"
              message="They cannot take a seat, top up or refill until then. Seats they hold now are kept; remove them separately if needed. The player is not shown your reason."
              valueLabel="For how many days" [valueMin]="1" [initialValue]="7"
              [busy]="busy()" [error]="dialogError()" (confirmed)="restrict($event)" (cancelled)="action.set(null)" />
          }
          @case ('lift') {
            <app-admin-confirm-dialog title="Let back to cash tables?" confirmLabel="Let back"
              message="They may take seats again at once." [busy]="busy()" [error]="dialogError()"
              (confirmed)="lift($event)" (cancelled)="action.set(null)" />
          }
          @case ('signOut') {
            <app-admin-confirm-dialog title="Sign out everywhere?" confirmLabel="Sign out" [danger]="true"
              message="At once: every device must sign in again, and an open table connection can make no more moves. Their seats stay; a seat with no page open is given up by the table in the usual way, its stack returned."
              [busy]="busy()" [error]="dialogError()" (confirmed)="signOut($event)" (cancelled)="action.set(null)" />
          }
        }
      }
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .seat-row { grid-template-columns: minmax(0, 1fr) 7rem 8rem auto; }
    .stay-row { grid-template-columns: minmax(0, 1.4fr) 7rem 7rem 5rem 5rem 5rem minmax(0, 0.8fr); }
    .hand-row { grid-template-columns: minmax(0, 1fr) 9rem 5rem 4rem 6rem; }
    .banner .btn { margin-left: auto; }
    @media (width <= 900px) { .stay-row, .hand-row { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } .row.head { display: none; } }
  `],
})
export class AdminCashPlayerComponent implements OnInit {
  private readonly api = inject(AdminCashService);
  private readonly route = inject(ActivatedRoute);

  readonly detail = signal<CashPlayerDetail | null>(null);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly busy = signal(false);
  readonly dialogError = signal<string | null>(null);
  readonly action = signal<PlayerAction | null>(null);

  readonly birr = birr;
  readonly chips = chips;

  private userId = '';

  ngOnInit(): void {
    this.userId = this.route.snapshot.paramMap.get('id') ?? '';
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.api.player(this.userId).subscribe({
      next: detail => {
        this.detail.set(detail);
        this.loading.set(false);
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The player could not be loaded.'));
      },
    });
  }

  ask(action: PlayerAction): void {
    this.dialogError.set(null);
    this.notice.set(null);
    this.action.set(action);
  }

  seatOf(action: PlayerAction): CashCurrentSeat {
    return (action as { seat: CashCurrentSeat }).seat;
  }

  endReason(reason: string | null): string {
    const names: Record<string, string> = {
      LEFT: 'left', ABSENT: 'disconnected', AWAY_EXPIRED: 'away too long', SWEPT: 'left during a hand', BUSTED: 'busted',
      REJOINED: 'sat down again', TABLE_REMOVED: 'table removed', ADMIN_REMOVED: 'removed by an administrator',
    };
    return reason ? names[reason] ?? reason : '';
  }

  remove(seat: CashCurrentSeat, confirmation: AdminConfirmation): void {
    this.run(this.api.removeFromTable(this.userId, seat.tableId, confirmation.reason),
      `Removed from ${seat.tableName}.`, 'The player could not be removed.');
  }

  restrict(confirmation: AdminConfirmation): void {
    const days = confirmation.value ?? 0;
    const until = new Date(Date.now() + days * 86_400_000).toISOString();
    this.run(this.api.restrict(this.userId, until, confirmation.reason),
      `Kept from cash tables for ${days} ${days === 1 ? 'day' : 'days'}.`, 'The restriction could not be set.');
  }

  lift(confirmation: AdminConfirmation): void {
    this.run(this.api.restrict(this.userId, null, confirmation.reason), 'Let back to cash tables.', 'The restriction could not be lifted.');
  }

  signOut(confirmation: AdminConfirmation): void {
    this.run(this.api.signOutEverywhere(this.userId, confirmation.reason), 'Signed out everywhere.', 'The player could not be signed out.');
  }

  private run(call: Observable<unknown>, done: string, failed: string): void {
    this.busy.set(true);
    call.subscribe({
      next: () => {
        this.busy.set(false);
        this.action.set(null);
        this.notice.set(done);
        this.load();
      },
      error: err => {
        this.busy.set(false);
        this.dialogError.set(messageOf(err, failed));
      },
    });
  }
}
