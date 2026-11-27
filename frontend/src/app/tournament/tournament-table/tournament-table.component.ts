import { Component, inject, OnInit, OnDestroy, ChangeDetectionStrategy, computed, effect, signal, untracked, viewChild } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { interval, map } from 'rxjs';

import { UiStateService } from '../../services/ui-state.service';
import { describeNotice } from '../../services/tournament-notices.service';
import { IconComponent } from '../../shared/icon/icon.component';
import { LoadingScreenComponent } from '../../shared/loading-screen/loading-screen.component';
import { TournamentStore } from '../../store/tournament.store';
import { BlindTimerComponent } from '../blind-timer/blind-timer.component';
import { TournamentLeaderboardComponent } from '../tournament-leaderboard/tournament-leaderboard.component';
import { TournamentGameTableComponent } from '../tournament-game-table/tournament-game-table.component';
import {
  MyTournamentStatus,
  TournamentDetail,
  TournamentMessage,
  isInProgress,
  ordinal,
  secondsLeftSince,
} from '../../model/tournament';

/** How long a move or elimination stays on the page's notice line. */
const NOTICE_MS = 8_000;

/**
 * Playing (or watching) a tournament: its own page, separate from the cash game's.
 *
 * The cards are played at the tournament's table component -- the cash table's felt,
 * seats and betting controls, without what only a cash table has -- under the tournament's
 * own bar: the clock, the field, your stack and place in it, the distance to the money and
 * whatever the tournament needs from you (a rebuy, the add-on, a re-entry). When the
 * tournament moves you to another table, the page follows you there by itself.
 *
 * Phones and tablets have no room to spare beside the table, and the page does not scroll:
 * there the bar is one thin row, and everything else -- the standings, the payouts, the
 * other tables, the rest of the figures -- is in a panel the bar's last button slides over
 * the table.
 *
 * `?table=<gameId>` watches a particular table instead of your own.
 */
