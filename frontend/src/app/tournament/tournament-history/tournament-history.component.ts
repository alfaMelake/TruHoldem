import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';

import { IconComponent } from '../../shared/icon/icon.component';
import { TournamentService } from '../../services/tournament.service';
import {
  PlayerTournamentHistory,
  TournamentEntryResult,
  entryStatusLabel,
  ordinal,
  statusLabel,
  typeLabel,
} from '../../model/tournament';

/**
 * The signed-in player's tournament record: how many they have played, cashed and won,
 * their best and average finish, and every entry with its result. Kept apart from the cash
 * game's statistics; amounts are play chips.
 */
@Component({
  selector: 'app-tournament-history',
  standalone: true,
  imports: [DatePipe, DecimalPipe, RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="history" data-cy="tournament-history">
      <header>
        <a class="back-link" routerLink="/tournaments">← Tournaments</a>
        <h1>My tournaments</h1>
        <p class="subtitle">Your results, entry by entry. Cash-game statistics are kept separately.</p>
      </header>

      @if (loading()) {
        <div class="state"><div class="spinner"></div><p>Loading your results…</p></div>
      } @else if (error()) {
        <div class="state" role="alert" data-cy="history-error">
          <app-icon name="warning" [size]="20" />
          <p>{{ error() }}</p>
          <button type="button" class="btn btn-secondary btn-sm" (click)="load()">Try again</button>
        </div>
      } @else if (history(); as h) {
        @if (h.results.length === 0) {
          <div class="state" data-cy="history-empty">
            <p>You have not entered a tournament yet.</p>
            <a class="btn btn-primary" routerLink="/tournaments">Find one</a>
          </div>
        } @else {
          <dl class="totals" data-cy="history-totals">
            <div><dt>Played</dt><dd class="numeric" data-cy="played">{{ h.tournamentsPlayed }}</dd></div>
            <div><dt>Entries</dt><dd class="numeric">{{ h.entries }}</dd></div>
            <div><dt>Cashes</dt><dd class="numeric" data-cy="cashes">{{ h.cashes }}</dd></div>
            <div><dt>Wins</dt><dd class="numeric" data-cy="wins">{{ h.wins }}</dd></div>
            <div><dt>Best finish</dt><dd class="numeric">{{ h.bestFinish ? ordinal(h.bestFinish) : '—' }}</dd></div>
            <div><dt>Average finish</dt><dd class="numeric">{{ h.averageFinish !== null ? (h.averageFinish | number: '1.0-1') : '—' }}</dd></div>
            <div><dt>Prizes</dt><dd class="numeric money">{{ h.totalPrizes | number }}</dd></div>
            <div><dt>Buy-ins</dt><dd class="numeric">{{ h.totalBuyIns | number }}</dd></div>
            <div><dt>Net</dt><dd class="numeric" [class.money]="net() > 0" [class.loss]="net() < 0" data-cy="net">{{ signed(net()) }}</dd></div>
          </dl>

          <div class="results" role="table" aria-label="Your entries">
            <div class="row head" role="row">
              <span role="columnheader">Tournament</span>
              <span role="columnheader">Finish</span>
              <span role="columnheader" class="num">Prize</span>
              <span role="columnheader" class="when">Played</span>
            </div>
            @for (r of h.results; track r.tournamentId + '-' + r.entryNumber) {
              <a class="row" role="row" [routerLink]="['/tournaments', r.tournamentId]" data-cy="history-row">
                <span role="cell" class="name">
                  {{ r.tournamentName }}
                  <span class="muted">{{ typeLabel(r.type) }}@if (r.entryNumber > 1) { · entry {{ r.entryNumber }} }</span>
                </span>
                <span role="cell" data-cy="history-finish">{{ finish(r) }}</span>
                <span role="cell" class="num" [class.money]="r.prizeWon > 0">{{ r.prizeWon > 0 ? (r.prizeWon | number) : '—' }}</span>
                <span role="cell" class="when muted">{{ (r.endTime ?? r.startTime) ? ((r.endTime ?? r.startTime) | date: 'd MMM y') : '—' }}</span>
              </a>
            }
          </div>
        }
      }
    </div>
  `,
  styles: [`
    .history { max-width: 1000px; margin: 0 auto; padding: var(--space-6) var(--space-5) var(--space-10); }
    header { margin-bottom: var(--space-5); }
    .back-link { color: var(--text-muted); font-size: var(--text-sm); text-decoration: none; }
    h1 { margin: var(--space-2) 0 0; font-size: var(--text-xl); color: var(--text-primary); }
    .subtitle { margin: var(--space-1) 0 0; color: var(--text-muted); font-size: var(--text-sm); }
    .state { display: flex; flex-direction: column; align-items: center; gap: var(--space-3); padding: var(--space-10); color: var(--text-muted); }

    .totals { display: grid; grid-template-columns: repeat(auto-fit, minmax(120px, 1fr)); gap: var(--space-3); margin: 0 0 var(--space-5); }
    .totals div { padding: var(--space-3); background: var(--bg-secondary); border: 1px solid var(--border-subtle); border-radius: var(--radius-md); }
    dt { font-size: var(--text-2xs); color: var(--text-muted); text-transform: uppercase; letter-spacing: 0.05em; }
    dd { margin: var(--space-1) 0 0; font-size: var(--text-lg); font-weight: var(--weight-semibold); color: var(--text-primary); }

    .results { display: flex; flex-direction: column; gap: 2px; }
    .row { display: grid; grid-template-columns: minmax(0, 1fr) 8rem 6rem 7rem; gap: var(--space-3); align-items: center;
      padding: var(--space-2) var(--space-3); border-radius: var(--radius-sm); background: var(--fill-subtle);
      color: var(--text-primary); font-size: var(--text-sm); text-decoration: none; }
    a.row:hover { background: var(--fill-muted); }
    .row.head { background: none; color: var(--text-muted); font-size: var(--text-2xs); text-transform: uppercase; letter-spacing: 0.05em; }
    .name { display: flex; flex-direction: column; min-width: 0; overflow: hidden; text-overflow: ellipsis; }
    .name .muted { font-size: var(--text-xs); }
    .num { text-align: right; }
    .muted { color: var(--text-muted); }
    .money { color: var(--success); }
    .loss { color: var(--danger); }

    @media (width <= 640px) {
      .history { padding: var(--space-4) var(--space-4) var(--space-8); }
      .row { grid-template-columns: minmax(0, 1fr) 5.5rem 4.5rem; }
      .when { display: none; }
    }
  `],
})
export class TournamentHistoryComponent implements OnInit {
  private readonly api = inject(TournamentService);

  readonly history = signal<PlayerTournamentHistory | null>(null);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);

  readonly ordinal = ordinal;
  readonly typeLabel = typeLabel;

  readonly net = computed(() => {
    const h = this.history();
    return h ? h.totalPrizes - h.totalBuyIns : 0;
  });

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.error.set(null);
    this.api.history().subscribe({
      next: history => {
        this.history.set(history);
        this.loading.set(false);
      },
      error: (err: HttpErrorResponse) => {
        this.error.set(err.error?.message ?? 'Your results could not be loaded.');
        this.loading.set(false);
      },
    });
  }

  /** Where an entry finished, or why it has no place. */
  finish(r: TournamentEntryResult): string {
    if (r.finishPosition) return `${ordinal(r.finishPosition)} of ${r.entries}`;
    if (r.status === 'DISQUALIFIED') return 'Disqualified';
    if (r.tournamentStatus === 'CANCELLED') return 'Cancelled';
    if (r.status === 'ELIMINATED') return 'Out · place pending';
    if (r.status === 'PLAYING' || r.status === 'AWAITING_REBUY') return 'Still in';
    if (r.status === 'REGISTERED') return statusLabel(r.tournamentStatus);
    return entryStatusLabel(r.status);
  }

  signed(amount: number): string {
    return `${amount > 0 ? '+' : ''}${amount.toLocaleString('en-US')}`;
  }
}
