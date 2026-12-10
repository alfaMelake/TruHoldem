import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';

import { LiveTable } from '../../model/admin-cash';
import { AdminCashService } from '../../services/admin-cash.service';
import { chips, messageOf } from '../admin-format';
import { ADMIN_PAGE_STYLES } from '../admin-page.styles';

/** How often the monitor asks again while the page is visible. */
export const LIVE_REFRESH_MS = 3000;

/**
 * The tables with players, as they stand: stacks, bets, the street, the pot, whose turn it is
 * and how long the hand has run. Read-only, and never anybody's cards -- the server sends none.
 * Anything done to a player is done from their own page, where it asks for a reason.
 */
@Component({
  selector: 'app-admin-cash-live',
  standalone: true,
  imports: [DatePipe, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-cash-live">
      <header class="page-head">
        <div>
          <h1>Live</h1>
          <p class="muted small">Read-only, refreshed every few seconds. No cards are shown during a hand.
            To act on a player, open their page.</p>
        </div>
        <span class="muted small">
          @if (updatedAt()) { Updated {{ updatedAt() | date: 'HH:mm:ss' }} }
          <button type="button" class="btn btn-ghost btn-sm" (click)="refresh()" [disabled]="loading()">Refresh</button>
        </span>
      </header>

      @if (error()) {
        <div class="banner danger" role="alert">{{ error() }}</div>
      }

      <div class="live-grid">
        @for (t of tables(); track t.id) {
          <section class="panel live-table" data-cy="admin-live-table">
            <header class="live-head">
              <div class="name"><strong>{{ t.name }}</strong>
                <span class="muted small">{{ chips(t.smallBlind) }}/{{ chips(t.bigBlind) }} ·
                  <span class="mode" [attr.data-mode]="t.moneyMode">{{ t.moneyMode === 'REAL' ? 'Real money' : 'Free chips' }}</span></span></div>
              <span class="status" [attr.data-status]="t.status">{{ t.status === 'RUNNING' ? 'Dealing' : 'Waiting' }}</span>
            </header>
            @if (t.status === 'RUNNING' && t.phase) {
              <dl class="kv hand">
                <div><dt>Hand</dt><dd class="numeric">#{{ t.handNumber }}</dd></div>
                <div><dt>Street</dt><dd>{{ street(t.phase) }}{{ t.runCount === 2 ? ' · twice' : '' }}</dd></div>
                <div><dt>Pot</dt><dd class="numeric">{{ chips(t.pot) }}</dd></div>
                <div><dt>To call</dt><dd class="numeric">{{ chips(t.currentBet) }}</dd></div>
                <div><dt>To act</dt><dd>{{ t.toAct ?? '—' }}</dd></div>
                <div><dt>Hand time</dt><dd class="numeric">{{ duration(t.handSeconds) }}</dd></div>
              </dl>
            }
            <div class="rows seats">
              @for (s of t.seats; track s.playerId) {
                <div class="row" [class.to-act]="s.toAct" data-cy="admin-live-seat">
                  <span class="muted small numeric">{{ s.seat + 1 }}</span>
                  <span class="name">{{ s.name }}
                    <span class="muted small">{{ flags(s) }}</span></span>
                  <span class="num numeric">{{ chips(s.stack) }}@if (s.pendingTopUp) {<span class="muted small"> +{{ chips(s.pendingTopUp) }}</span>}</span>
                  <span class="num numeric muted">{{ s.bet ? chips(s.bet) : '' }}</span>
                  <span>@if (s.userId) { <a [routerLink]="['/admin/cash/players', s.userId]" class="small">Player</a> }</span>
                </div>
              }
            </div>
          </section>
        } @empty {
          <p class="muted">{{ loading() ? 'Loading…' : 'Nobody is seated at a cash table.' }}</p>
        }
      </div>
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .live-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 24rem), 1fr)); gap: var(--space-4); }
    .live-table { margin: 0; display: flex; flex-direction: column; gap: var(--space-3); }
    .live-head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--space-2); }
    .hand { grid-template-columns: repeat(3, minmax(0, 1fr)); }
    .seats .row { grid-template-columns: 1.25rem minmax(0, 1fr) 4.5rem 3rem 3.25rem; gap: var(--space-2); }
    .row.to-act { outline: 1px solid var(--border-accent); }
  `],
})
export class AdminCashLiveComponent implements OnInit {
  private readonly api = inject(AdminCashService);
  private readonly destroyRef = inject(DestroyRef);

  readonly tables = signal<LiveTable[]>([]);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly updatedAt = signal<Date | null>(null);
  readonly chips = chips;

  ngOnInit(): void {
    this.refresh();
    const timer = setInterval(() => {
      if (typeof document === 'undefined' || document.visibilityState === 'visible') this.refresh();
    }, LIVE_REFRESH_MS);
    this.destroyRef.onDestroy(() => clearInterval(timer));
  }

  refresh(): void {
    this.loading.set(true);
    this.api.live().subscribe({
      next: tables => {
        this.tables.set(tables);
        this.loading.set(false);
        this.error.set(null);
        this.updatedAt.set(new Date());
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The tables could not be read.'));
      },
    });
  }

  street(phase: string): string {
    const names: Record<string, string> = { PRE_FLOP: 'Preflop', FLOP: 'Flop', TURN: 'Turn', RIVER: 'River', SHOWDOWN: 'Showdown' };
    return names[phase] ?? phase;
  }

  duration(seconds: number | null): string {
    if (seconds === null || seconds === undefined) return '—';
    const m = Math.floor(seconds / 60);
    const s = seconds % 60;
    return m > 0 ? `${m}m ${String(s).padStart(2, '0')}s` : `${s}s`;
  }

  flags(s: LiveTable['seats'][number]): string {
    const out: string[] = [];
    if (s.toAct) out.push('to act');
    if (s.allIn) out.push('all in');
    if (s.folded) out.push('folded');
    if (s.sittingOut) out.push('sitting out');
    if (s.away) out.push('away');
    if (s.leaving) out.push('leaving');
    return out.join(' · ');
  }
}
