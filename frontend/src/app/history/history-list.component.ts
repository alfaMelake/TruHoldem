import { Component, OnInit, OnDestroy, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterModule } from '@angular/router';
import { IconComponent } from '../shared/icon/icon.component';
import { Subject } from 'rxjs';
import { takeUntil } from 'rxjs/operators';
import { describeHttpError } from '../shared/http-error';
import { HandHistoryService, HandScope, HandSummary } from '../services/hand-history.service';

@Component({
  selector: 'app-history-list',
  standalone: true,
  imports: [CommonModule, RouterModule, IconComponent],
  template: `
    <div class="history-container" data-cy="history-page">
      <div class="history-header" data-cy="history-header">
        <h1 data-cy="history-title">Hand history</h1>
        <p class="subtitle" data-cy="history-subtitle">Review your past hands and learn from them</p>
        <div class="scope-tabs" role="tablist" aria-label="Which hands">
          @for (option of scopes; track option.value) {
            <button type="button" role="tab" class="scope-tab" [class.is-active]="scope === option.value"
              [attr.aria-selected]="scope === option.value" (click)="setScope(option.value)"
              [attr.data-cy]="'scope-' + option.value">{{ option.label }}</button>
          }
          @if (scope === 'tournament') {
            <a routerLink="/tournaments/history/me" class="scope-link" data-cy="my-tournaments-link">My tournament results →</a>
          }
        </div>
      </div>

      @if (isLoading) {
        <div class="loading-state" data-cy="loading-state">
          <div class="spinner" data-cy="spinner"></div>
          <p>Loading hand history...</p>
        </div>
      } @else if (error) {
        <div class="error-state" data-cy="error-state" role="alert">
          <app-icon name="warning" [size]="20" />
          <p data-cy="error-message">{{ error }}</p>
          <button class="btn-secondary btn-sm" (click)="loadHistory()" data-cy="retry-btn">Try again</button>
        </div>
      } @else if (hands.length === 0) {
        <div class="empty-state" data-cy="empty-state">
          <div class="empty-state-art"><app-icon name="cards" [size]="64" [strokeWidth]="1" /></div>
          <h2 data-cy="empty-title">No hands played yet</h2>
          <p>Start playing to build your hand history!</p>
          <a routerLink="/lobby" class="btn-primary" data-cy="play-now-btn">Find a table</a>
        </div>
      } @else {
        <div class="stats-summary" data-cy="stats-summary">
          <div class="stat-card" data-cy="total-hands-card">
            <span class="stat-value" data-cy="total-hands-value">{{ hands.length }}</span>
            <span class="stat-label">Recent Hands</span>
          </div>
          <div class="stat-card" data-cy="total-winnings-card">
            <span class="stat-value" data-cy="total-winnings-value">{{ signed(net) }}</span>
            <span class="stat-label">Net Result</span>
          </div>
          <div class="stat-card" data-cy="win-rate-card">
            <span class="stat-value" data-cy="win-rate-value">{{ winRate | number:'1.1-1' }}%</span>
            <span class="stat-label">Win Rate</span>
          </div>
        </div>

        <div class="history-list" data-cy="history-list" role="list">
          @for (hand of hands; track hand.id; let i = $index) {
            <a [routerLink]="['/replay', hand.id]" 
               class="hand-card" 
               [attr.data-cy]="'hand-card-' + i"
               data-cy="hand-card"
               role="listitem">
              <div class="hand-info" data-cy="hand-info">
                <span class="hand-number" data-cy="hand-number">#{{ hand.handNumber }}</span>
                <span class="hand-result" [class.win]="hand.won" [class.loss]="!hand.won" data-cy="hand-result">
                  {{ resultOf(hand) }}
                </span>
                @if (hand.net !== null) {
                  <span class="hand-net" [class.win]="hand.net > 0" data-cy="hand-net">{{ signed(hand.net) }}</span>
                }
              </div>
              <div class="hand-details" data-cy="hand-details">
                <span class="hand-type" data-cy="hand-type">{{ resultLine(hand) }}</span>
                @if ((hand.runoutCount ?? 1) === 2) {
                  <span class="run-tag" data-cy="hand-run-twice">Run twice</span>
                }
                <span class="hand-pot" data-cy="hand-pot" title="Pot">
                  {{ hand.finalPot | number }}
                </span>
              </div>
              <div class="hand-meta" data-cy="hand-meta">
                <span class="hand-date" data-cy="hand-date">{{ hand.playedAt | date:'short' }}</span>
                <span class="replay-hint" data-cy="replay-hint">View replay →</span>
              </div>
            </a>
          }
        </div>
      }

      <div class="back-link" data-cy="back-link">
        <a routerLink="/" class="btn-quiet btn-sm" data-cy="back-to-home-btn"><app-icon name="back" [size]="15" /> Back home</a>
      </div>
    </div>
  `,
  styles: [`
    :host { display: block; }

    .history-container {
      max-width: 1000px;
      margin: 0 auto;
      padding: var(--space-6) var(--space-5) var(--space-10);
    }

    .history-header { margin-bottom: var(--space-5); }

    .history-header h1 {
      font-size: var(--text-xl);
      font-weight: var(--weight-bold);
      letter-spacing: -0.02em;
    }

    .subtitle {
      margin-top: var(--space-1);
      color: var(--text-muted);
      font-size: var(--text-base);
    }

    .scope-tabs { display: flex; align-items: center; gap: var(--space-2); flex-wrap: wrap; margin-top: var(--space-4); }
    .scope-tab {
      padding: 6px var(--space-4);
      background: var(--fill-subtle);
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-pill);
      color: var(--text-secondary);
      font-size: var(--text-sm);
      cursor: pointer;
    }
    .scope-tab.is-active { border-color: var(--accent); color: var(--text-primary); background: var(--accent-dim); }
    .scope-link { margin-left: auto; color: var(--accent); font-size: var(--text-sm); text-decoration: none; }

    .loading-state,
    .error-state {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: var(--space-3);
      padding: var(--space-12);
      color: var(--text-muted);
      text-align: center;
    }

    .error-state { color: var(--danger-hover); }

    .empty-state { padding: var(--space-12) var(--space-6); }

    .empty-state h2 {
      font-size: var(--text-lg);
      font-weight: var(--weight-semibold);
      color: var(--text-primary);
    }

    .empty-state p {
      color: var(--text-muted);
      font-size: var(--text-base);
    }

    .stats-summary {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
      gap: var(--space-3);
      margin-bottom: var(--space-5);
    }

    .stat-card {
      display: flex;
      flex-direction: column;
      gap: 2px;
      padding: var(--space-4);
      background: var(--bg-surface);
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-lg);
    }

    .stat-value {
      color: var(--accent);
      font-family: var(--font-numeric);
      font-variant-numeric: tabular-nums;
      font-size: var(--text-xl);
      font-weight: var(--weight-bold);
      line-height: 1.1;
    }

    .stat-label {
      color: var(--text-muted);
      font-size: var(--text-2xs);
      text-transform: uppercase;
      letter-spacing: 0.05em;
    }

    /* One row per hand: a dense list, not a grid of cards. A hand history is
       scanned top to bottom for an outcome and a pot size. */
    .history-list {
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-lg);
      overflow: hidden;
    }

    .hand-card {
      display: grid;
      grid-template-columns: minmax(120px, 0.7fr) 1fr auto;
      align-items: center;
      gap: var(--space-4);
      padding: var(--space-3) var(--space-4);
      background: var(--bg-surface);
      border-bottom: 1px solid var(--border-subtle);
      transition: background var(--duration-fast) var(--ease-out);
    }

    .hand-card:last-child { border-bottom: 0; }
    .hand-card:hover { background: var(--bg-elevated); }
    .hand-card:hover .replay-hint { color: var(--accent); }

    .hand-info {
      display: flex;
      align-items: center;
      gap: var(--space-3);
    }

    .hand-number {
      color: var(--text-muted);
      font-family: var(--font-numeric);
      font-variant-numeric: tabular-nums;
      font-size: var(--text-sm);
    }

    .hand-result {
      padding: 2px var(--space-2);
      border-radius: var(--radius-sm);
      font-size: var(--text-2xs);
      font-weight: var(--weight-semibold);
      text-transform: uppercase;
      letter-spacing: 0.05em;
    }

    .hand-result.win { background: var(--success-dim); color: var(--success); }
    .hand-result.loss { background: var(--fill-muted); color: var(--text-muted); }

    .hand-net {
      color: var(--text-secondary);
      font-family: var(--font-numeric);
      font-variant-numeric: tabular-nums;
      font-size: var(--text-sm);
    }

    .hand-net.win { color: var(--success); }

    .hand-details {
      display: flex;
      align-items: baseline;
      gap: var(--space-3);
      min-width: 0;
    }

    .hand-type {
      overflow: hidden;
      color: var(--text-secondary);
      font-size: var(--text-base);
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .run-tag {
      flex: none;
      padding: 1px var(--space-2);
      border-radius: var(--radius-pill);
      background: var(--accent-dim);
      color: var(--text-secondary);
      font-size: var(--text-2xs);
      white-space: nowrap;
    }

    .hand-pot {
      color: var(--text-primary);
      font-family: var(--font-numeric);
      font-variant-numeric: tabular-nums;
      font-size: var(--text-base);
      font-weight: var(--weight-semibold);
    }

    .hand-meta {
      display: flex;
      align-items: center;
      gap: var(--space-4);
      justify-content: flex-end;
    }

    .hand-date {
      color: var(--text-faint);
      font-size: var(--text-xs);
      white-space: nowrap;
    }

    .replay-hint {
      color: var(--text-muted);
      font-size: var(--text-xs);
      white-space: nowrap;
      transition: color var(--duration-fast) var(--ease-out);
    }

    .back-link { margin-top: var(--space-5); }

    @media (width <= 720px) {
      .history-container { padding: var(--space-4) var(--space-4) var(--space-8); }

      .hand-card {
        grid-template-columns: 1fr auto;
        row-gap: var(--space-2);
      }

      .hand-details { grid-column: 1; }
      .hand-meta { grid-column: 2; grid-row: 1 / span 2; flex-direction: column; align-items: flex-end; gap: var(--space-1); }
      .replay-hint { display: none; }
    }
  `]
})
export class HistoryListComponent implements OnInit, OnDestroy {
  private readonly historyService = inject(HandHistoryService);
  private readonly destroy$ = new Subject<void>();