@Component({
  selector: 'app-tournament-table',
  standalone: true,
  imports: [DecimalPipe, RouterLink, BlindTimerComponent, TournamentLeaderboardComponent, TournamentGameTableComponent,
    IconComponent, LoadingScreenComponent],
  providers: [TournamentStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(document:keydown.escape)': 'closePanel()' },
  template: `
    @if (loading()) {
      <app-loading-screen animate.leave="is-leaving" label="Opening the tournament table…" [reached]="0.55" />
    }
    <div class="tournament-play" data-cy="tournament-table">
      <header class="tournament-bar">
        <div class="bar-left">
          <a class="btn btn-ghost btn-sm exit" [routerLink]="['/tournaments', tournamentId]"
            aria-label="Back to the tournament lobby" title="Tournament lobby" data-cy="exit-btn">
            <app-icon class="narrow-only" name="back" [size]="18" [strokeWidth]="2.75" />
            <span class="wide-only">← Lobby</span>
          </a>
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
            @if (myStack() !== null) {
              <div class="wide-only"><dt>Your stack</dt><dd class="numeric" data-cy="my-stack">{{ myStack() | number }}
                <span class="bb">{{ myStackInBlinds() }} BB</span></dd></div>
            }
            @if (myRank()) {
              <div><dt><span class="wide-only">Your </span>rank</dt><dd class="numeric rank" data-cy="my-rank">{{ myRank() }}</dd></div>
            }
            <div class="wide-only"><dt>Avg stack</dt><dd class="numeric">{{ t.averageStack | number }}</dd></div>
            <div class="wide-only"><dt>Prize pool</dt><dd class="numeric money" data-cy="prize-pool">{{ t.prizePool | number }}</dd></div>
            @if (toTheMoney() > 0) {
              <div class="wide-only"><dt>To the money</dt><dd class="numeric" data-cy="to-the-money">{{ toTheMoney() }}</dd></div>
            } @else if (inTheMoney()) {
              <div class="wide-only"><dt>Payouts</dt><dd class="money" data-cy="in-the-money">In the money</dd></div>
            }
          </dl>
        }

        <button type="button" class="round standings-btn narrow-only" (click)="togglePanel()" [class.is-on]="panelOpen()"
          [attr.aria-expanded]="panelOpen()" aria-controls="tournament-panel"
          aria-label="Standings and details" title="Standings" data-cy="standings-btn">
          <app-icon name="trophy" [size]="17" [strokeWidth]="2" />
        </button>
      </header>

      <!-- What the tournament needs from you, or wants you to know. -->
      <div class="notices" aria-live="polite">
        @if (notice(); as note) {
          <div class="notice" [class.success]="note.tone === 'success'" [class.warning]="note.tone === 'warning'"
            data-cy="tournament-notice">{{ note.text }}</div>
        }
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
          <div class="notice warning" data-cy="hand-for-hand">Hand-for-hand on the bubble: every table plays one hand at a time, together.</div>
        }
        @if (t()?.finalTablePending) {
          <div class="notice" data-cy="final-table-pending">Final table: it forms as soon as every table finishes its hand.</div>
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
          </div>
        }
        @if ((me()?.pendingChips ?? 0) > 0) {
          <div class="notice" data-cy="pending-chips">+{{ me()!.pendingChips | number }} chips join your stack after this hand.</div>
        }
        @if (error()) {
          <div class="notice danger" role="alert">{{ error() }}
            <button type="button" class="btn-link" (click)="store.clearError()">Dismiss</button></div>
        }
      </div>

      <div class="play-area">
        <main class="table-area">
          @for (tableId of watchedTable(); track tableId) {
            <app-tournament-game-table
              [tableId]="tableId"
              [tableNumber]="watchedTableNumber()"
              (exitTable)="toLobby()"
              (tableClosed)="onTableClosed()" />
          } @empty {
            <div class="no-table" data-cy="no-table">
              @if (!t()) {
                <!-- Under the loading screen, unless it could not be loaded: the notice says so. -->
              } @else if (t()!.status === 'COMPLETED') {
                <h2>Tournament over</h2>
                <p>Won by <strong>{{ winnerName() }}</strong>.</p>
                @if (me()?.finishPosition) {
                  <p>You finished {{ ordinal(me()!.finishPosition) }}
                    @if ((me()?.prizeWon ?? 0) > 0) { and won <strong class="money">{{ me()!.prizeWon | number }}</strong> }.</p>
                }
                <a class="btn btn-primary" [routerLink]="['/tournaments', tournamentId]">Results</a>
              } @else if (eliminated()) {
                @if (me()?.status === 'DISQUALIFIED') {
                  <h2 data-cy="eliminated-overlay">Your entry was disqualified</h2>
                } @else if (me()?.finishPosition) {
                  <h2 data-cy="eliminated-overlay">You finished {{ ordinal(me()!.finishPosition) }}</h2>
                  @if ((me()?.prizeWon ?? 0) > 0) {
                    <p class="prize-won">You won <strong class="money">{{ me()!.prizeWon | number }}</strong>.</p>
                  } @else {
                    <p>Out of the money this time.</p>
                  }
                } @else {
                  <h2 data-cy="eliminated-overlay">You're out</h2>
                  <p data-cy="place-pending">Your place is settled when late registration closes and the field is final.</p>
                }
                <div class="row">
                  @if (me()?.canReenter) {
                    <button type="button" class="btn btn-primary" (click)="store.reenter(tournamentId)" [disabled]="busy()"
                      data-cy="reenter-btn">Re-enter for {{ t()!.buyIn | number }}</button>
                  }
                  @if (featureTableId()) {
                    <button type="button" class="btn btn-secondary" (click)="watch(featureTableId()!)" data-cy="watch-btn">Keep watching</button>
                  }
                  <a class="btn btn-secondary" [routerLink]="['/tournaments', tournamentId]">Back to the lobby</a>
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

        @if (panelOpen()) {
          <button type="button" class="panel-backdrop narrow-only" (click)="closePanel()" tabindex="-1"
            aria-label="Close standings" data-cy="standings-backdrop"></button>
        }

        <aside class="side-panel" id="tournament-panel" [class.is-open]="panelOpen()" aria-label="Standings and details"
          data-cy="standings-panel">
          <div class="panel-head narrow-only">
            <div class="identity">
              <span class="name">{{ t()?.name ?? 'Tournament' }}</span>
              <span class="sub">
                @if (watchedTableNumber()) { Table {{ watchedTableNumber() }} }
                @if (spectating()) { · watching }
              </span>
            </div>
            <button type="button" class="round" (click)="closePanel()" aria-label="Close standings"
              data-cy="close-standings-btn">
              <app-icon name="close" [size]="14" [strokeWidth]="2.5" />
            </button>
          </div>

          @if (t(); as t) {
            <dl class="facts">
              @if (t.currentBlinds; as now) {
                <div><dt>Level {{ now.level }}</dt><dd class="numeric" data-cy="panel-blinds">{{ now.smallBlind | number }}/{{ now.bigBlind | number }}
                  @if (now.ante > 0) { · BB ante {{ now.ante | number }} }</dd></div>
              }
              @if (t.nextBlinds; as next) {
                <div><dt>Next level</dt><dd class="numeric">{{ next.smallBlind | number }}/{{ next.bigBlind | number }}
                  @if (next.ante > 0) { · BB ante {{ next.ante | number }} }</dd></div>
              }
              @if (myStack() !== null) {
                <div class="narrow-only"><dt>Your stack</dt><dd class="numeric">{{ myStack() | number }} · {{ myStackInBlinds() }} BB</dd></div>
              }
              <div class="narrow-only"><dt>Avg stack</dt><dd class="numeric">{{ t.averageStack | number }}</dd></div>
              @if (toTheMoney() > 0) {
                <div class="narrow-only"><dt>To the money</dt><dd class="numeric">{{ toTheMoney() }}</dd></div>
              }
              @if (me()?.registered && me()?.status !== 'ELIMINATED') {
                <div><dt>Time bank</dt><dd class="numeric" data-cy="panel-time-bank">{{ me()!.timeBankSeconds }}s</dd></div>
              }
              @if (t.lateRegistrationOpen) {
                <div><dt>Late registration</dt><dd data-cy="panel-late-reg">open to level {{ t.lateRegistrationLevels }}</dd></div>
              }
            </dl>

            <section class="payouts" data-cy="panel-payouts">
              <header>
                <h3>Payouts</h3>
                <span class="money numeric">{{ t.prizePool | number }}</span>
              </header>
              @if (!t.payoutsFinal) {
                <p class="muted provisional" data-cy="payouts-provisional">Provisional until the field is final.</p>
              }
              <ol>
                @for (payout of t.payouts; track payout.position) {
                  <li [class.mine]="me()?.finishPosition === payout.position">
                    <span>{{ ordinal(payout.position) }}</span>
                    <span class="numeric">{{ payout.amount | number }}</span>
                  </li>
                }
              </ol>
            </section>
          }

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

          <!-- The table's own bar, with its sound button, is not shown beside this one. -->
          <button type="button" class="sound narrow-only" (click)="toggleSound()" [attr.aria-pressed]="soundEnabled()"
            data-cy="tournament-sound-btn">
            <app-icon [name]="soundEnabled() ? 'volume' : 'volume-off'" [size]="16" />
            {{ soundEnabled() ? 'Sound on' : 'Sound off' }}
          </button>
        </aside>
      </div>
    </div>
  `,
  styles: [`
    :host { position: relative; display: block; height: 100%; }
    .tournament-play {
      display: grid;
      grid-template-rows: auto auto minmax(0, 1fr);
      height: 100%;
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
    .bb { color: var(--text-muted); font-size: var(--text-2xs); font-weight: var(--weight-medium); }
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

    .play-area {
      display: grid;
      grid-template-columns: minmax(0, 1fr) 280px;
      grid-template-rows: minmax(0, 1fr);
      min-height: 0;
    }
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
    .facts { margin: 0; font-size: var(--text-sm); }
    .facts div {
      display: flex;
      align-items: baseline;
      justify-content: space-between;
      gap: var(--space-2);
      padding: 5px 0;
      border-bottom: 1px solid var(--border-subtle);
    }
    .facts div:last-child { border-bottom: 0; }
    .facts dt { text-transform: none; letter-spacing: 0; font-size: var(--text-xs); }

    .payouts header { display: flex; align-items: baseline; justify-content: space-between; }
    .payouts h3 { margin: 0; font-size: var(--text-md); color: var(--text-primary); }
    .payouts ol { list-style: none; margin: var(--space-2) 0 0; padding: 0; display: flex; flex-direction: column; gap: 2px; }
    .payouts li {
      display: flex; justify-content: space-between;
      padding: 4px var(--space-2); border-radius: var(--radius-sm);
      background: var(--fill-subtle); font-size: var(--text-sm); color: var(--text-primary);
    }
    .payouts li.mine { outline: 1px solid var(--success); }
    .provisional { margin: var(--space-1) 0 0; font-size: var(--text-xs); }

    .table-switch { display: flex; flex-wrap: wrap; gap: var(--space-1); align-items: center; font-size: var(--text-xs); }
    .chip {
      padding: 2px var(--space-2); border-radius: var(--radius-pill);
      border: 1px solid var(--border-subtle); background: var(--fill-subtle); color: var(--text-primary);
      cursor: pointer; font-size: var(--text-xs);
    }
    .chip.is-active { border-color: var(--accent); }
    .chip.mine { background: var(--success-dim); }

    .round {
      position: relative;
      display: grid;
      place-items: center;
      flex: none;
      width: 32px;
      height: 32px;
      min-height: 0;
      padding: 0;
      background: var(--round-bg);
      border: 0;
      border-radius: 50%;
      box-shadow: 0 1px 4px rgb(0 0 0 / 35%);
      color: var(--round-ink);
      cursor: pointer;
    }
    .round:hover { background: var(--round-bg-hover); }
    .round.is-on { background: var(--accent); }
    /* Easier to hit than it looks. */
    .round::after { content: ''; position: absolute; inset: -6px -4px; }

    @media (width > 900px) and (height > 500px) {
      .narrow-only { display: none; }
    }

    @media (width <= 900px), (height <= 500px) {
      .wide-only,
      .stats .wide-only { display: none; }

      /* The room, up behind the bar as well as round the table. */
      .tournament-play {
        background:
          radial-gradient(80% 65% at 50% 45%, var(--room-light) 0%, transparent 70%),
          linear-gradient(var(--room-lift), var(--room-lift)),
          url('../../../assets/table/backdrop.png') 0 0 / 64px 64px,
          #1b1e22;
      }

      /* One thin row: the way out, the clock, how many are left and where you are, and the
         button for the rest. */
      .tournament-bar {
        flex-wrap: nowrap;
        justify-content: flex-start;
        gap: var(--space-2);
        height: 42px;
        box-sizing: border-box;
        padding: 0 var(--space-2);
        background: linear-gradient(180deg, rgb(0 0 0 / 18%), transparent);
        border-bottom: 0;
      }
      .bar-left { flex: none; }
      .bar-left .identity { display: none; }
      .exit {
        position: relative;
        width: 32px;
        height: 32px;
        min-height: 0;
        padding: 0;
        background: var(--round-bg);
        border: 0;
        border-radius: 50%;
        box-shadow: 0 1px 4px rgb(0 0 0 / 35%);
        color: var(--round-ink);
      }
      .exit:hover { background: var(--round-bg-hover); color: var(--round-ink); }
      .exit::after { content: ''; position: absolute; inset: -6px -4px; }

      /* What does not fit -- the next level, when the blinds are long -- wraps on to a second
         line, out of sight; it is in the panel as well. */
      .bar-timer { flex: 0 1 auto; min-width: 0; }
      .bar-timer ::ng-deep .blind-timer {
        flex-wrap: wrap;
        align-content: flex-start;
        justify-content: flex-start;
        gap: 0 var(--space-2);
        height: 36px;
        min-width: 0;
        padding: 0;
        overflow: hidden;
        background: none;
        border: 0;
        border-radius: 0;
      }
      .bar-timer ::ng-deep .level,
      .bar-timer ::ng-deep .next-blinds {
        display: flex;
        flex-direction: column;
        align-items: flex-start;
        justify-content: center;
        gap: 1px;
        height: 36px;
        line-height: 1.15;
        white-space: nowrap;
      }
      /* Blinds too long for even that are cut short, never dropped. */
      .bar-timer ::ng-deep .level { max-width: calc(100% - 36px - var(--space-2)); }
      .bar-timer ::ng-deep .current-blinds { max-width: 100%; }
      .bar-timer ::ng-deep .blinds-value { min-width: 0; overflow: hidden; text-overflow: ellipsis; }
      .bar-timer ::ng-deep .level-badge {
        padding: 0;
        background: none;
        font-size: 10px;
      }
      .bar-timer ::ng-deep .current-blinds { flex-direction: row; align-items: baseline; gap: 4px; }
      .bar-timer ::ng-deep .blinds-value { font-size: var(--text-sm); }
      .bar-timer ::ng-deep .ante-value { font-size: 10px; }
      .bar-timer ::ng-deep .timer-display { order: -1; flex: none; width: 36px; height: 36px; }
      .bar-timer ::ng-deep .time-remaining { font-size: 10px; }
      .bar-timer ::ng-deep .next-label { font-size: 10px; text-transform: uppercase; letter-spacing: 0.05em; }
      .bar-timer ::ng-deep .next-value { font-size: var(--text-sm); }
      .bar-timer ::ng-deep .next-ante { display: none; }

      .stats { flex: none; flex-wrap: nowrap; gap: var(--space-3); margin-left: auto; line-height: 1.15; }
      .stats dt { font-size: 10px; }
      .stats dd { font-size: var(--text-sm); }
      .stats + .standings-btn { margin-left: 0; }
      .standings-btn { margin-left: auto; }

      .notice { gap: var(--space-2); padding: 6px var(--space-2); font-size: var(--text-xs); }

      .play-area { position: relative; grid-template-columns: minmax(0, 1fr); overflow: hidden; }

      /* Over the table, never beside it. */
      .panel-backdrop {
        position: absolute;
        inset: 0;
        z-index: calc(var(--z-modal) - 1);
        min-height: 0;
        padding: 0;
        background: rgb(4 6 12 / 40%);
        border: 0;
        border-radius: 0;
        cursor: default;
      }
      .side-panel {
        position: absolute;
        inset: 0 0 0 auto;
        z-index: calc(var(--z-modal) - 1);
        box-sizing: border-box;
        width: min(320px, 86%);
        background: var(--bg-elevated);
        box-shadow: -8px 0 24px rgb(0 0 0 / 35%);
        overscroll-behavior: contain;
        transform: translateX(100%);
        visibility: hidden;
        transition:
          transform var(--duration-base) var(--ease-out),
          visibility 0s var(--duration-base);
      }
      .side-panel.is-open { transform: none; visibility: visible; transition-delay: 0s; }
      /* The panel is what scrolls, not a list inside it. */
      .side-panel ::ng-deep .compact .player-list { max-height: none; }

      .panel-head { display: flex; align-items: center; justify-content: space-between; gap: var(--space-2); }
      .sound {
        display: flex;
        align-items: center;
        gap: var(--space-2);
        flex: none;
        min-height: 40px;
        padding: 0 var(--space-3);
        background: var(--fill-subtle);
        border: 0;
        border-radius: var(--radius-sm);
        color: var(--text-secondary);
        font-size: var(--text-sm);
        cursor: pointer;
      }
    }

    /* Short windows: the bar is one line, no taller than its clock. */
    @media (width > 900px) and (500px < height <= 820px) {
      .tournament-bar { flex-wrap: nowrap; padding-block: 3px; }
      .bar-timer ::ng-deep .blind-timer { padding-block: 0; }
      .bar-timer ::ng-deep .timer-display { width: 46px; height: 46px; }
      .identity { flex-direction: row; align-items: baseline; gap: var(--space-2); }
      .identity .sub { white-space: nowrap; }
    }

    @media (prefers-reduced-motion: reduce) {
      .side-panel { transition: none; }
    }
  `]
})
export class TournamentTableComponent implements OnInit, OnDestroy {
  protected readonly store = inject(TournamentStore);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly uiState = inject(UiStateService);

  tournamentId = '';

  readonly soundEnabled = this.uiState.soundEnabled;

  /** The standings panel, where it slides over the table; on a wide screen it is always there. */
  readonly panelOpen = signal(false);

  readonly t = toSignal(this.store.detail$, { initialValue: null as TournamentDetail | null });
  readonly me = toSignal(this.store.me$, { initialValue: null as MyTournamentStatus | null });
  readonly receivedAt = toSignal(this.store.receivedAt$, { initialValue: 0 });
  readonly busy = toSignal(this.store.busy$, { initialValue: false });
  readonly error = toSignal(this.store.error$, { initialValue: null as string | null });
  private readonly lastNotice = toSignal(this.store.lastNotice$, { initialValue: null as TournamentMessage | null });

  private readonly now = toSignal(interval(1000).pipe(map(() => Date.now())), { initialValue: Date.now() });

  /** A table picked to watch; null to follow the viewer's own seat. */
  private readonly chosenTable = signal<string | null>(null);

  readonly isInProgress = isInProgress;
  readonly ordinal = ordinal;

  /**
   * The latest move or elimination for this player, on the page's notice line for a few
   * seconds (the app shows it as a toast too, wherever the player is).
   */
  readonly notice = signal<{ text: string; tone: string } | null>(null);
  private noticeTimer: ReturnType<typeof setTimeout> | null = null;
  private readonly showNotice = effect(() => {
    const notice = this.lastNotice();
    untracked(() => {
      const said = notice && ['MOVED', 'BUSTED', 'REBUY_OFFERED', 'YOUR_RESULT', 'DISQUALIFIED'].includes(notice.type)
        ? describeNotice(notice) : null;
      if (!said) return;
      this.notice.set(said);
      if (this.noticeTimer) clearTimeout(this.noticeTimer);
      this.noticeTimer = setTimeout(() => this.notice.set(null), NOTICE_MS);
    });
  });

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

  private readonly tableView = viewChild(TournamentGameTableComponent);

  /** The tournament, or the table of it to be on screen, is still on its way. */
  readonly loading = computed(() =>
    this.t() ? this.watchedTable().length > 0 && (this.tableView()?.opening() ?? true) : !this.error());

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
    return status === 'ELIMINATED' || status === 'FINISHED' || status === 'DISQUALIFIED';
  });

  /** The viewer's chips while they are in, or null. */
  readonly myStack = computed(() => {
    const me = this.me();
    return me?.registered && (me.status === 'PLAYING' || me.status === 'REGISTERED') && isInProgress(this.t()?.status)
      ? me.chips : null;
  });

  /** The viewer's stack in big blinds, to one decimal. */
  readonly myStackInBlinds = computed(() => {
    const bb = this.t()?.currentBlinds?.bigBlind ?? 0;
    const stack = this.myStack() ?? 0;
    return bb > 0 ? Math.round((stack / bb) * 10) / 10 : 0;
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
    const row = this.t()!.players.find(p => p.playerId === me.playerId && !p.finishPosition
      && p.status !== 'ELIMINATED' && p.status !== 'DISQUALIFIED');
    return row ? row.rank : null;
  });

  /** Entries still to go out before the rest are all paid. */
  readonly toTheMoney = computed(() => {
    const t = this.t();
    if (!t || !isInProgress(t.status)) return 0;
    return Math.max(0, t.playersRemaining - t.paidPositions);
  });

  readonly inTheMoney = computed(() => {
    const t = this.t();
    return !!t && isInProgress(t.status) && t.paidPositions > 0 && t.playersRemaining <= t.paidPositions;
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
    if (this.noticeTimer) clearTimeout(this.noticeTimer);
  }

  watch(gameId: string): void {
    // Watching your own table is just playing it.
    this.chosenTable.set(gameId === this.me()?.gameId ? null : gameId);
    this.closePanel();
  }

  togglePanel(): void {
    this.panelOpen.update(open => !open);
  }

  closePanel(): void {
    this.panelOpen.set(false);
  }

  toggleSound(): void {
    this.uiState.toggleSound();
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
