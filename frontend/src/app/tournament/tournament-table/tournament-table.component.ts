import { Component, inject, OnInit, OnDestroy, ChangeDetectionStrategy, computed, signal } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { interval, map } from 'rxjs';

import { TournamentStore } from '../../store/tournament.store';
import { BlindTimerComponent } from '../blind-timer/blind-timer.component';
import { TournamentLeaderboardComponent } from '../tournament-leaderboard/tournament-leaderboard.component';
import { GameTableComponent } from '../../game-table/game-table.component';
import {
  MyTournamentStatus,
  TournamentDetail,
  isInProgress,
  ordinal,
  secondsLeftSince,
} from '../../model/tournament';

/**
 * Playing (or watching) a tournament.
 *
 * The cards are played at an ordinary table -- the same table component the cash game
 * uses -- embedded under the tournament's own bar: the clock, the field, your place in
 * it, and whatever the tournament needs from you (a rebuy, the add-on). When the
 * tournament moves you to another table, the page follows you there by itself.
 *
 * `?table=<gameId>` watches a particular table instead of your own.
 */
@Component({
  selector: 'app-tournament-table',
  standalone: true,
  imports: [DecimalPipe, RouterLink, BlindTimerComponent, TournamentLeaderboardComponent, GameTableComponent],
  providers: [TournamentStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="tournament-play" data-cy="tournament-table">
      <header class="tournament-bar">
        <div class="bar-left">
          <a class="btn btn-ghost btn-sm" [routerLink]="['/tournaments', tournamentId]" data-cy="exit-btn">← Lobby</a>
          <div class="identity">
            <span class="name">{{ t()?.name ?? 'Tournament' }}</span>
            <span class="sub">
              @if (watchedTableNumber()) { Table {{ watchedTableNumber() }} }
              @if (spectating()) { · watching }
            </span>
          </div>
        </div>

        @if (t(); as t) {
          <app-blind-timer class="bar-timer"
            [currentBlinds]="t.currentBlinds"
            [nextBlinds]="t.nextBlinds"
            [secondsLeft]="clockSeconds()"
            [totalSeconds]="clockTotal()"
            [onBreak]="t.onBreak"
            [paused]="t.status === 'PAUSED'" />

          <dl class="stats">
            <div><dt>Left</dt><dd class="numeric" data-cy="players-left">{{ t.playersRemaining }}/{{ t.registeredPlayers }}</dd></div>
            <div><dt>Avg stack</dt><dd class="numeric">{{ t.averageStack | number }}</dd></div>
            @if (myRank()) {
              <div><dt>Your rank</dt><dd class="numeric rank" data-cy="my-rank">{{ myRank() }}</dd></div>
            }
            <div><dt>Prize pool</dt><dd class="numeric money">{{ t.prizePool | number }}</dd></div>
            @if (toTheMoney() > 0) {
              <div><dt>To the money</dt><dd class="numeric">{{ toTheMoney() }}</dd></div>
            }
          </dl>
        }
      </header>

      <!-- What the tournament needs from you, or wants you to know. -->
      <div class="notices">
        @if (t()?.status === 'PAUSED') {
          <div class="notice" data-cy="paused-notice">The tournament is paused. Hands in progress finish; the clock is stopped.</div>
        }
        @if (t()?.onBreak) {
          <div class="notice success" data-cy="break-overlay">
            Break — play resumes in {{ breakLeft() }}.
            @if (me()?.canAddOn) {
              <button type="button" class="btn btn-success btn-sm" (click)="store.addOn(tournamentId)" [disabled]="busy()" data-cy="addon-btn">
                Add-on: {{ t()!.addOnChips | number }} chips for {{ t()!.addOnAmount | number }}
              </button>
            }
          </div>
        }
        @if (t()?.handForHand) {
          <div class="notice warning" data-cy="hand-for-hand">Hand-for-hand on the bubble: every table waits for the others between hands.</div>
        }
        @if (me()?.awaitingRebuy) {
          <div class="notice warning" data-cy="rebuy-offer">
            You are out of chips. Rebuy within {{ rebuyLeft() }}s to stay in the tournament.
            <button type="button" class="btn btn-success btn-sm" (click)="store.rebuy(tournamentId)" [disabled]="busy()" data-cy="rebuy-btn">
              Rebuy {{ t()?.startingChips | number }} for {{ t()?.rebuyAmount | number }}
            </button>
          </div>
        } @else if (me()?.canRebuy) {
          <div class="notice" data-cy="rebuy-available">
            Rebuy period: {{ (me()?.rebuysUsed ?? 0) }}/{{ t()?.maxRebuys }} used.
            <button type="button" class="btn btn-secondary btn-sm" (click)="store.rebuy(tournamentId)" [disabled]="busy()" data-cy="rebuy-btn">
              Rebuy {{ t()?.startingChips | number }} for {{ t()?.rebuyAmount | number }}
            </button>
            @if ((me()?.pendingChips ?? 0) > 0) { <span class="muted">+{{ me()!.pendingChips | number }} arrives next hand</span> }
          </div>
        }
        @if (error()) {
          <div class="notice danger" role="alert">{{ error() }}
            <button type="button" class="btn-link" (click)="store.clearError()">Dismiss</button></div>
        }
      </div>

      <div class="play-area">
        <main class="table-area">
          @for (tableId of watchedTable(); track tableId) {
            <app-game-table
              [tableId]="tableId"
              [tournamentMode]="true"
              (exitTable)="toLobby()"
              (tableClosed)="onTableClosed()" />
          } @empty {
            <div class="no-table" data-cy="no-table">
              @if (!t()) {
                <div class="spinner"></div>
              } @else if (t()!.status === 'COMPLETED') {
                <h2>Tournament over</h2>
                <p>Won by <strong>{{ winnerName() }}</strong>.</p>
                @if (me()?.finishPosition) {
                  <p>You finished {{ ordinal(me()!.finishPosition) }}
                    @if ((me()?.prizeWon ?? 0) > 0) { and won <strong class="money">{{ me()!.prizeWon | number }}</strong> }.</p>
                }
                <a class="btn btn-primary" [routerLink]="['/tournaments', tournamentId]">Results</a>
              } @else if (eliminated()) {
                <h2 data-cy="eliminated-overlay">You finished {{ ordinal(me()!.finishPosition) }}</h2>
                @if ((me()?.prizeWon ?? 0) > 0) {
                  <p class="prize-won">You won <strong class="money">{{ me()!.prizeWon | number }}</strong>.</p>
                } @else {
                  <p>Out of the money this time.</p>
                }
                <div class="row">
                  @if (featureTableId()) {
                    <button type="button" class="btn btn-secondary" (click)="watch(featureTableId()!)" data-cy="watch-btn">Keep watching</button>
                  }
                  <a class="btn btn-primary" [routerLink]="['/tournaments', tournamentId]">Back to the lobby</a>
                </div>
              } @else if (me()?.awaitingRebuy) {
                <h2>Waiting for your rebuy</h2>
                <p>Rebuy to be dealt back in.</p>
              } @else if (t()!.status === 'REGISTERING') {
                <h2>Not started yet</h2>
                <p>Your table will appear here as soon as the tournament starts.</p>
              } @else if (isInProgress(t()!.status) && me()?.registered) {
                <div class="spinner"></div>
                <p>Finding your seat…</p>
              } @else {
                <h2>You are not playing in this tournament</h2>
                @if (featureTableId()) {
                  <button type="button" class="btn btn-secondary" (click)="watch(featureTableId()!)">Watch a table</button>
                }
              }
            </div>
          }
        </main>

        <aside class="side-panel">
          @if ((t()?.tables?.length ?? 0) > 1) {
            <div class="table-switch">
              <span class="muted">Tables</span>
              @for (table of t()!.tables; track table.id) {
                <button type="button" class="chip" [class.is-active]="table.gameId === watchedTable()[0]"
                  [class.mine]="table.id === me()?.tableId" (click)="watch(table.gameId)">
                  {{ table.tableNumber }}<span class="muted"> · {{ table.playerCount }}</span>
                </button>
              }
            </div>
          }
          <app-tournament-leaderboard [players]="t()?.players ?? []" [myPlayerId]="me()?.playerId ?? null" [compact]="true" />
        </aside>
      </div>
    </div>
  `,
  styles: [`
    :host { display: block; }
    .tournament-play {
      display: grid;
      grid-template-rows: auto auto minmax(0, 1fr);
      height: calc(100vh - var(--header-height));
      min-height: 560px;
    }

    .tournament-bar {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-4);
      padding: var(--space-2) var(--space-4);
      background: var(--bg-secondary);
      border-bottom: 1px solid var(--border-subtle);
      flex-wrap: wrap;
    }
    .bar-left { display: flex; align-items: center; gap: var(--space-3); min-width: 0; }
    .identity { display: flex; flex-direction: column; min-width: 0; }
    .name { color: var(--text-primary); font-weight: var(--weight-semibold); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .sub { color: var(--text-muted); font-size: var(--text-xs); }

    .bar-timer ::ng-deep .blind-timer {
      flex-direction: row;
      padding: var(--space-1) var(--space-3);
      gap: var(--space-3);
    }
    .bar-timer ::ng-deep .timer-display { width: 56px; height: 56px; }
    .bar-timer ::ng-deep .time-remaining { font-size: var(--text-sm); }
    .bar-timer ::ng-deep .timer-label { display: none; }

    .stats { display: flex; gap: var(--space-4); margin: 0; flex-wrap: wrap; }
    .stats div { display: flex; flex-direction: column; align-items: center; }
    dt { font-size: var(--text-2xs); color: var(--text-muted); text-transform: uppercase; letter-spacing: 0.05em; }
    dd { margin: 0; color: var(--text-primary); font-weight: var(--weight-semibold); }
    .rank { color: var(--accent); }
    .money { color: var(--success); }
    .muted { color: var(--text-muted); }

    .notices { display: flex; flex-direction: column; }
    .notice {
      display: flex; align-items: center; gap: var(--space-3); flex-wrap: wrap;
      padding: var(--space-2) var(--space-4);
      background: var(--info-dim); color: var(--text-primary); font-size: var(--text-sm);
    }
    .notice.success { background: var(--success-dim); }
    .notice.warning { background: var(--warning-dim); color: var(--warning); }
    .notice.danger { background: var(--danger-dim); color: var(--danger); }

    .play-area { display: grid; grid-template-columns: minmax(0, 1fr) 280px; min-height: 0; }
    .table-area { position: relative; min-height: 0; overflow: hidden; }
    .no-table {
      height: 100%;
      display: flex; flex-direction: column; align-items: center; justify-content: center; gap: var(--space-3);
      color: var(--text-secondary); text-align: center; padding: var(--space-6);
    }
    .no-table h2 { margin: 0; color: var(--text-primary); }
    .no-table .row { display: flex; gap: var(--space-2); flex-wrap: wrap; justify-content: center; }
    .prize-won { font-size: var(--text-md); }

    .side-panel {
      border-left: 1px solid var(--border-subtle);
      background: var(--bg-secondary);
      padding: var(--space-3);
      overflow-y: auto;
      display: flex; flex-direction: column; gap: var(--space-4);
    }
    .table-switch { display: flex; flex-wrap: wrap; gap: var(--space-1); align-items: center; font-size: var(--text-xs); }
    .chip {
      padding: 2px var(--space-2); border-radius: var(--radius-pill);
      border: 1px solid var(--border-subtle); background: var(--fill-subtle); color: var(--text-primary);
      cursor: pointer; font-size: var(--text-xs);
    }
    .chip.is-active { border-color: var(--accent); }
    .chip.mine { background: var(--success-dim); }

    @media (width <= 900px) {
      .tournament-play { height: auto; }
      .play-area { grid-template-columns: 1fr; }
      .table-area { height: 72vh; }
      .side-panel { border-left: none; border-top: 1px solid var(--border-subtle); }
    }
  `]
})
export class TournamentTableComponent implements OnInit, OnDestroy {
  protected readonly store = inject(TournamentStore);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);

  tournamentId = '';

  readonly t = toSignal(this.store.detail$, { initialValue: null as TournamentDetail | null });
  readonly me = toSignal(this.store.me$, { initialValue: null as MyTournamentStatus | null });
  readonly receivedAt = toSignal(this.store.receivedAt$, { initialValue: 0 });
  readonly busy = toSignal(this.store.busy$, { initialValue: false });
  readonly error = toSignal(this.store.error$, { initialValue: null as string | null });

  private readonly now = toSignal(interval(1000).pipe(map(() => Date.now())), { initialValue: Date.now() });

  /** A table picked to watch; null to follow the viewer's own seat. */
  private readonly chosenTable = signal<string | null>(null);

  readonly isInProgress = isInProgress;
  readonly ordinal = ordinal;

  /**
   * The table on screen, as a one-element list so the table component is rebuilt from
   * scratch whenever it changes -- when the tournament moves the player, or they pick
   * another table to watch.
   */
  readonly watchedTable = computed<string[]>(() => {
    const t = this.t();
    const live = new Set((t?.tables ?? []).map(table => table.gameId));
    const chosen = this.chosenTable();
    if (chosen && live.has(chosen)) return [chosen];
    const mine = this.me()?.gameId;
    return mine ? [mine] : [];
  });

  readonly spectating = computed(() => {
    const watched = this.watchedTable()[0];
    return !!watched && watched !== this.me()?.gameId;
  });

  readonly watchedTableNumber = computed(() => {
    const watched = this.watchedTable()[0];
    return this.t()?.tables.find(table => table.gameId === watched)?.tableNumber ?? null;
  });

  readonly eliminated = computed(() => {
    const status = this.me()?.status;
    return status === 'ELIMINATED' || status === 'FINISHED';
  });

  /** The chip leader's table: the obvious one to watch. */
  readonly featureTableId = computed(() => {
    const t = this.t();
    if (!t || t.tables.length === 0) return null;
    const leader = t.players.find(p => p.tableId);
    return t.tables.find(table => table.id === leader?.tableId)?.gameId ?? t.tables[0].gameId;
  });

  readonly myRank = computed(() => {
    const me = this.me();
    if (!me?.registered || !this.t()) return null;
    const row = this.t()!.players.find(p => p.playerId === me.playerId);
    if (!row) return null;
    return row.finishPosition ? null : row.rank;
  });

  readonly toTheMoney = computed(() => {
    const t = this.t();
    if (!t || !isInProgress(t.status)) return 0;
    return Math.max(0, t.playersRemaining - t.paidPositions);
  });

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

  readonly breakLeft = computed(() => {
    const seconds = Math.ceil(this.clockSeconds());
    return `${Math.floor(seconds / 60)}:${(seconds % 60).toString().padStart(2, '0')}`;
  });

  readonly rebuyLeft = computed(() => {
    const me = this.me();
    return me ? Math.ceil(secondsLeftSince(me.rebuySecondsLeft, this.receivedAt(), this.now())) : 0;
  });

  readonly winnerName = computed(() =>
    this.t()?.players.find(p => p.finishPosition === 1)?.playerName ?? '');

  ngOnInit(): void {
    this.tournamentId = this.route.snapshot.paramMap.get('id') ?? '';
    this.chosenTable.set(this.route.snapshot.queryParamMap.get('table'));
    if (this.tournamentId) {
      this.store.loadTournament(this.tournamentId);
      this.store.follow(this.tournamentId);
    }
  }

  ngOnDestroy(): void {
    this.store.stopFollowing();
  }

  watch(gameId: string): void {
    // Watching your own table is just playing it.
    this.chosenTable.set(gameId === this.me()?.gameId ? null : gameId);
  }

  toLobby(): void {
    this.router.navigate(['/tournaments', this.tournamentId]);
  }

  /** The table went away under us: we were moved, or it was broken up. Find out where to go. */
  onTableClosed(): void {
    this.chosenTable.set(null);
    this.store.loadTournament(this.tournamentId);
  }
}