  hands: HandSummary[] = [];
  isLoading = false;
  error: string | null = null;

  /** Cash hands and tournament hands are kept apart, as their statistics are. */
  scope: HandScope = 'cash';
  readonly scopes: { value: HandScope; label: string }[] = [
    { value: 'cash', label: 'Cash games' },
    { value: 'tournament', label: 'Tournaments' },
  ];

  setScope(scope: HandScope): void {
    if (scope === this.scope) return;
    this.scope = scope;
    this.loadHistory();
  }

  /** What all these hands came to. */
  get net(): number {
    return this.hands.reduce((sum, hand) => sum + (hand.net ?? 0), 0);
  }

  get winRate(): number {
    if (this.hands.length === 0) return 0;
    return (this.hands.filter(hand => hand.won).length / this.hands.length) * 100;
  }

  /**
   * Who won the hand. One winner: their name and what they won with. A split -- between tied
   * hands, side pots or the two runs of a board run twice -- every winner and what each took.
   */
  resultLine(hand: HandSummary): string {
    const winners = hand.winners ?? [];
    if (winners.length > 1) {
      return winners.map(w => `${w.playerName} ${w.amount.toLocaleString('en-US')}`).join(' · ');
    }
    return hand.winningHandDescription ? `${hand.winnerName}: ${hand.winningHandDescription}` : hand.winnerName;
  }

  /** A hand let go for nothing was not lost. */
  resultOf(hand: HandSummary): string {
    if (hand.won) return 'Won';
    return hand.net === 0 ? 'Folded' : 'Lost';
  }

  signed(amount: number): string {
    return `${amount > 0 ? '+' : ''}${amount.toLocaleString('en-US')}`;
  }

  ngOnInit(): void {
    this.loadHistory();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  loadHistory(): void {
    this.isLoading = true;
    this.error = null;

    this.historyService.getOwnHands(this.scope)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: hands => {
          this.hands = hands;
          this.isLoading = false;
        },
        error: err => {
          this.error = describeHttpError(err);
          this.isLoading = false;
        }
      });
  }
}
