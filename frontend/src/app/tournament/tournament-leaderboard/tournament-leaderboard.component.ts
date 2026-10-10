import { Component, ChangeDetectionStrategy, computed, input } from '@angular/core';
import { DecimalPipe } from '@angular/common';

import { TournamentStanding, ordinal } from '../../model/tournament';

/**
 * The standings: players still in by chip count, then everybody out by where they
 * finished and what they won. The server sends them already in that order.
 */
@Component({
  selector: 'app-tournament-leaderboard',
  standalone: true,
  imports: [DecimalPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="leaderboard" [class.compact]="compact()" data-cy="tournament-leaderboard">
      <header class="leaderboard-header">
        <h3>Standings</h3>
        <span class="player-count" data-cy="players-remaining">
          {{ active().length }}/{{ players().length }} left
        </span>
      </header>

      <div class="player-list" role="list">
        @for (player of displayed(); track player.playerId) {
          <div
            class="player-row"
            role="listitem"
            [class.me]="player.playerId === myPlayerId()"
            [class.out]="isOut(player)"
            [class.in-the-money]="isOut(player) && (player.prizeWon ?? 0) > 0"
            [attr.data-cy]="'leaderboard-player-' + player.rank"
          >
            <span class="rank numeric">
              @if (isOut(player)) { {{ ordinal(player.finishPosition) }} } @else { {{ player.rank }} }
            </span>
            <span class="player-name">
              {{ player.playerName }}
              @if (player.playerId === myPlayerId()) { <span class="you-badge">You</span> }
            </span>
            @if (!compact() && player.tableNumber) {
              <span class="table-no" title="Table">T{{ player.tableNumber }}</span>
            }
            <span class="player-chips numeric">
              @if (player.status === 'AWAITING_REBUY') {
                <span class="muted">rebuying…</span>
              } @else if (isOut(player)) {
                @if ((player.prizeWon ?? 0) > 0) {
                  <span class="prize">+{{ player.prizeWon | number }}</span>
                } @else {
                  <span class="muted">Out</span>
                }
              } @else {
                {{ player.chips | number }}
              }
            </span>
            @if (!compact() && player.bountiesCollected > 0) {
              <span class="bounties" title="Knockouts">✕{{ player.bountiesCollected }}</span>
            }
          </div>
        } @empty {
          <p class="empty">No players yet.</p>
        }
      </div>

      @if (compact() && players().length > displayed().length) {
        <p class="more">and {{ players().length - displayed().length }} more</p>
      }
    </div>
  `,
  styles: [`
    .leaderboard { display: flex; flex-direction: column; gap: var(--space-3); }
    .leaderboard-header { display: flex; align-items: baseline; justify-content: space-between; }
    .leaderboard-header h3 { margin: 0; font-size: var(--text-md); color: var(--text-primary); }
    .player-count { font-size: var(--text-xs); color: var(--text-muted); }

    .player-list { display: flex; flex-direction: column; gap: 2px; }
    .compact .player-list { max-height: 60vh; overflow-y: auto; }

    .player-row {
      display: grid;
      grid-template-columns: 2.75rem 1fr auto auto auto;
      align-items: center;
      gap: var(--space-2);
      padding: var(--space-2) var(--space-3);
      border-radius: var(--radius-sm);
      background: var(--fill-subtle);
      font-size: var(--text-sm);
    }
    .compact .player-row { grid-template-columns: 2.25rem 1fr auto; padding: 6px var(--space-2); }
    .player-row.me { background: var(--success-dim); outline: 1px solid var(--success); }
    .player-row.out { opacity: 0.6; }
    .player-row.in-the-money { opacity: 0.9; }

    .rank { color: var(--text-muted); font-size: var(--text-xs); }
    .player-name { color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .you-badge {
      margin-left: var(--space-1);
      padding: 0 6px;
      border-radius: var(--radius-pill);
      background: var(--success-dim);
      color: var(--success);
      font-size: var(--text-2xs);
    }
    .table-no { color: var(--text-faint); font-size: var(--text-xs); }
    .player-chips { color: var(--text-primary); text-align: right; }
    .prize { color: var(--success); font-weight: var(--weight-semibold); }
    .muted { color: var(--text-muted); }
    .bounties { color: var(--warning); font-size: var(--text-xs); }
    .empty, .more { margin: 0; color: var(--text-muted); font-size: var(--text-sm); }
  `]
})
export class TournamentLeaderboardComponent {
  readonly players = input<TournamentStanding[]>([]);
  readonly myPlayerId = input<string | null>(null);
  readonly compact = input<boolean>(false);

  readonly active = computed(() => this.players().filter(p => !this.isOut(p)));

  readonly displayed = computed(() => {
    const all = this.players();
    if (!this.compact()) return all;
    // Keep the viewer's own row in view in the short list.
    const top = all.slice(0, 12);
    const me = all.find(p => p.playerId === this.myPlayerId());
    return me && !top.includes(me) ? [...top, me] : top;
  });

  readonly ordinal = ordinal;

  isOut(player: TournamentStanding): boolean {
    return player.status === 'ELIMINATED' || player.status === 'FINISHED' || player.status === 'WITHDRAWN';
  }
}
