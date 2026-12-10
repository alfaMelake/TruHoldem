import { DecimalPipe, NgClass, NgFor, NgIf, NgTemplateOutlet } from '@angular/common';
import {
  Component,
  OnInit,
  OnDestroy,
  effect,
  inject,
  signal,
  computed,
  untracked,
  ChangeDetectionStrategy,
  ElementRef,
  input,
  output,
  viewChild,
} from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { Subject, takeUntil, filter, tap, interval, startWith, switchMap, catchError, of, merge, fromEvent, map, distinctUntilChanged } from 'rxjs';

import { Card } from '../model/card';
import { Game } from '../model/game';
import { labelBestHand } from '../model/hand-strength';
import { Player } from '../model/player';
import { ErrorHandlerService } from '../services/error-handler.service';
import { GameSettingsService } from '../services/game-settings.service';
import { ScreenService } from '../services/screen.service';
import { TableService } from '../services/table.service';
import { UiStateService } from '../services/ui-state.service';
import { SoundService } from '../services/sound.service';
import { PlayerStatsSummary, StatisticsService } from '../services/statistics.service';
import { WalletService, newRequestKey } from '../services/wallet.service';
import { BuyInSheetComponent } from './buy-in-sheet/buy-in-sheet.component';
import { OpenTablesService, TableTabState } from '../services/open-tables.service';
import { GameUpdateMessage, WebSocketService } from '../services/websocket.service';
import { PlayingCardComponent } from '../shared/playing-card/playing-card.component';
import { ChipsPipe } from '../shared/chips.pipe';
import { ConnectionStatus, GameStore, GameViewModel } from '../store/game.store';
import { IconComponent } from '../shared/icon/icon.component';
import { BRAND } from '../shared/brand';
import { BetSliderComponent } from './bet-slider/bet-slider.component';
import { TableChatComponent } from './table-chat/table-chat.component';
import { TableChatService } from './table-chat/table-chat.service';
import { TableCanvasComponent } from './table-canvas/table-canvas.component';
import { TableFxComponent } from './table-reactions/table-fx.component';
import { TableReactionsService } from './table-reactions/table-reactions.service';
import { EMOTES, EmoteId, THROWABLES, ThrowableId, stillSrc } from './table-reactions/reactions';
import { SceneSeat, SceneState, TableCue } from './table-canvas/table-canvas.model';
import {
  BuyInDialogComponent,
  BuyInTable,
  MAX_BUY_IN_BIG_BLINDS,
  MIN_BUY_IN_BIG_BLINDS,
} from './buy-in-dialog/buy-in-dialog.component';

/**
 * How often an open table tells the server it is still being watched.
 *
 * <p>A backstop, not the main signal. The server treats this page's WebSocket
 * subscription as the real evidence that somebody is here, precisely because a browser
 * will throttle a timer like this one down to a wake a minute -- or less -- in a window
 * that is not in front, and having the table open in a second window is an entirely
 * ordinary thing to be doing.
 */
const HEARTBEAT_MS = 10_000;

/**
 * How often a table with no hand in play is read again. The feed says when a player sits
 * down or a hand is dealt, but one missed message would otherwise leave this page
 * waiting for a hand that is already being played.
 */
const WAITING_RESYNC_MS = 4_000;

/**
 * The pause between hands, mirroring the server's deal delay so the table can count it
 * down. The server owns the real timer; this only narrates it, and says "dealing" rather
 * than sit on a negative number if the two ever disagree.
 */
const NEXT_HAND_SECONDS = 5;

/** The colours a seat without a picture is drawn in. */
const AVATAR_TINTS = ['#a3591d', '#5b2b78', '#8c2c57', '#1f6b57', '#2a5a8f', '#87382a', '#4c6728', '#43508c'];

/**
 * How often the turn bar is redrawn between server updates.
 *
 * <p>Fine enough to look continuous against a matching CSS transition, and coarse
 * enough not to matter. Each tick recomputes the remaining time from the moment the
 * server's figure arrived rather than subtracting from the last value, so a bar drawn
 * by a throttled background tab catches up the instant the tab is in front again
 * instead of finishing however many seconds late the browser let it run.
 */
const TURN_TICK_MS = 200;

/**
 * Seconds within which a turn figure counts as a turn just begun. Only such a figure may
 * move the clock back up for the seat already on it; see {@link GameTableComponent.drawTurnClock}.
 */
const FRESH_TURN_SECONDS = 1.5;

/**
 * The last seconds of a turn, its second stage: the nameplate fills again, red, and
 * empties a second time. Of the forty a seat has, the first ten are the first stage.
 * The ring round the table's tab runs in the same two stages.
 */
export const TURN_FINAL_SECONDS = 30;

/** How long a seat in away mode is held before it is given up; the server's figure too. */
const AWAY_SECONDS = 5 * 60;

/** Hands a player needs on record before their VPIP stars mean anything. */
const VPIP_MIN_HANDS = 10;

/** How often every seat's VPIP is fetched again while the table is open. */
const VPIP_REFRESH_MS = 3 * 60_000;

/** How long the chips take to slide from the middle of the table to a winner. */
const CHIP_FLIGHT_MS = 900;

/** Chips thrown at each winner; a handful reads as a pot, one reads as a bug. */
const CHIPS_PER_WINNER = 6;

/**
 * An action queued while it is somebody else's turn, taken the moment the turn arrives.
 *
 * <ul>
 *   <li>CHECK_FOLD: check if nobody bets, fold if they do.</li>
 *   <li>CHECK: check if nobody bets; dropped if somebody does.</li>
 *   <li>CALL: call exactly the amount showing; dropped if it changes.</li>
 *   <li>CALL_ANY: call whatever it costs, all in if need be.</li>
 * </ul>
 */
export type PreAction = 'CHECK_FOLD' | 'CHECK' | 'CALL' | 'CALL_ANY';

/** A table's particulars, for the information panel in the multi-table header. */
export interface TableInfo {
  name: string;
  /** "Texas Hold'em" */
  game: string;
  /** The betting structure: "No Limit". */
  potType: string;
  /** "Cash game" or "Tournament". */
  format: string;
  smallBlind: number;
  bigBlind: number;
  /** 0 when there is none. */
  ante: number;
  /** Cash tables only; null at a tournament table, whose buy-in is the tournament's. */
  minBuyIn: number | null;
  maxBuyIn: number | null;
  /** Players in seats, not counting any on their way out. */
  seated: number;
  maxSeats: number;
  /** How long a seat has to act, in seconds. */
  turnSeconds: number | null;
  /** How long a sitting-out seat is held, in minutes; null at a tournament table. */
  awayMinutes: number | null;
  /** What the table is doing: a hand in play, or waiting. */
  status: string;
}

/** One hole-card position: the card when the viewer can see it, null for a back. */
interface CardSlot {
  card: Card | null;
}

/** One seat at the table: its number, where on the oval it is drawn, and who sits there. */
interface SeatSlot {
  /** The seat's own number, counted from 0, as the server knows it. */
  seat: number;
  /** Its place on the oval, 0 at the bottom, going round clockwise. */
  display: number;
  player: Player | null;
}

/** A chip in flight from the pot to a winner, positioned in px within the felt. */
interface FlyingChip {
  id: number;
  x: number;
  y: number;
  dx: number;
  dy: number;
  delay: number;
}


@Component({
  selector: 'app-game-table',
  standalone: true,
  templateUrl: './game-table.component.html',
  styleUrls: ['./game-table.component.scss'],
  imports: [
    NgFor, NgIf, NgClass, NgTemplateOutlet, DecimalPipe, PlayingCardComponent, IconComponent, TableChatComponent,
    BuyInDialogComponent, BuyInSheetComponent, TableCanvasComponent, TableFxComponent, ChipsPipe,
    BetSliderComponent,
  ],
  providers: [GameStore, TableChatService, TableReactionsService],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(document:keydown.escape)': 'closePopups()',
    '(document:click)': 'onDocumentClick($event)',
  },
})
export class GameTableComponent implements OnInit, OnDestroy {




  protected readonly store = inject(GameStore);
  private readonly uiState = inject(UiStateService);
  private readonly gameSettings = inject(GameSettingsService);
  private readonly soundService = inject(SoundService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly websocket = inject(WebSocketService);
  private readonly tableService = inject(TableService);
  private readonly errorHandler = inject(ErrorHandlerService);
  private readonly statistics = inject(StatisticsService);
  private readonly wallet = inject(WalletService);
  private readonly openTables = inject(OpenTablesService);

  /** A phone's table, whose bet is sized over the table rather than in a row of the dock. */
  protected readonly phone = inject(ScreenService).phone;

  /** This table's chat room, which lives and dies with the page. */
  protected readonly chat = inject(TableChatService);

  /** Emotes, throwables and the chat bubbles over the seats. */
  protected readonly reactions = inject(TableReactionsService);

  /** The chat tells our own messages apart by our seat. */
  private readonly chatViewer = effect(() => {
    // Undefined until the table has loaded and said whether the viewer holds a seat.
    const id = this.game() ? this.humanPlayer()?.id ?? null : undefined;
    untracked(() => {
      this.chat.setViewer(id);
      this.reactions.viewerPlayerId.set(id ?? null);
    });
  });

  /** The felt; seat and pot positions for the chip animation are measured inside it. */
  private readonly felt = viewChild<ElementRef<HTMLElement>>('felt');

  private readonly destroy$ = new Subject<void>();

  /**
   * The table to show. When absent the table comes from the `tableId` query parameter,
   * which is how the cash game room opens a table.
   */
  readonly tableId = input<string | null>(null);

  /**
   * Held by the multi-table page, which draws the header and the tabs. Leaving, or the
   * table being removed, is reported to it rather than navigating away -- that would
   * take every other open table down with this one.
   */
  readonly hosted = input(false);

  /** The table on screen. The others keep playing, out of sight. */
  readonly active = input(true);

  /** Hosted: this table is done with -- left, or removed -- and its tab can close. */
  readonly closeTab = output<string | null>();






  readonly vm = toSignal(this.store.vm$, {
    initialValue: this.getDefaultViewModel()
  });






  readonly game = computed(() => this.vm().game);
  readonly isLoading = computed(() => this.vm().isLoading);

  /** There is no table to show yet. The page it is on shows its loading screen instead. */
  readonly opening = computed(() => this.vm().isLoading && !this.vm().game);
  readonly error = computed(() => this.vm().error);
  readonly currentPlayer = computed(() => this.vm().currentPlayer);
  readonly humanPlayer = computed(() => this.vm().humanPlayer);
  readonly isHumanTurn = computed(() => this.vm().isHumanTurn);
  readonly canCheck = computed(() => this.vm().canCheck);
  readonly canCall = computed(() => this.vm().canCall);
  readonly callAmount = computed(() => this.vm().callAmount);
  /**
   * The viewer is on the clock with a betting decision to make. Not while the decision is
   * whether to straddle: that has two buttons of its own, and nothing queued fires on it.
   */
  readonly canPlayerAct = computed(() => this.vm().canPlayerAct && !this.straddleOpen());
  readonly potSize = computed(() => this.vm().potSize);

  /**
   * What is in the pot from the betting rounds before this one: the whole pot less the
   * chips still in front of the seats. Drawn as a pile under the board.
   */
  readonly potInMiddle = computed(() => {
    const inFront = (this.game()?.players ?? []).reduce((sum, p) => sum + Math.max(0, p.betAmount ?? 0), 0);
    return Math.max(0, this.potSize() - inFront);
  });
  readonly communityCards = computed(() => this.vm().communityCards);
  readonly phase = computed(() => this.vm().phase);
  readonly phaseDisplayName = computed(() => this.vm().phaseDisplayName);
  readonly isGameFinished = computed(() => this.vm().isGameFinished);
  readonly winnerName = computed(() => this.vm().winnerName);
  readonly lastAction = computed(() => this.vm().lastAction);
  readonly minRaiseAmount = computed(() => this.vm().minRaiseAmount);
  readonly maxRaiseAmount = computed(() => this.vm().maxRaiseAmount);
  readonly activePlayers = computed(() => this.vm().activePlayers);
  readonly dealerPosition = computed(() => this.vm().dealerPosition);
  readonly winningAmount = computed(() => this.vm().winningAmount);
  readonly winnerIds = computed(() => this.vm().winnerIds);

  /** What the viewer is holding right now, e.g. "Two Pair, Kings and Fives". */
  readonly handStrength = computed(() => this.vm().handStrength);

  /** How many players the table could deal a hand to. */
  readonly readyPlayerCount = computed(() => this.vm().readyPlayerCount);

  /** A hand is live: cards are out and there is something to act on. */
  readonly handInProgress = computed(() => this.game()?.tableStatus === 'RUNNING');

  /**
   * The table is short of players, so nothing is happening and nothing can.
   *
   * <p>Worth saying out loud. A table waiting for a second player looked exactly like one
   * mid-hand -- a phase of "Pre-Flop", five card outlines on the felt, "waiting for
   * opponent" under them -- which reads as a game that has started and then stalled,
   * rather than one that has not started because there is nobody to play against.
   */
  readonly waitingForPlayers = computed(() => !this.handInProgress() && this.readyPlayerCount() < 2);

  /** Enough players, no hand yet: the table is about to deal. */
  readonly aboutToDeal = computed(() =>
    !this.handInProgress() && !this.isGameFinished() && this.readyPlayerCount() >= 2);

  /** Whether any hand has been dealt here yet, which is what makes the felt worth drawing. */
  readonly hasDealtAHand = computed(() => this.handInProgress() || this.isGameFinished());


  readonly currentBet = computed(() => this.game()?.currentBet ?? 0);





  readonly soundEnabled = this.uiState.soundEnabled;
  readonly animationsEnabled = this.uiState.animationsEnabled;





  /**
   * Whether the winning hand is being shown.
   *
   * <p>A finished hand is a shown hand: the server only releases a winner's cards once
   * the hand is over, so there is no separate moment to wait for. This used to gate a
   * popup that covered the table; the result now lives on the winner's own seat, where
   * the cards it is talking about are.
   */
  readonly revealingWinner = computed(() => this.isGameFinished());

  /**
   * How much of the acting seat's clock is left, 1 down to 0, or null when no clock is
   * running.
   *
   * <p>Drives the width of the bar under that seat. Interpolated between server
   * updates, but always anchored to the last figure the server sent rather than to a
   * count this client has been keeping of its own.
   */
  private readonly _turnProgress = signal<number | null>(null);
  readonly turnProgress = this._turnProgress.asReadonly();

  /** The whole turn the clock is running down, in seconds; null while none is. */
  private readonly _turnTotal = signal<number | null>(null);

  /**
   * The turn clock as the nameplate draws it, in two stages, each emptying the nameplate
   * from end to end: the first part of the turn in the clock's own colour, then the last
   * {@link TURN_FINAL_SECONDS} in red. A turn no longer than that is red throughout.
   * Before the server's figure arrives, a full first stage.
   */
  readonly turnStage = computed<{ fill: number; final: boolean }>(() => {
    const progress = this._turnProgress();
    const total = this._turnTotal();
    if (progress === null || !total) return { fill: 1, final: false };
    // A straddle decision is one short stage, in the first stage's colour.
    if (this.straddleOpen()) return { fill: progress, final: false };
    const left = progress * total;
    const last = Math.min(TURN_FINAL_SECONDS, total);
    if (left > last) return { fill: (left - last) / (total - last), final: false };
    return { fill: left / last, final: true };
  });

  /**
   * Seconds until the table deals again, counted down from the end of the last hand.
   *
   * <p>Null whenever no hand is pending -- one is running, or there is nobody to play
   * against. Zero means the wait is up and the deal is due any moment.
   */
  private readonly _nextHandIn = signal<number | null>(null);
  readonly nextHandIn = this._nextHandIn.asReadonly();

  private turnTimer: ReturnType<typeof setInterval> | null = null;
  /** Which turn the clock is showing: the hand and the seat on it. */
  private turnShown: string | null = null;
  private nextHandTimer: ReturnType<typeof setInterval> | null = null;

  /** Card back chosen on the Settings page. */
  readonly cardBackColor = this.gameSettings.cardBackColor;
  readonly animateCards = this.gameSettings.showCardAnimations;
  readonly animateChips = this.gameSettings.showChipAnimations;

  /**
   * What amounts are counted in for the `chips` pipe: the big blind when Settings asks
   * for big blinds and the table has one, otherwise 0 for plain chips.
   */
  readonly chipUnit = computed(() => {
    // Display Stack In BB at a cash table, Display Tournament Chip Stack In BB at a tournament's.
    const inBigBlinds = this.isCashTable()
      ? this.gameSettings.stackInBigBlinds()
      : this.gameSettings.tournamentStackInBigBlinds();
    return inBigBlinds ? Math.max(0, this.game()?.bigBlind ?? 0) : 0;
  });

  /** Display Bet Amounts: each player's bet written by their seat. The pot shows either way. */
  readonly showBetAmounts = this.gameSettings.showBetAmounts;

  /**
   * Stream Mode keeps your own cards face down, and what you hold unsaid, while the hand
   * is live. Once it is over they are on the table for everyone anyway.
   */
  readonly hideOwnCards = computed(() => this.gameSettings.streamMode() && !this.isGameFinished());

  /**
   * Bumped when this table's feed skipped updates or reconnected: whatever the canvas was
   * animating from is out of date, so it puts the table straight instead.
   */
  readonly resync = signal(0);

  /** Printed into the felt the way a card room prints its name on the cloth. */
  readonly brandName = BRAND.name;

  /**
   * The seat whose clock is running, or null when no clock should be running at all.
   *
   * <p>A clock belongs to a decision somebody is being asked to make, and between hands
   * nobody is being asked anything: the table is showing who won and counting down to
   * the next deal. {@code currentPlayerIndex} still points at whoever acted last through
   * all of that, which is why reading it on its own left a timer draining away under a
   * winner's glowing seat.
   */
  readonly activeTurnPlayerId = computed(() => {
    if (!this.handInProgress() || this.isGameFinished()) return null;

    const game = this.game();
    const index = game?.currentPlayerIndex;
    if (!game?.players || index === undefined || index < 0) return null;

    const seat = game.players[index];
    if (!seat || seat.folded || seat.isAllIn) return null;

    return seat.id;
  });

  /**
   * Draws the acting seat's clock.
   *
   * <p>Every state the server sends carries how long the seat on the clock has left, so
   * this re-anchors to that figure each time one arrives rather than running a count of
   * its own. That is what makes two screens agree: they are both reporting the same
   * number from the same server, not each timing the turn from whenever they happened to
   * hear about it. It remains a display of the server's clock and not a replacement for
   * it -- the server holds the real deadline and acts for a player who has gone quiet.
   */
  private readonly turnClock = effect(() => {
    const game = this.game();
    const remaining = game?.turnSecondsRemaining ?? null;
    // A straddle decision runs on its own short clock, and a tournament seat's time bank
    // (once its turn clock ran out) on the seconds it had banked.
    const onClock = game?.players?.[game.currentPlayerIndex ?? -1];
    const total = (onClock?.usingTimeBank ? onClock.timeBankSeconds
      : game?.straddleOpen ? game.straddleSeconds : game?.turnSeconds) ?? null;
    untracked(() => {
      this.turnAnchor = remaining !== null && total ? { remaining, total, at: Date.now() } : null;
      this.drawTurnClock();
    });
  });

  /**
   * The last turn figure the server sent, and when it arrived. Kept so a table brought
   * back on screen can pick its clock up where the server's actually is.
   */
  private turnAnchor: { remaining: number; total: number; at: number } | null = null;

  /** A table out of sight draws no clock; brought back, it re-anchors to the server's. */
  private readonly turnClockOnScreen = effect(() => {
    this.active();
    untracked(() => this.drawTurnClock());
  });

  private drawTurnClock(): void {
    const anchor = this.turnAnchor;
    if (!anchor) {
      this.restartTurnTimer(null, null);
      return;
    }
    if (!this.active()) {
      // Out of sight: nothing redraws five times a second for nobody. The tab's own
      // countdown, drawn by the header from the same figure, carries on meanwhile.
      if (this.turnTimer) {
        clearInterval(this.turnTimer);
        this.turnTimer = null;
      }
      return;
    }
    const elapsed = (Date.now() - anchor.at) / 1000;
    let remaining = Math.max(0, anchor.remaining - elapsed);

    // A figure that spent a second or two in transit -- a slow response, a busy server --
    // says more time is left than the clock already showed, and anchored on arrival it
    // would push the clock back up. Within one turn the clock only runs down; a figure
    // with nearly all the time left is the seat's next turn, and starts it over.
    // The same seat deciding a straddle and then betting is two turns, not one.
    const turn = `${this.game()?.handNumber}:${this.activeTurnPlayerId()}:${this.straddleOpen()}:${this.onTimeBank()}`;
    const shown = this._turnProgress();
    if (turn === this.turnShown && shown !== null && remaining < anchor.total - FRESH_TURN_SECONDS) {
      remaining = Math.min(remaining, shown * anchor.total);
    }
    this.turnShown = turn;
    this.restartTurnTimer(remaining, anchor.total);
  }

  /** The seat on the clock is on its time bank (tournament tables only). */
  readonly onTimeBank = computed(() => {
    const game = this.game();
    return !!game?.players?.[game.currentPlayerIndex ?? -1]?.usingTimeBank;
  });

  /** True once the server has told us which seat at this table is ours. */
  readonly isSeated = computed(() => !!this.vm().game?.viewerPlayerId);

  /**
   * A cash table, where seats can be sat out of and busted stacks refilled. A tournament
   * table has a page of its own (the tournament's table view, which extends this one), and
   * a tournament table opened here is sent there; see {@link tournamentRedirect}.
   */
  readonly isCashTable = computed(() => !this.game()?.tournamentId);

  /**
   * A tournament table opened in the cash room -- from an old link, say -- goes to its
   * tournament's page, which shows the clock, the field and the tournament's own controls.
   * The tournament's table view overrides {@link redirectsTournamentTables} to stay put.
   */
  private readonly tournamentRedirect = effect(() => {
    const tournamentId = this.game()?.tournamentId;
    if (!tournamentId || !this.redirectsTournamentTables()) return;
    untracked(() => {
      if (this.hosted()) {
        this.closeTab.emit('Tournament tables open on the tournament page.');
      }
      this.router.navigate(['/tournaments', tournamentId, 'play']);
    });
  });

  /** Whether a tournament table opened here is sent to its tournament's page. */
  protected redirectsTournamentTables(): boolean {
    return true;
  }

  /** The cards are face up and the board is coming out with no more betting. */
  readonly runningOut = computed(() => !!this.game()?.runningOut);

  // -------------------------------------------------------------- tab state --

  /**
   * What this table's tab shows when several tables are open: the player's own cards,
   * whether they are on the clock and until when, and whether they folded. Built from
   * the table's own state, so it is exactly as current as the table is.
   */
  readonly tabState = computed<TableTabState>(() => {
    const me = this.humanPlayer();
    const game = this.game();
    const straddle = this.straddleChoice();
    const heroTurn = !!me && this.isHumanTurn() && (this.canPlayerAct() || straddle);
    const remaining = heroTurn ? game?.turnSecondsRemaining ?? null : null;
    return {
      name: this.tableName(),
      stakes: this.blinds(),
      seated: !!me,
      // Only ever the viewer's own seat's cards: nobody else's are in this list.
      heroCards: me && !me.sittingOut ? this.humanHand() : [],
      heroTurn,
      // The server sends time left, not a deadline (clocks differ), so the deadline is
      // anchored to this browser's clock the moment the figure arrived.
      turnEndsAt: remaining !== null ? Date.now() + remaining * 1000 : null,
      turnSeconds: heroTurn ? (straddle ? game?.straddleSeconds : game?.turnSeconds) ?? null : null,
      straddle,
      folded: !!me && me.folded && !me.sittingOut && this.handInProgress() && !this.isGameFinished(),
      unreadChat: this.chat.unread(),
    };
  });

  private readonly reportTab = effect(() => {
    const state = this.tabState();
    const id = this.tableId();
    if (this.hosted() && id) {
      untracked(() => this.openTables.report(id, state));
    }
  });

  // ------------------------------------------------------------- table info --

  /**
   * What the header's information panel says about this table. Only what is true of this
   * table and reported by it: a tournament table has no buy-in to show and no away clock,
   * and a table with no ante shows none.
   */
  readonly tableInfo = computed<TableInfo | null>(() => {
    const game = this.game();
    if (!game) return null;
    const cash = this.isCashTable();
    const bigBlind = game.bigBlind ?? 0;
    return {
      name: this.tableName(),
      game: "Texas Hold'em",
      potType: 'No Limit',
      format: cash ? 'Cash game' : 'Tournament',
      smallBlind: game.smallBlind ?? 0,
      bigBlind,
      ante: game.ante ?? 0,
      minBuyIn: cash ? this.tableMinBuyIn() : null,
      maxBuyIn: cash ? this.tableMaxBuyIn() : null,
      seated: (game.players ?? []).filter(p => !p.leaving).length,
      maxSeats: this.seatCount(),
      turnSeconds: game.turnSeconds ?? null,
      awayMinutes: cash ? AWAY_SECONDS / 60 : null,
      status: this.handInProgress() && !this.isGameFinished()
        ? `Hand #${game.handNumber ?? 1} in play`
        : this.waitingForPlayers() ? 'Waiting for players' : 'Between hands',
    };
  });

  // -------------------------------------------------------------- spectating --

  /**
   * The viewer is watching, not playing: the table has loaded and holds no seat of
   * theirs. This is the server's verdict, not a display choice -- a seat is only ever
   * the viewer's when the server says so (`viewerPlayerId`), and without one it sends no
   * hole cards and accepts no actions.
   */
  readonly isSpectator = computed(() => !!this.game() && !this.humanPlayer());

  /** A spectator at a cash table, who can buy in and sit down. */
  readonly canTakeSeat = computed(() =>
    this.isSpectator() && this.isCashTable() && this.game()?.tableStatus !== 'CLOSED');

  readonly hasFreeSeat = computed(() => this.seatSlots().some(slot => !slot.player));

  // ------------------------------------------------------------------ buy-in --

  readonly buyInOpen = signal(false);

  /** The seat picked, or null to take the first free one. */
  readonly buyInSeat = signal<number | null>(null);

  /**
   * This table as the buy-in needs it. The buy-in itself is the one dialog every way into
   * a seat uses -- this table's empty seats, Join Table in the lobby, Quick Join in the
   * header -- so they cannot drift apart.
   */
  readonly buyInTable = computed<BuyInTable | null>(() => {
    const game = this.game();
    const id = game?.id ?? this.currentTableId;
    if (!game || !id) return null;
    return {
      id, name: this.tableName(), smallBlind: game.smallBlind ?? 0, bigBlind: game.bigBlind ?? 0,
      moneyMode: game.moneyMode, minBuyIn: game.minBuyIn, maxBuyIn: game.maxBuyIn,
    };
  });

  private readonly buyInDialog = viewChild(BuyInDialogComponent);

  /** Opens the buy-in for a seat (or for whichever is free), when one can be taken. */
  openBuyIn(seat: number | null): void {
    if (!this.canTakeSeat()) return;
    if (seat !== null && this.seatSlots().some(slot => slot.seat === seat && slot.player)) return;
    this.buyInSeat.set(seat);
    this.buyInOpen.set(true);
  }

  closeBuyIn(): void {
    // Not while the seat is being taken: the server's answer is on its way.
    if (this.buyInDialog()?.busy()) return;
    this.buyInOpen.set(false);
  }

  /** Seated: the table as the new seat sees it. */
  onBuyInJoined(view: Game): void {
    this.buyInOpen.set(false);
    this.applyOwnView(view);
  }

  /** The seat went to somebody else first: show the table as it is now. */
  onBuyInSeatTaken(): void {
    if (this.currentTableId) {
      this.store.loadTable(this.currentTableId);
    }
  }

  /**
   * A seat taken at this table from outside it -- Quick Join, or Join Table in the lobby
   * opened over the tables -- shown at once rather than when the next update comes.
   */
  adoptSeat(view: Game): void {
    this.buyInOpen.set(false);
    this.applyOwnView(view);
  }

  // --------------------------------------------------------------- add stack --

  readonly topUpOpen = signal(false);

  /** The chips chosen to add. */
  readonly topUpAmount = signal(0);
  readonly topUpBusy = signal(false);
  readonly topUpError = signal<string | null>(null);

  /** Whether this table plays for money from the wallet (otherwise for free chips). */
  readonly realMoney = computed(() => this.game()?.moneyMode === 'REAL');

  /** The table's buy-in range in chips: its own, or 40 to 100 big blinds. */
  readonly tableMinBuyIn = computed(() =>
    this.game()?.minBuyIn ?? (this.game()?.bigBlind ?? 0) * MIN_BUY_IN_BIG_BLINDS);
  readonly tableMaxBuyIn = computed(() =>
    this.game()?.maxBuyIn ?? (this.game()?.bigBlind ?? 0) * MAX_BUY_IN_BIG_BLINDS);

  /** The key for the top-up or refill on the sheet now open: the same press sent twice adds once. */
  private moneyRequestKey = newRequestKey();

  /**
   * How many chips still fit under the table maximum, counting any already waiting -- and at a
   * real-money table, no more than the wallet covers.
   */
  readonly topUpRoom = computed(() => {
    const me = this.humanPlayer();
    const bigBlind = this.game()?.bigBlind ?? 0;
    if (!me || bigBlind <= 0) return 0;
    const room = this.tableMaxBuyIn() - me.chips - (me.pendingTopUp ?? 0);
    return Math.max(0, this.wallet.maxBuyIn(room, this.realMoney()));
  });

  /** The least the Buy-In sheet offers to add: a big blind, or the room left when that is less. */
  readonly topUpMin = computed(() => {
    const room = this.topUpRoom();
    const bigBlind = this.game()?.bigBlind ?? 0;
    return room <= 0 ? 0 : Math.min(room, Math.max(1, bigBlind));
  });

  /** During a hand the player is in, added chips wait for it to end. */
  readonly topUpWaits = computed(() => {
    const me = this.humanPlayer();
    return !!me && this.handInProgress() && !this.isGameFinished() && !me.sittingOut;
  });

  /** What the sheet says about chips added now: during a hand, when they arrive. */
  readonly topUpNotice = computed(() =>
    this.topUpWaits() ? "You're in this hand: the chips join your stack when it ends." : null);

  /** The spendable balance the Buy-In sheet shows at a real-money table; free chips have none. */
  readonly walletBalance = computed(() => (this.realMoney() ? this.wallet.balance() : null));

  /**
   * The Add Stack button, for this table by its own rules: a spectator buys in, an empty
   * stack is refilled as a new buy-in, a stack with chips is topped up to the maximum,
   * and a tournament stack is the tournament's business.
   */
  openAddStack(): void {
    if (this.isSpectator()) {
      if (this.canTakeSeat() && this.hasFreeSeat()) {
        this.openBuyIn(null);
      } else {
        this.errorHandler.addInfo(this.isCashTable()
          ? 'This table is full: there is no seat to buy in for.'
          : 'Chips cannot be added at a tournament table.');
      }
      return;
    }
    const me = this.humanPlayer();
    if (!me) return;
    if (!this.isCashTable()) {
      this.errorHandler.addInfo('Chips cannot be added at a tournament table.');
      return;
    }
    if (me.chips <= 0) {
      this.refillRequested.set(true);
      return;
    }
    if (this.topUpRoom() <= 0) {
      const bigBlind = this.game()?.bigBlind ?? 0;
      const maxBb = bigBlind > 0 ? Math.round(this.tableMaxBuyIn() / bigBlind) : MAX_BUY_IN_BIG_BLINDS;
      this.errorHandler.addInfo(this.stackRoom() > 0
        ? 'Your balance has no chips left to add.'
        : `Your stack is already at the table maximum of ${maxBb} big blinds.`);
      return;
    }
    this.moneyRequestKey = newRequestKey();
    this.topUpAmount.set(this.topUpRoom());
    this.topUpError.set(null);
    this.topUpOpen.set(true);
  }

  closeTopUp(): void {
    if (this.topUpBusy()) return;
    this.topUpOpen.set(false);
  }

  setTopUp(value: number | string): void {
    const amount = Math.round(Number(value) || 0);
    this.topUpAmount.set(Math.min(Math.max(amount, this.topUpMin()), this.topUpRoom()));
  }

  confirmTopUp(): void {
    const tableId = this.currentTableId;
    const me = this.humanPlayer();
    if (!tableId || !me || this.topUpBusy() || this.topUpAmount() <= 0) return;

    const waits = this.topUpWaits();
    this.topUpBusy.set(true);
    this.topUpError.set(null);
    this.tableService.topUp(tableId, me.id, this.topUpAmount(), this.moneyRequestKey)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: view => {
          this.topUpBusy.set(false);
          this.topUpOpen.set(false);
          this.applyOwnView(view);
          if (this.realMoney()) this.wallet.refresh();
          if (waits) {
            this.errorHandler.addInfo('Your chips will be added when this hand ends.');
          }
        },
        error: (err: { error?: { message?: string } }) => {
          this.topUpBusy.set(false);
          this.topUpError.set(err?.error?.message ?? 'Could not add chips. Please try again.');
        },
      });
  }






  readonly sortedPlayers = computed(() => {
    const game = this.game();
    if (!game?.players) return [];

    // Sort by seat position for stable positioning
    return [...game.players].sort((a, b) =>
      (a.seatPosition ?? 0) - (b.seatPosition ?? 0)
    );
  });

  /**
   * Number of seats the felt is laid out for: every seat the table has, whether anyone
   * is in it or not -- six at a cash table, nine at a tournament one.
   */
  readonly seatCount = computed(() => {
    const game = this.game();
    const highestTaken = Math.max(-1, ...(game?.players ?? []).map(p => p.seatPosition ?? 0));
    return Math.max(game?.maxSeats ?? 0, highestTaken + 1, 2);
  });

  /**
   * Every seat at the table, in the order they are drawn, each with whoever sits in it.
   *
   * <p>Drawn by seat number, so a player keeps their place on the oval as others come and
   * go, and an empty seat is somewhere to sit. The ring is turned so the viewer's own
   * seat is at the bottom -- every real poker client does this: you look at your own
   * seat head-on and read opponents around you. A spectator sees seat 1 there.
   */
  readonly seatSlots = computed<SeatSlot[]>(() => {
    const count = this.seatCount();
    const bySeat = new Map(this.sortedPlayers().map(p => [p.seatPosition ?? 0, p]));
    const turn = this.humanPlayer()?.seatPosition ?? 0;
    return Array.from({ length: count }, (_, seat) => ({
      seat,
      display: (((seat - turn) % count) + count) % count,
      player: bySeat.get(seat) ?? null,
    }));
  });

  /** Players around the table, the viewer first: the slots that are taken. */
  readonly seatedPlayers = computed(() =>
    [...this.seatSlots()]
      .sort((a, b) => a.display - b.display)
      .flatMap(slot => (slot.player ? [slot.player] : [])));

  isHero(player: { id?: string }): boolean {
    return !!player?.id && player.id === this.humanPlayer()?.id;
  }

  /** The seat's picture, or null to draw its initial instead. */
  avatarSrc(player: Player): string | null {
    return player.avatarUrl && !this.brokenAvatars().has(player.id) ? player.avatarUrl : null;
  }

  /** The colour behind a seat's initial: one of a few, and always the same for a name. */
  avatarTint(player: Player): string {
    let hash = 0;
    for (const letter of player.name) hash = (hash * 31 + (letter.codePointAt(0) ?? 0)) | 0;
    return AVATAR_TINTS[Math.abs(hash) % AVATAR_TINTS.length];
  }

  /** Seats whose picture failed to load, which fall back to their initial. */
  private readonly brokenAvatars = signal<ReadonlySet<string>>(new Set());

  avatarFailed(player: Player): void {
    this.brokenAvatars.update(set => new Set(set).add(player.id));
  }

  // --------------------------------------------------------------- profile --

  /** The seat whose profile card is open. */
  readonly profilePlayer = signal<Player | null>(null);

  /** That player's record, once it arrives; null while loading or when there is none. */
  readonly profileStats = signal<PlayerStatsSummary | null>(null);
  readonly profileStatsLoading = signal(false);

  openProfile(player: Player): void {
    this.profilePlayer.set(player);
    this.profileStats.set(null);
    this.profileStatsLoading.set(true);
    this.statistics.getPlayerStatsSummary(player.name)
      .pipe(catchError(() => of(null)), takeUntil(this.destroy$))
      .subscribe(stats => {
        // A second click may have opened someone else's card in the meantime.
        if (this.profilePlayer()?.id !== player.id) return;
        // Somebody who has not played yet has a record of nothing.
        this.profileStats.set(stats && stats.handsPlayed > 0 ? stats : null);
        this.profileStatsLoading.set(false);
      });
  }

  closeProfile(): void {
    this.profilePlayer.set(null);
  }

  // ------------------------------------------------------------- reactions --

  readonly emotes = EMOTES.map(emote => ({ ...emote, still: stillSrc(emote.id) }));
  readonly throwables = THROWABLES.map(item => ({ ...item, still: stillSrc(item.id) }));

  /** The tray of emotes, opened from the dock. */
  readonly emoteTrayOpen = signal(false);

  toggleEmoteTray(): void {
    this.emoteTrayOpen.update(open => !open);
  }

  sendEmote(id: EmoteId): void {
    this.reactions.emote(id);
    this.emoteTrayOpen.set(false);
  }

  /** Something can be thrown at a seat by a seated viewer, at anybody but themselves. */
  canThrowAt(player: Player): boolean {
    return !!this.humanPlayer() && !this.isHero(player) && this.gameSettings.allowThrowables();
  }

  /** Throws from the profile card, which closes so the throw can be seen landing. */
  throwAt(player: Player, id: ThrowableId): void {
    this.reactions.throwAt(player.id, id);
    this.closeProfile();
  }

  /** What a seat is saying, as a list of one so a new line replays the pop-in. */
  bubbleFor(player: Player) {
    const bubble = this.reactions.bubbles().get(player.id);
    return bubble ? [bubble] : [];
  }

  emoteFor(player: Player) {
    const emote = this.reactions.emotes().get(player.id);
    return emote ? [emote] : [];
  }

  trackByKey(_: number, item: { key: number }): number {
    return item.key;
  }

  /** The open profile's seat as it is now, so its stack stays current while open. */
  readonly profileSeat = computed(() => {
    const open = this.profilePlayer();
    if (!open) return null;
    return this.game()?.players.find(p => p.id === open.id) ?? open;
  });


  readonly isFolded = computed(() => this.humanPlayer()?.folded ?? false);


  readonly isAllIn = computed(() => this.humanPlayer()?.isAllIn ?? false);


  readonly humanChips = computed(() => this.humanPlayer()?.chips ?? 0);


  readonly humanBet = computed(() => this.humanPlayer()?.betAmount ?? 0);


  readonly humanHand = computed(() => this.humanPlayer()?.hand ?? []);


  readonly placeholderCards = computed(() => {
    const count = 5 - this.communityCards().length - this.visibleRabbitCards().length;
    return Array.from({ length: Math.max(0, count), }, (_, i) => i);
  });

  // ------------------------------------------------------------ rabbit hunt --

  /** The board a hand that ended early would have had, when the server offers it. */
  readonly rabbitCards = computed(() => (this.isGameFinished() ? this.game()?.rabbitCards ?? [] : []));

  /** Whether the viewer asked to see the rabbit for this hand. */
  readonly rabbitShown = signal(false);

  readonly visibleRabbitCards = computed(() => (this.rabbitShown() ? this.rabbitCards() : []));

  toggleRabbit(): void {
    this.rabbitShown.update(shown => !shown);
  }

  // ------------------------------------------------------------ show cards --

  /**
   * Your cards the table can see, a bit per card: those you chose to show, or the whole
   * hand once a showdown or an all-in runout has turned it over. While a change you made
   * is on its way to the server it counts as made, so the card moves at your touch.
   */
  readonly heroShown = computed(() => {
    const me = this.humanPlayer();
    const count = me?.hand?.length ?? 0;
    if (!me || count === 0) return 0;
    const all = (1 << count) - 1;
    if (me.revealed) return all;
    return (this.pendingShown() ?? me.shownCards ?? 0) & all;
  });

  /** What you have just asked the table to see, until the server has answered. */
  private readonly pendingShown = signal<number | null>(null);
  private showRequests = 0;

  /**
   * Whether the viewer can still show cards from the hand just finished: it is over,
   * they were dealt in, and the table has not already seen both.
   */
  readonly canShowCards = computed(() => {
    const me = this.humanPlayer();
    if (!this.isGameFinished() || !me || (me.hand?.length ?? 0) < 2 || me.sittingOut) return false;
    // Auto Muck Cards: nothing from the hand just played is offered to show.
    if (this.gameSettings.autoMuck()) return false;
    return this.heroShown() !== (1 << (me.hand?.length ?? 0)) - 1 && !me.revealed;
  });

  /**
   * Whether your cards can be shown or hidden one at a time, by touching them: you hold
   * some, and they are not already face up for everyone at a showdown.
   */
  readonly canToggleShown = computed(() => {
    const me = this.humanPlayer();
    if (this.gameSettings.autoMuck() && this.isGameFinished()) return false;
    return !!me && (me.hand?.length ?? 0) > 0 && !me.revealed;
  });

  /** Whether your card at this position (0 the first) is showing to the table. */
  isCardShown(index: number): boolean {
    return (this.heroShown() & (1 << index)) !== 0;
  }

  /**
   * Your cards you chose to show, a bit per card: by touching the top of one, or with the
   * Show button. Not those a showdown or an all-in runout turned over for everybody --
   * your own seat is told only what you chose.
   */
  readonly heroChoseToShow = computed(() => {
    const me = this.humanPlayer();
    const count = me?.hand?.length ?? 0;
    if (!me || count === 0) return 0;
    return (this.pendingShown() ?? me.shownCards ?? 0) & ((1 << count) - 1);
  });

  /**
   * Whether you chose to show your card at this position: it stands a little higher, with
   * an eye over it.
   */
  isCardShownByChoice(index: number): boolean {
    return (this.heroChoseToShow() & (1 << index)) !== 0;
  }

  /** What touching the top of your card at this position does, for a screen reader. */
  cardShowLabel(index: number): string {
    return this.isCardShown(index)
      ? `Hide card ${index + 1} from the table`
      : `Show card ${index + 1} to the table`;
  }

  /** Shows your card at this position to the table, or hides it again. */
  toggleCardShown(index: number): void {
    if (!this.canToggleShown()) return;
    const bit = 1 << index;
    this.setCardsShown(bit, !this.isCardShown(index));
  }

  /** Shows both cards: the Show button, once the hand is over. */
  showCards(cards: number): void {
    this.setCardsShown(cards, true);
  }

  private setCardsShown(cards: number, shown: boolean): void {
    const tableId = this.currentTableId;
    const me = this.humanPlayer();
    if (!tableId || !me) return;
    const before = this.heroShown();
    this.pendingShown.set(shown ? before | cards : before & ~cards);
    this.showRequests++;
    const settle = () => {
      if (--this.showRequests === 0) this.pendingShown.set(null);
    };
    this.tableService.showCards(tableId, me.id, cards, shown)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: view => {
          this.applyOwnView(view);
          settle();
        },
        error: err => {
          settle();
          this.reportFailure(err, shown ? 'Could not show your card.' : 'Could not hide your card.');
        },
      });
  }

  // ------------------------------------------------------------- straddles --
  // At a cash table the seat after the big blind may straddle -- put in a blind raise of
  // two big blinds before the betting starts -- and the seat after a straddler may double
  // it again, round as far as the button. Each has five seconds, drawn in the clock's
  // first colour, and running out of time declines. Straddles are blind: until they are
  // settled nobody is sent their own cards, so everybody's lie face down.

  /** A straddle is being decided at this table, by whichever seat is on the clock. */
  readonly straddleOpen = computed(() => {
    const game = this.game();
    return !!game?.straddleOpen && game.tableStatus === 'RUNNING' && !this.isGameFinished();
  });

  /** The decision is the viewer's: Decline and Straddle stand in for the action buttons. */
  readonly straddleChoice = computed(() => this.straddleOpen() && this.vm().canPlayerAct);

  /** What straddling would make the viewer's bet. */
  readonly straddleAmount = computed(() => this.game()?.straddleAmount ?? 0);

  /** An answer is on its way to the server, so the buttons take one press. */
  readonly straddleSent = signal(false);

  /** Straddles (true) or declines (false) the straddle on offer to the viewer. */
  decideStraddle(straddle: boolean): void {
    const tableId = this.currentTableId;
    const me = this.humanPlayer();
    if (!tableId || !me || !this.straddleChoice() || this.straddleSent()) return;
    this.straddleSent.set(true);
    this.tableService.straddle(tableId, me.id, straddle)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: view => {
          this.straddleSent.set(false);
          this.applyOwnView(view);
        },
        error: err => {
          this.straddleSent.set(false);
          this.reportFailure(err, straddle ? 'Could not straddle.' : 'Could not decline the straddle.');
        },
      });
  }

  // ----------------------------------------------------------- run it twice --
  //
  // Cash tables: when every player left in a hand is all in (or all in but one who has
  // called) with cards still to come, each of them is asked at once whether to run the rest
  // of the board once or twice. The board runs twice only if all say twice, so the first
  // to say once settles it there and then; otherwise nobody's cards are turned over until
  // they have all answered or the time is up, and no answer is once.
  //
  // The question is put in the dock, where the betting buttons are -- nobody has anything
  // left to bet -- with the time left to answer on the viewer's own nameplate.

  /** The players all in are choosing to run the board once or twice. */
  readonly runItDeciding = computed(() => !!this.game()?.runItDeciding && !this.isGameFinished());

  /** The viewer is one of them and has yet to answer: Run Once and Run Twice are in the dock. */
  readonly runItAsked = computed(() =>
    this.runItDeciding() && this.humanPlayer()?.runItChoice === 'PENDING' && this.runItAnswer() === null);

  /**
   * What the viewer answered, and in which hand, kept here so it shows at once and stays
   * shown until the choice closes.
   */
  private readonly runItAnswerGiven = signal<{ hand: number | undefined; choice: 'ONCE' | 'TWICE' } | null>(null);

  /**
   * What the viewer answered in the choice now open, if they have. Only ever this hand's:
   * an answer that closed the last choice arrives after the table has moved on, so one kept
   * from an earlier hand would stand in for the viewer's answer to the next.
   */
  readonly runItAnswer = computed<'ONCE' | 'TWICE' | null>(() => {
    const given = this.runItAnswerGiven();
    if (!given || !this.runItDeciding()) return null;
    return given.hand === this.game()?.handNumber ? given.choice : null;
  });

  /** How many of the players asked have answered, out of how many. */
  readonly runItAnswered = computed(() => {
    const asked = (this.game()?.players ?? []).filter(p => !!p.runItChoice);
    return { answered: asked.filter(p => p.runItChoice !== 'PENDING').length, asked: asked.length };
  });

  /**
   * What the dock says while the choice is open to anyone not being asked: what the viewer
   * chose, or how many of those asked have answered.
   */
  readonly runItStatus = computed(() => {
    const answer = this.runItAnswer() ?? this.viewerRunItChoice();
    const { answered, asked } = this.runItAnswered();
    if (answer) {
      return `You chose ${answer === 'TWICE' ? 'twice' : 'once'} · waiting for the others`;
    }
    return `Run once or twice? ${answered} of ${asked} answered`;
  });

  /** The viewer's own answer as the server has it, if it has one. */
  private readonly viewerRunItChoice = computed<'ONCE' | 'TWICE' | null>(() => {
    const choice = this.humanPlayer()?.runItChoice;
    return choice === 'ONCE' || choice === 'TWICE' ? choice : null;
  });

  /** An answer is on its way to the server, so the buttons take one press. */
  readonly runItSent = signal(false);

  /** Seconds left to choose, counted down here from the server's figure. */
  readonly runItSecondsLeft = signal<number | null>(null);

  /**
   * The share of the time to choose that is left, for the clock on the viewer's own
   * nameplate: the turn clock's bar, emptying from the right.
   */
  readonly runItTimeShare = computed(() => {
    const left = this.runItSecondsLeft();
    const total = this.game()?.runItSeconds || 10;
    return left === null ? 0 : Math.max(0, Math.min(1, left / total));
  });

  private runItTimer: ReturnType<typeof setInterval> | null = null;

  /** The server's figure the countdown is running from. */
  private runItAnchor: number | null = null;

  /**
   * Re-anchors the countdown on each new figure the server sends, and stops it when the
   * choice closes. The same figure again -- the table re-read, nothing new from the server --
   * leaves the count running rather than putting it back.
   */
  private readonly runItClock = effect(() => {
    const deciding = this.runItDeciding();
    const remaining = deciding ? this.game()?.runItSecondsRemaining ?? null : null;
    untracked(() => {
      if (!deciding) {
        this.runItAnswerGiven.set(null);
      }
      if (remaining !== null && remaining === this.runItAnchor && this.runItTimer) {
        return;
      }
      this.runItAnchor = remaining;
      this.restartRunItTimer(remaining);
    });
  });

  private restartRunItTimer(remainingSeconds: number | null): void {
    if (this.runItTimer) {
      clearInterval(this.runItTimer);
      this.runItTimer = null;
    }
    if (remainingSeconds === null) {
      this.runItSecondsLeft.set(null);
      return;
    }
    const endsAt = Date.now() + remainingSeconds * 1000;
    const draw = () => {
      const left = Math.max(0, (endsAt - Date.now()) / 1000);
      this.runItSecondsLeft.set(left);
      if (left <= 0 && this.runItTimer) {
        clearInterval(this.runItTimer);
        this.runItTimer = null;
      }
    };
    draw();
    this.runItTimer = setInterval(draw, 250);
  }

  /** Answers the choice: run the board twice (true) or once. An answer cannot be changed. */
  decideRunIt(twice: boolean): void {
    const tableId = this.currentTableId;
    const me = this.humanPlayer();
    if (!tableId || !me || !this.runItAsked() || this.runItSent()) return;
    const hand = this.game()?.handNumber;
    this.runItSent.set(true);
    this.tableService.runIt(tableId, me.id, twice)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: view => {
          this.runItSent.set(false);
          this.runItAnswerGiven.set({ hand, choice: twice ? 'TWICE' : 'ONCE' });
          this.applyOwnView(view);
        },
        error: err => {
          this.runItSent.set(false);
          this.reportFailure(err, 'Could not send your choice.');
        },
      });
  }

  /** The board is being run twice. */
  readonly runsTwice = computed(() => (this.game()?.runCount ?? 1) === 2);

  /** How many board cards both runs share. */
  readonly runItShared = computed(() => this.game()?.runItSharedCards ?? 0);

  /**
   * The second run has begun dealing: the first run's own cards rise, and the second run's
   * are placed under them.
   */
  readonly secondRunStarted = computed(() =>
    this.runsTwice() && (this.game()?.secondBoard?.length ?? 0) > this.runItShared());

  /** Run twice: the second run's own cards, as far as they are dealt; none until it begins. */
  readonly secondRunCards = computed(() =>
    this.secondRunStarted() ? (this.game()?.secondBoard ?? []).slice(this.runItShared()) : []);

  /**
   * The second run, in the board's five places: nothing where both runs share a card (it is
   * already on the board), the second run's card under the first run's where they differ.
   */
  readonly secondRunSlots = computed(() => {
    const board = this.game()?.secondBoard ?? [];
    const shared = this.runItShared();
    return Array.from({ length: 5 }, (_, i) => ({ card: i >= shared ? board[i] ?? null : null }));
  });

  /**
   * The viewer's own hole cards as their seat draws them: the cards, or a back for each
   * while the straddles are being decided and the server has yet to turn them over.
   */
  readonly heroCards = computed<(Card | null)[]>(() => {
    const hand = this.humanHand();
    if (hand.length) return hand;
    const me = this.humanPlayer();
    if (!me || !this.straddleOpen() || me.folded || me.sittingOut) return [];
    return Array.from({ length: me.cardCount ?? 0 }, () => null);
  });

  trackByHeroCard(index: number, card: Card | null): string {
    return card ? `${card.suit}-${card.value}` : `back-${index}`;
  }

  // --------------------------------------------------------------- sit out --

  /** The viewer has asked to sit out (the Sit Out box is ticked). */
  readonly isAway = computed(() => !!this.humanPlayer()?.away);

  /**
   * The viewer still holds cards in the hand being played. Sitting out or busting does
   * not take a seat out of that: it plays on, and away mode starts when the hand ends.
   */
  private readonly inLiveHand = computed(() => {
    const me = this.humanPlayer();
    return !!me && this.handInProgress() && !this.isGameFinished() && !me.sittingOut;
  });

  /**
   * Away mode: the one state both ways of going away share -- the player sat out, or
   * their stack ran out. The action buttons give way to "I'm Back" and the server's
   * countdown to losing the seat. Cash tables only; a tournament seat is never away.
   */
  readonly awayMode = computed(() => {
    const me = this.humanPlayer();
    if (!me || !this.isCashTable() || this.inLiveHand()) return false;
    return !!me.away || me.chips <= 0;
  });

  /** Sit Out is ticked but the hand under way is still being played out. */
  readonly sitOutPending = computed(() => this.isAway() && this.inLiveHand());

  toggleSitOut(): void {
    this.setSitOut(!this.isAway());
  }

  private setSitOut(away: boolean): void {
    const tableId = this.currentTableId;
    const me = this.humanPlayer();
    if (!tableId || !me) return;
    this.tableService.sitOut(tableId, me.id, away)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: view => this.applyOwnView(view),
        error: err => this.reportFailure(err, 'Could not change your sit-out status.'),
      });
  }

  /**
   * "I'm Back". A seat with chips is dealt in again from the next hand; an empty one has
   * nothing to be dealt in with, so coming back means refilling it first.
   */
  comeBack(): void {
    const me = this.humanPlayer();
    if (!me) return;
    if (me.chips <= 0) {
      this.refillRequested.set(true);
    } else {
      this.setSitOut(false);
    }
  }

  // --------------------------------------------------------- player menu --

  /**
   * The seat's options, behind the tick at the right of the action dock: Sit Out, Auto
   * Straddle and Fold to Any Bet.
   */
  readonly playerMenuOpen = signal(false);

  togglePlayerMenu(): void {
    this.playerMenuOpen.update(open => !open);
  }

  closePlayerMenu(): void {
    this.playerMenuOpen.set(false);
  }

  /** On a phone the options cover the action buttons: they give way when the turn comes. */
  private readonly closeOptionsOnTurn = effect(() => {
    if (this.canPlayerAct() || this.straddleChoice()) untracked(() => this.closePlayerMenu());
  });

  /** Auto Straddle: every straddle offered to this seat is taken, without asking. */
  readonly autoStraddle = signal(false);

  /** Fold to Any Bet: each turn, a free check is taken and any bet is folded to. */
  readonly foldToAnyBet = signal(false);

  toggleAutoStraddle(): void {
    this.autoStraddle.update(on => !on);
  }

  toggleFoldToAnyBet(): void {
    this.foldToAnyBet.update(on => !on);
  }

  private readonly takeStraddle = effect(() => {
    const offered = this.straddleChoice();
    const auto = this.autoStraddle();
    untracked(() => {
      if (offered && auto && !this.straddleSent()) this.decideStraddle(true);
    });
  });

  // ---------------------------------------------------------------- refill --

  /**
   * Seconds left on the away-mode countdown, or null when the seat is not on one.
   * The same server deadline covers a seat sat out and a busted one.
   */
  private readonly _awaySecondsLeft = signal<number | null>(null);
  readonly awaySecondsLeft = this._awaySecondsLeft.asReadonly();

  /** A refill is a buy-in: the table's own range, and at a real-money table what the wallet covers. */
  readonly refillMin = computed(() => this.tableMinBuyIn());
  readonly refillMax = computed(() => this.wallet.maxBuyIn(this.tableMaxBuyIn(), this.realMoney()));
  readonly refillAmount = signal(0);
  readonly refillInFlight = signal(false);

  /** The busted player pressed "I'm Back", which for an empty stack means refilling. */
  readonly refillRequested = signal(false);

  /** The refill prompt, opened from "I'm Back" while the seat is busted. */
  readonly refillOpen = computed(() =>
    this.refillRequested() && this.isCashTable() && (this.humanPlayer()?.chips ?? 1) <= 0);

  /** "05:00" for the away-mode countdown. */
  readonly awayClock = computed(() => {
    const left = Math.ceil(this.awaySecondsLeft() ?? 0);
    return `${String(Math.floor(left / 60)).padStart(2, '0')}:${String(left % 60).padStart(2, '0')}`;
  });

  private awayTimer: ReturnType<typeof setInterval> | null = null;

  /**
   * Counts down the server's away deadline, re-anchored to each figure it sends, the
   * same way the turn clock is: the server holds the real deadline and gives the seat up
   * itself, so a reload or reconnect resumes the count rather than restarting it, and
   * this is only ever narration.
   */
  private readonly awayClockEffect = effect(() => {
    const me = this.humanPlayer();
    const serverRemaining = me?.refillSecondsRemaining ?? null;
    const away = this.awayMode();
    untracked(() => {
      if (!away || !me) {
        this.forgetLocalAwayStart();
        this.restartAwayTimer(null, false);
      } else if (serverRemaining !== null) {
        this.forgetLocalAwayStart();
        this.restartAwayTimer(serverRemaining, false);
      } else {
        this.restartAwayTimer(this.localAwaySecondsLeft(me.id), true);
      }
    });
  });

  // A server that predates the shared away deadline sends no countdown for a seat that
  // sat out. Rather than show none, the table keeps one itself: started when away mode
  // began and saved in the browser, so a reload carries on from where it was instead of
  // starting over, and given up through the ordinary leave when it runs out. As soon as
  // the server sends a deadline, that is used instead.

  private localAwayKey(playerId: string): string {
    return `away-since:${this.currentTableId}:${playerId}`;
  }

  /** Seconds left on the browser-kept countdown, starting it if it is not running. */
  private localAwaySecondsLeft(playerId: string): number {
    const key = this.localAwayKey(playerId);
    let since = Date.now();
    try {
      const saved = Number(localStorage.getItem(key));
      if (saved > 0 && saved <= since) {
        since = saved;
      } else {
        localStorage.setItem(key, String(since));
      }
    } catch {
      // Storage unavailable (private mode): count from now.
    }
    return Math.max(0, AWAY_SECONDS - (Date.now() - since) / 1000);
  }

  private forgetLocalAwayStart(): void {
    const me = this.humanPlayer();
    if (!me || !this.currentTableId) return;
    try {
      localStorage.removeItem(this.localAwayKey(me.id));
    } catch {
      // Nothing saved, nothing to clear.
    }
  }

  /** What the Buy-In sheet says when it opens for an empty stack: how long the seat is held. */
  readonly refillNotice = computed(() => {
    const clock = this.awaySecondsLeft() === null ? null : this.awayClock();
    return clock
      ? `You're out of chips: buy in again within ${clock} to keep your seat.`
      : "You're out of chips: buy in again to keep your seat.";
  });

  /** Seeds the refill amount when the prompt opens. */
  private readonly seedRefill = effect(() => {
    const open = this.refillOpen();
    const max = this.refillMax();
    untracked(() => {
      if (open && this.refillAmount() === 0) {
        this.moneyRequestKey = newRequestKey();
        this.refillAmount.set(max);
      }
      if (!open) this.refillAmount.set(0);
    });
  });

  setRefill(amount: number | string): void {
    const value = Math.round(Number(amount) || 0);
    this.refillAmount.set(Math.min(Math.max(value, this.refillMin()), this.refillMax()));
  }

  confirmRefill(): void {
    const tableId = this.currentTableId;
    const me = this.humanPlayer();
    if (!tableId || !me || this.refillInFlight()) return;
    this.refillInFlight.set(true);
    this.tableService.refill(tableId, me.id, this.refillAmount(), this.moneyRequestKey)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: view => {
          this.refillInFlight.set(false);
          this.refillRequested.set(false);
          this.applyOwnView(view);
          if (this.realMoney()) this.wallet.refresh();
          // A refill is coming back. The server clears Sit Out with it; this covers a
          // server that predates that, which would otherwise leave the seat sat out.
          if (this.humanPlayer()?.away) this.setSitOut(false);
        },
        error: err => {
          this.refillInFlight.set(false);
          this.reportFailure(err, 'Could not refill your stack.');
        },
      });
  }

  cancelRefill(): void {
    this.refillRequested.set(false);
  }

  /**
   * Runs the away countdown from `remainingSeconds`. When the count is the browser's own
   * (`releaseOnExpiry`), running out gives the seat up here, since no server deadline
   * will; a server deadline is the server's to act on.
   */
  private restartAwayTimer(remainingSeconds: number | null, releaseOnExpiry: boolean): void {
    if (this.awayTimer) {
      clearInterval(this.awayTimer);
      this.awayTimer = null;
    }
    if (remainingSeconds === null) {
      this._awaySecondsLeft.set(null);
      return;
    }

    const endsAt = Date.now() + remainingSeconds * 1000;
    const draw = () => {
      const left = Math.max(0, (endsAt - Date.now()) / 1000);
      this._awaySecondsLeft.set(left);
      if (left <= 0) {
        if (this.awayTimer) {
          clearInterval(this.awayTimer);
          this.awayTimer = null;
        }
        if (releaseOnExpiry && this.awayMode()) {
          this.forgetLocalAwayStart();
          this.errorHandler.addInfo('You were away too long, so your seat was given up.');
          this.leaveTable();
        }
      }
    };
    draw();
    this.awayTimer = setInterval(draw, 1000);
  }

  /**
   * Sends the viewer back to the lobby once their seat is gone from under them -- the
   * refill countdown ran out, or the table freed a seat it stopped hearing from.
   */
  private hadSeat = false;
  private readonly seatLost = effect(() => {
    const me = this.humanPlayer();
    const game = this.game();
    untracked(() => {
      if (me) {
        this.hadSeat = true;
        return;
      }
      if (this.hadSeat && game && this.isCashTable()) {
        this.hadSeat = false;
        if (this.standingUp) {
          // Stood up on purpose, and confirmed first: still at the table, watching, until they
          // sit down again. Nothing to say about it.
          this.standingUp = false;
          return;
        }
        if (this.hosted()) {
          // Among other open tables, losing a seat is not leaving the table: it stays
          // open, to watch or to sit down at again.
          this.errorHandler.addInfo(`Your seat at ${this.tableName()} was given up.`);
        } else {
          this.returnToLobby('Your seat was given up.');
        }
      }
    });
  });

  // ----------------------------------------------------------- pre-actions --

  readonly preAction = signal<PreAction | null>(null);

  /** The amount a queued CALL was armed for; it is dropped if the price changes. */
  private preActionCallAmount = 0;

  /**
   * Whether the viewer can queue an action: in the hand, with chips behind, and
   * somebody else on the clock.
   */
  readonly canPreAct = computed(() => {
    const me = this.humanPlayer();
    if (!me || !this.handInProgress() || this.isGameFinished() || this.phase() === 'SHOWDOWN') return false;
    // Nothing is left to bet while the board is run, or while how many times is being chosen.
    if (me.folded || me.isAllIn || me.sittingOut || this.runningOut() || this.runItDeciding()) return false;
    return !this.canPlayerAct();
  });

  togglePreAction(action: PreAction): void {
    if (this.preAction() === action) {
      this.preAction.set(null);
      return;
    }
    this.preActionCallAmount = this.callAmount();
    this.preAction.set(action);
  }

  /** Drops a queued action the table has moved past: a new street, a new price. */
  private readonly expirePreAction = effect(() => {
    const queued = this.preAction();
    const toCall = this.callAmount();
    const canQueue = this.canPreAct();
    const canAct = this.canPlayerAct();
    untracked(() => {
      if (!queued || canAct) return;
      if (!canQueue) {
        this.preAction.set(null);
      } else if (queued === 'CHECK' && toCall > 0) {
        this.preAction.set(null);
      } else if (queued === 'CALL' && toCall !== this.preActionCallAmount) {
        this.preAction.set(null);
      }
    });
  });

  private readonly handNumber = computed(() => this.game()?.handNumber ?? null);

  /** A new betting round starts with nothing queued. */
  private readonly clearPreActionOnStreet = effect(() => {
    this.phase();
    this.handNumber();
    untracked(() => this.preAction.set(null));
  });

  /** Takes the queued action the moment the turn arrives. */
  private readonly firePreAction = effect(() => {
    const canAct = this.canPlayerAct();
    const foldToAnyBet = this.foldToAnyBet();
    untracked(() => {
      if (!canAct) return;
      if (foldToAnyBet) {
        // Fold to Any Bet stands in for whatever was queued: a free check, or a fold.
        this.preAction.set(null);
        if (this.canCheck()) this.check();
        else this.fold();
        return;
      }
      const queued = this.preAction();
      if (!queued) return;
      this.preAction.set(null);

      const free = this.canCheck();
      switch (queued) {
        case 'CHECK_FOLD':
          if (free) this.check();
          else this.fold();
          break;
        case 'CHECK':
          if (free) this.check();
          break;
        case 'CALL':
          if (free) this.check();
          else if (this.callAmount() === this.preActionCallAmount) this.callOrAllIn();
          break;
        case 'CALL_ANY':
          if (free) this.check();
          else this.callOrAllIn();
          break;
      }
    });
  });

  /** Calls, or goes all in when the stack does not cover the call. */
  private callOrAllIn(): void {
    if (this.canCall()) {
      this.call();
    } else {
      this.allIn();
    }
  }

  // ------------------------------------------------------- chip animation --

  readonly flyingChips = signal<FlyingChip[]>([]);
  private chipSequence = 0;
  private chipTimer: ReturnType<typeof setTimeout> | null = null;

  /**
   * Slides a stack of chips from the middle of the felt to each seat that won, as the
   * pot is pushed. Measured from the DOM because the seats are placed by CSS.
   */
  private launchChipsToWinners(): void {
    const felt = this.felt()?.nativeElement;
    const winners = this.winnerIds();
    // Nobody sees a table that is out of sight, so it does not animate. The canvas pushes
    // the pot itself when it is drawing the table.
    if (!felt || winners.length === 0 || !this.animationsEnabled() || !this.active() || this.canvasLive()) return;

    const feltBox = felt.getBoundingClientRect();
    // From the pot itself, wherever the layout has put it.
    const potBox = felt.querySelector<HTMLElement>('.pot')?.getBoundingClientRect();
    const originX = potBox ? potBox.left + potBox.width / 2 - feltBox.left : feltBox.width / 2;
    const originY = potBox ? potBox.top + potBox.height / 2 - feltBox.top : feltBox.height * 0.5;

    const chips: FlyingChip[] = [];
    for (const id of winners) {
      const target = felt.querySelector<HTMLElement>(`[data-player-id="${id}"] .avatar-wrap`);
      if (!target) continue;
      const box = target.getBoundingClientRect();
      const dx = box.left + box.width / 2 - feltBox.left - originX;
      const dy = box.top + box.height / 2 - feltBox.top - originY;
      for (let i = 0; i < CHIPS_PER_WINNER; i++) {
        chips.push({
          id: ++this.chipSequence,
          // A little scatter, so the stack does not travel as one disc.
          x: originX + (i - CHIPS_PER_WINNER / 2) * 3,
          y: originY + (i % 2) * 3,
          dx,
          dy,
          delay: i * 60,
        });
      }
    }

    this.flyingChips.set(chips);
    if (this.chipTimer) clearTimeout(this.chipTimer);
    this.chipTimer = setTimeout(
      () => this.flyingChips.set([]),
      CHIP_FLIGHT_MS + CHIPS_PER_WINNER * 60 + 100
    );
  }

  trackByChip(index: number, chip: FlyingChip): number {
    return chip.id;
  }

  // ---------------------------------------------------------------- canvas --

  /**
   * The canvas is drawing the cards, chips and button. Until it is -- and for good, if it
   * cannot (no WebGL) -- the DOM draws them itself.
   */
  readonly canvasLive = signal(false);

  /**
   * The felt as the canvas draws it: the same decisions the template makes about what is
   * shown, so the two can never disagree about whose cards are face up.
   */
  readonly canvasState = computed<SceneState>(() => {
    const game = this.game();
    const dealt = this.hasDealtAHand();
    // A dead button sits on an empty seat, and is drawn there by the page rather than on a player.
    const dealer = game?.deadButton ? undefined : game?.players?.[game.dealerPosition ?? -1];
    return {
      handNumber: dealt ? game?.handNumber ?? null : null,
      finished: this.isGameFinished(),
      pot: this.potSize(),
      winningAmount: this.winningAmount(),
      board: dealt ? this.communityCards() : [],
      rabbit: this.visibleRabbitCards(),
      secondRun: dealt ? this.secondRunCards() : [],
      dealerId: dealer?.id ?? null,
      backColor: this.cardBackColor(),
      seatCount: this.seatCount(),
      smallBlind: game?.smallBlind ?? 0,
      bigBlind: game?.bigBlind ?? 0,
      fourColor: this.gameSettings.fourColorDeck(),
      seats: this.seatSlots().flatMap(slot => (slot.player ? [this.sceneSeat(slot.player, slot.seat)] : [])),
    };
  });

  /**
   * A sound for a moment in the canvas's animation, played as it happens there. Only the
   * table on screen makes a sound: six tables at once would be a din.
   */
  onTableCue(cue: TableCue): void {
    if (!this.soundEnabled() || !this.active()) return;
    switch (cue) {
      case 'shuffle':
        this.soundService.playShuffle();
        break;
      case 'deal':
        this.soundService.playCardDeal();
        break;
      case 'flop':
        this.soundService.playFlop();
        break;
      case 'board':
        this.soundService.playCardFlip();
        break;
      case 'chips':
        this.soundService.playChips();
        break;
    }
  }

  /** The betting round, as `hand:phase`, in which a raise has been made already. */
  private raisedIn: string | null = null;

  /**
   * The sound of an action, anyone's, as the table hears of it. A raise over a raise made
   * earlier in the same betting round is a re-raise; an all-in counts as a raise there.
   */
  private playActionSound(update: GameUpdateMessage): void {
    const action = update.payload?.action?.toUpperCase();
    if (!action) return;
    const round = `${update.gameState?.handNumber}:${update.gameState?.phase}`;
    const reraise = action === 'RAISE' && this.raisedIn === round;
    if (action === 'RAISE' || action === 'ALL_IN') this.raisedIn = round;
    // Only the table on screen makes a sound: six tables at once would be a din. Events
    // caught up on after a dropped connection are long over, and a burst of them is noise.
    if (this.soundEnabled() && this.active() && !update.replayed) {
      this.soundService.playActionSound(action, reraise);
    }
  }

  private sceneSeat(player: Player, seat: number): SceneSeat {
    const hero = this.isHero(player);
    const sittingOut = !!player.sittingOut;
    const folded = player.folded && !sittingOut;
    return {
      id: player.id,
      seat,
      hero,
      cards: hero
        ? this.heroCards().map(card => (this.hideOwnCards() ? null : card))
        : this.showsHoleCards(player) ? this.cardSlots(player).map(slot => slot.card) : [],
      bet: player.betAmount ?? 0,
      shown: hero ? this.heroShown() : player.shownCards ?? 0,
      folded,
      // As the seat itself is drawn: a folded or sat-out seat faded, your own less so.
      dim: sittingOut || (folded && !hero) ? 0.45 : folded ? 0.7 : 1,
      winner: this.isWinner(player),
      // Your own cards light up whenever you won any of the pot -- a share of a split, one
      // run of two -- as everybody else's do; not only when you won the most.
      highlight: hero
        ? this.revealingWinner() && this.isWinner(player)
        : this.isWinningCard(player),
    };
  }

  // ------------------------------------------------------- shared plumbing --

  /** A response built for us alone, carrying our own cards: it replaces state outright. */
  private applyOwnView(view: Game): void {
    this.store.setGameFromPrivateView(view);
  }

  private reportFailure(err: { error?: { message?: string } }, fallback: string): void {
    this.store.setError(err?.error?.message || fallback);
  }

  // ------------------------------------------------------- table chrome --

  /** Whether the live feed is up, shown in the table's status strip. */
  readonly connectionStatus = toSignal(this.store.connectionStatus$, {
    initialValue: 'disconnected' as ConnectionStatus,
  });

  readonly tableName = computed(() =>
    (this.hosted() ? null : this.route.snapshot.queryParamMap.get('tableName')) ?? this.game()?.name ?? 'Table');

  readonly blinds = computed(() => {
    const game = this.game();
    return game ? `${game.smallBlind ?? 0} / ${game.bigBlind ?? 0}` : '—';
  });

  /** The big blind ante for this hand, or 0. Only tournament tables play antes. */
  readonly ante = computed(() => this.game()?.ante ?? 0);

  /**
   * Leaving mid-hand forfeits whatever is already in the pot, so it asks first
   * rather than acting on a single press of a button next to the felt.
   */
  readonly leaveConfirmOpen = signal(false);

  askToLeave(): void {
    if (this.handInProgress() && !this.isFolded()) {
      this.leaveConfirmOpen.set(true);
    } else {
      this.leaveTable();
    }
  }

  // ------------------------------------------------------------ table menu --

  /** Asked to stand up and not yet out of the seat: the seat going is not news then. */
  private standingUp = false;

  /** Standing up is for a seat at a cash table, and only once. */
  readonly canStandUp = computed(() => {
    const me = this.humanPlayer();
    return !!me && this.isCashTable() && !me.leaving;
  });

  /** In a hand still being played, with cards: leaving folds them. */
  readonly leavingMidHand = computed(() =>
    !!this.humanPlayer() && this.handInProgress() && !this.isGameFinished() && !this.isFolded());

  /** Stand Up asks first: the seat goes, and mid-hand the cards with it. */
  readonly standUpConfirmOpen = signal(false);

  /** Stand Up in the table menu: asks before giving up the seat. */
  askToStandUp(): void {
    if (this.canStandUp()) this.standUpConfirmOpen.set(true);
  }

  cancelStandUp(): void {
    this.standUpConfirmOpen.set(false);
  }

  confirmStandUp(): void {
    this.standUpConfirmOpen.set(false);
    this.standUp();
  }

  /**
   * Stand Up: gives up the seat but not the table, which stays open to watch until the
   * player sits down again. Mid-hand the seat is folded out at once and cleared at the next
   * deal, as leaving does; the stack goes back with the player.
   */
  standUp(): void {
    const tableId = this.currentTableId;
    const me = this.humanPlayer();
    if (!tableId || !me || !this.canStandUp()) return;
    this.standingUp = true;
    this.tableService.leaveTable(tableId, me.id).subscribe({
      next: () => this.store.loadTable(tableId),
      error: err => {
        this.standingUp = false;
        this.reportFailure(err, 'You could not stand up from this table.');
      },
    });
  }

  /**
   * Leave Game: from a seat, asks first and then gives up the seat and closes the table;
   * watching, there is nothing to give up, so the table just closes.
   */
  leaveGame(): void {
    // A seat already being given up (stood up mid-hand) is no seat to ask about.
    const me = this.humanPlayer();
    if (me && !me.leaving && this.isCashTable()) {
      this.leaveConfirmOpen.set(true);
      return;
    }
    this.leaveTable();
  }

  /**
   * Room left under the table maximum on the viewer's own stack, counting chips already
   * waiting to join it: 0 at a full stack or above, and with no seat.
   */
  readonly stackRoom = computed(() => {
    const me = this.humanPlayer();
    const bigBlind = this.game()?.bigBlind ?? 0;
    if (!me || bigBlind <= 0) return 0;
    return Math.max(0, this.tableMaxBuyIn() - me.chips - (me.pendingTopUp ?? 0));
  });

  /**
   * Add Money To Table is for a seated player whose stack is below the table maximum, and
   * nobody else: not a spectator, not a full stack (or one above it), not a seat being
   * given up.
   */
  readonly canAddMoney = computed(() => {
    const me = this.humanPlayer();
    if (!me || !this.isCashTable() || me.leaving) return false;
    return this.stackRoom() > 0;
  });

  /** The burger menu in the table bar; leaving lives there now the site header is gone. */
  readonly tableMenuOpen = signal(false);

  toggleTableMenu(): void {
    this.tableMenuOpen.update((open) => !open);
  }

  closeTableMenu(): void {
    this.tableMenuOpen.set(false);
  }

  leaveFromMenu(): void {
    this.closeTableMenu();
    this.askToLeave();
  }

  onDocumentClick(event: MouseEvent): void {
    const target = event.target as Element | null;
    if (this.tableMenuOpen() && !target?.closest('.table-menu')) {
      this.closeTableMenu();
    }
    if (this.playerMenuOpen() && !target?.closest('.player-menu')) {
      this.closePlayerMenu();
    }
    if (this.emoteTrayOpen() && !target?.closest('.emote-menu')) {
      this.emoteTrayOpen.set(false);
    }
    // A tap anywhere outside the keypad and what goes with it puts the keypad away.
    if (this.keypadOpen() && !target?.closest('.bet-entry, .raise-panel, .raise-presets, .bet-btn')) {
      this.closeKeypad();
    }
  }

  /** Escape closes whatever small popup is open. */
  closePopups(): void {
    this.closeProfile();
    this.closeTableMenu();
    this.closePlayerMenu();
    this.emoteTrayOpen.set(false);
    this.closeKeypad();
    this.chat.close();
    this.closeBuyIn();
    this.closeTopUp();
  }

  cancelLeave(): void {
    this.leaveConfirmOpen.set(false);
  }

  /** What the viewer still has committed to the pot if they walk away now. */
  readonly atRiskIfLeaving = computed(() => this.humanBet());

  /**
   * Table sound, toggled through the UI state the table's own sound calls check
   * rather than through SoundService -- the two are separate flags, and this one
   * is what actually gates the effects played from this component.
   */
  toggleSound(): void {
    this.uiState.toggleSound();
  }

  // ----------------------------------------------------------- bet sizing --
  // Presentation only. The amount lives here until the player commits it, at
  // which point it goes through the same store action the old raise dialog used.

  /** The amount in the sizing control, as a total bet rather than an increment. */
  readonly betAmount = signal(0);

  /** Floor the server will accept for a raise. */
  readonly betMin = computed(() => this.minRaiseAmount());

  /** Ceiling: everything the viewer has in front of them. */
  readonly betMax = computed(() => this.maxRaiseAmount());

  /**
   * Whether committing the sizing control raises or opens the betting.
   *
   * With no bet in front of the player this is a bet; facing one it is a raise.
   * The two are distinct actions to the server.
   */
  readonly betIsRaise = computed(() => this.currentBet() > 0);

  /** Whether the raise panel is live: it is our turn and there is room to size a raise. */
  readonly canRaise = computed(() => this.canPlayerAct() && this.heroMayRaise() && this.betMax() > this.betMin());

  /**
   * Whether the server lets the viewer bet or raise now. A player who has already acted and
   * faces only a short all-in may call or fold, but not raise: the betting is not re-opened.
   */
  readonly heroMayRaise = computed(() => this.humanPlayer()?.canRaise !== false);

  /**
   * All-In stands alone in the Bet button's place: when raising is allowed but there is no
   * room to size a raise, or when it is not allowed and the stack does not even cover the
   * call (all in for less is a call).
   */
  readonly allInOnly = computed(() => {
    if (!this.canPlayerAct() || this.humanChips() <= 0) return false;
    return this.heroMayRaise() ? this.betMax() <= this.betMin() : this.humanChips() <= this.callAmount();
  });

  /** True once the control is at or past the viewer's whole stack. */
  readonly betIsAllIn = computed(() => this.betAmount() >= this.betMax());

  /**
   * Pot-relative sizings.
   *
   * A pot-sized raise is the pot after the call, plus the call itself -- not the
   * pot as it stands, which would under-size every raise made while facing a bet.
   */
  private potRaise(fraction: number): number {
    const pot = this.potSize();
    const toCall = this.callAmount();
    const target = Math.round((pot + toCall * 2) * fraction) + toCall;
    return this.clampBet(target);
  }

  /**
   * Quick sizings, by street. Preflop is sized in big blinds, as preflop raises are;
   * after the flop, as shares of the pot. Every figure is worked out from the live blind
   * and pot and then held to the legal range, so a preset never offers a bet the server
   * would refuse.
   */
  readonly betPresets = computed(() => {
    if (this.phase() === 'PRE_FLOP') {
      const bigBlind = this.game()?.bigBlind ?? 0;
      return [
        { label: '2BB', amount: this.clampBet(bigBlind * 2) },
        { label: '2.5BB', amount: this.clampBet(bigBlind * 2.5) },
        { label: '3BB', amount: this.clampBet(bigBlind * 3) },
        { label: 'Pot', amount: this.potRaise(1) },
      ];
    }
    return [
      { label: '33%', amount: this.potRaise(1 / 3) },
      { label: '50%', amount: this.potRaise(0.5) },
      { label: '75%', amount: this.potRaise(0.75) },
      { label: 'Pot', amount: this.potRaise(1) },
    ];
  });

  private clampBet(amount: number): number {
    return Math.min(Math.max(Math.round(amount), this.betMin()), this.betMax());
  }

  setBet(amount: number | string): void {
    this.betDraft.set(null);
    this.keypadFresh = true;
    this.betAmount.set(this.clampBet(Number(amount) || 0));
  }

  /** Steps the amount by one big blind, which is how players think about sizing. */
  nudgeBet(direction: 1 | -1): void {
    this.commitDraft();
    this.keypadFresh = true;
    const step = this.game()?.bigBlind || 1;
    this.setBet(this.betAmount() + step * direction);
  }

  // ---------------------------------------------------------------- keypad --
  // The amount field opens this keypad instead of the phone's own keyboard, which
  // would cover half the table. What is typed is held as a draft and only clamped to
  // the legal range when it is committed -- clamping each keystroke would turn the "1"
  // of "150" into the minimum before the "5" arrived.

  readonly keypadKeys = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '.', '0', 'C'] as const;

  readonly keypadOpen = signal(false);

  /** What has been typed on the keypad, or null when nothing is pending. */
  readonly betDraft = signal<string | null>(null);

  /** The first key after opening replaces the amount rather than appending to it. */
  private keypadFresh = true;

  /** The figure in the amount field: the draft while typing, the amount otherwise. */
  readonly betDisplay = computed(() => {
    const draft = this.betDraft();
    if (draft === null) return String(this.betAmount());
    return draft === '' ? '0' : draft;
  });

  toggleKeypad(): void {
    if (this.keypadOpen()) {
      this.closeKeypad();
    } else if (this.canRaise()) {
      this.keypadFresh = true;
      this.keypadOpen.set(true);
    }
  }

  pressKey(key: string): void {
    let draft = this.keypadFresh ? '' : this.betDraft() ?? '';
    this.keypadFresh = false;

    if (key === 'C') {
      this.betDraft.set('');
      return;
    }
    if (key === '.') {
      if (draft.includes('.')) return;
      draft = (draft || '0') + '.';
    } else {
      // "07" is just 7.
      draft = draft === '0' ? key : draft + key;
    }

    // Two decimal places, and no more digits than any stack could need.
    const [whole, fraction = ''] = draft.split('.');
    if (fraction.length > 2 || whole.length > 9) return;
    this.betDraft.set(draft);
  }

  /**
   * Turns a typed draft into the amount, held to the legal range. Chips are whole
   * numbers at the server, so a decimal entry is rounded to the nearest chip here.
   */
  private commitDraft(): void {
    const draft = this.betDraft();
    if (draft !== null && draft !== '' && draft !== '.') {
      this.setBet(Number(draft));
    }
    this.betDraft.set(null);
  }

  closeKeypad(): void {
    if (!this.keypadOpen()) return;
    this.commitDraft();
    this.keypadOpen.set(false);
  }

  /**
   * A phone, with the keypad up: the bet is being sized. The quick amounts are where Fold
   * and Call were, and the button that asked for all this now makes the bet.
   */
  readonly raising = computed(() => this.phone() && this.keypadOpen());

  /** What the slider shows: what is being typed, as far as it goes, or the amount. */
  readonly betShown = computed(() => {
    const typed = Number(this.betDraft() ?? '');
    return typed > 0 ? this.clampBet(typed) : this.betAmount();
  });

  /** A phone's Raise: first how much, then the bet itself. */
  pressRaise(): void {
    if (this.raising()) {
      this.confirmBet();
    } else {
      this.toggleKeypad();
    }
  }

  /** The keypad goes with the turn: a draft for a decision that has passed is dropped. */
  private readonly closeKeypadOffTurn = effect(() => {
    const canRaise = this.canRaise();
    untracked(() => {
      if (!canRaise) {
        this.keypadOpen.set(false);
        this.betDraft.set(null);
      }
    });
  });

  // ------------------------------------------------------------ VPIP stars --
  // Each seat's nameplate rates how often its player puts money in voluntarily, out of
  // five stars: VPIP / 100 x 5, drawn to the fraction of a star. The figures come from
  // the statistics service by name, the same record the profile card shows.

  /** VPIP by player name: a percentage, or null when there is no meaningful figure yet. */
  private readonly vpipByName = signal<ReadonlyMap<string, number | null>>(new Map());

  /** When the figures were last fetched, so they are refreshed now and then but not every hand. */
  private vpipFetchedAt = 0;

  /** Keeps a figure for every seated name, refreshing them all every few minutes. */
  private readonly loadVpip = effect(() => {
    const names = this.sortedPlayers().map(p => p.name);
    this.handNumber();
    untracked(() => {
      const known = this.vpipByName();
      const stale = Date.now() - this.vpipFetchedAt > VPIP_REFRESH_MS;
      const wanted = stale ? names : names.filter(name => !known.has(name));
      if (wanted.length === 0) return;
      if (stale) this.vpipFetchedAt = Date.now();
      for (const name of wanted) this.fetchVpip(name);
    });
  });

  private fetchVpip(name: string): void {
    this.statistics.getPlayerStatsSummary(name)
      .pipe(catchError(() => of(null)), takeUntil(this.destroy$))
      .subscribe(stats => {
        const vpip = stats && stats.handsPlayed >= VPIP_MIN_HANDS && Number.isFinite(stats.vpip)
          ? Math.min(100, Math.max(0, stats.vpip))
          : null;
        this.vpipByName.update(map => new Map(map).set(name, vpip));
      });
  }

  /**
   * Five fills per seat, each 0 to 1, keyed by player name. A seat with no figure yet
   * reads as five empty stars rather than a rating it has not earned.
   */
  readonly starFills = computed(() => {
    const vpips = this.vpipByName();
    const fills: Record<string, number[]> = {};
    for (const player of this.sortedPlayers()) {
      const rating = ((vpips.get(player.name) ?? 0) / 100) * 5;
      fills[player.name] = [0, 1, 2, 3, 4].map(i => Math.min(1, Math.max(0, rating - i)));
    }
    return fills;
  });

  /** "VPIP 23%, 1.2 of 5 stars", or why there is no rating. */
  starLabel(player: Player): string {
    const vpip = this.vpipByName().get(player.name);
    if (vpip === null || vpip === undefined) return 'VPIP rating: not enough hands yet';
    return `VPIP ${Math.round(vpip)}%, ${((vpip / 100) * 5).toFixed(1)} of 5 stars`;
  }

  /**
   * Re-seeds the sizing control each time the action arrives.
   *
   * Without this it would still hold the amount from the previous decision, which
   * on a later street can be below the new minimum -- so the first thing a player
   * saw on their turn would be a figure the server would reject.
   */
  private readonly seedBetOnTurn = effect(() => {
    const canAct = this.canPlayerAct();
    const min = this.betMin();
    untracked(() => {
      if (canAct) {
        this.betDraft.set(null);
        this.betAmount.set(this.clampBet(min));
      }
    });
  });

  /** Commits whatever is in the sizing control as a bet, raise or all-in. */
  confirmBet(): void {
    this.closeKeypad();
    const amount = this.clampBet(this.betAmount());
    if (this.betIsRaise()) {
      this.raise(amount);
    } else {
      this.bet(amount);
    }
  }

  ngOnInit(): void {
    this.initializeGame();
    this.setupSideEffects();
  }

  ngOnDestroy(): void {
    this.clearTimers();
    if (this.awayTimer) clearInterval(this.awayTimer);
    if (this.runItTimer) clearInterval(this.runItTimer);
    if (this.chipTimer) clearTimeout(this.chipTimer);

    // Only this table's feed goes: other tables may be open alongside it, and the
    // socket is the whole app's, not this table's to close.
    if (this.currentTableId) {
      this.websocket.unsubscribeFromGame(this.currentTableId);
    }
    this.destroy$.next();
    this.destroy$.complete();
  }





  /** Set when this page was opened for a specific multiplayer table. */
  private currentTableId: string | null = null;

  private initializeGame(): void {
    // Every game is a seat at a server-side table, and the route guard guarantees the
    // id is here -- there is no local game to fall back on.
    this.currentTableId = this.tableId() ?? this.route.snapshot.queryParamMap.get('tableId');

    if (!this.currentTableId) {
      this.noTableToOpen();
      return;
    }

    this.store.setTableId(this.currentTableId);
    this.chat.start(this.currentTableId);
    this.reactions.start(this.currentTableId);
    this.store.loadTable(this.currentTableId);
    this.connectToTable(this.currentTableId);
    this.reportPresence(this.currentTableId);
    this.resyncWhileWaiting(this.currentTableId);
  }

  /**
   * Reads the table again every few seconds while no hand is being played.
   *
   * <p>Between hands is where a missed message costs the most: a player sitting alone
   * hears about the second player, and then about the deal, only from the feed, and a
   * page that missed either sat on "Waiting for players" until it was reloaded. Once a
   * hand is under way the feed carries every action and the turn clock, so the reads stop.
   */
  private resyncWhileWaiting(tableId: string): void {
    interval(WAITING_RESYNC_MS)
      .pipe(
        filter(() => !this.handInProgress() && document.visibilityState === 'visible'),
        takeUntil(this.destroy$)
      )
      .subscribe(() => this.store.loadTable(tableId));
  }

  /**
   * Tells the server, for as long as this page is open, that the seat is still being
   * watched.
   *
   * <p>A seat nobody is watching is a seat nobody is playing, and the server frees it
   * after a grace period -- which is how someone who closes the tab without pressing Leave
   * is noticed at all, since a browser that is gone sends nothing, including a goodbye.
   *
   * <p>This is the backstop for that. What normally proves the page is open is its
   * WebSocket subscription to the table, which the server watches directly: unlike a
   * timer, a socket is not slowed down or suspended when the window loses focus.
   *
   * <p>A failed beat is swallowed rather than being allowed to kill the interval: one
   * dropped request is exactly the transient the grace period exists to absorb.
   */
  private reportPresence(tableId: string): void {
    // Coming back to a throttled tab beats waiting out its next slowed-down tick.
    const tabBecameVisible$ = fromEvent(document, 'visibilitychange').pipe(
      filter(() => document.visibilityState === 'visible')
    );

    merge(interval(HEARTBEAT_MS), tabBecameVisible$)
      .pipe(
        startWith(0),
        switchMap(() => this.tableService.heartbeat(tableId).pipe(catchError(() => of(null)))),
        takeUntil(this.destroy$)
      )
      .subscribe();
  }

  /**
   * Joins the live feed for a table so the other players' actions appear as they
   * happen instead of only when this client next polls.
   */
  private connectToTable(tableId: string): void {
    this.websocket.connect();

    // Subscribe once the socket is actually up; subscribing earlier is a no-op. Anything
    // broadcast before the subscription landed -- a hand dealt while the page was still
    // connecting -- was missed, so the table is read again once it is in place.
    this.websocket.connectionStatus$
      .pipe(takeUntil(this.destroy$), filter(connected => connected))
      .subscribe(() => {
        this.websocket.subscribeToGame(tableId);
        this.store.loadTable(tableId);
        // Back after a drop: the canvas puts the table straight rather than animating
        // from where it was when the line went.
        this.resync.update(n => n + 1);
      });

    // Broadcasts went missing in between. The one that showed it is the whole table, but
    // our own view may be behind it, and the canvas should not animate the gap.
    this.websocket.resyncs$
      .pipe(takeUntil(this.destroy$), filter(id => id === tableId))
      .subscribe(() => {
        this.resync.update(n => n + 1);
        this.store.loadTable(tableId);
      });

    // The store held the connection status the table displays, but nothing ever
    // wrote to it, so it read 'disconnected' for the whole life of the page even
    // with the feed plainly working.
    this.websocket.connectionStatus$
      .pipe(takeUntil(this.destroy$))
      .subscribe(connected =>
        this.store.setConnectionStatus(connected ? 'connected' : 'disconnected')
      );

    // The shared feed: what everyone at the table can see. It carries no hole cards at
    // all, so it is merged over what we already hold rather than replacing it.
    // Messages for every open table arrive on the one socket; each table takes its own.
    const forThisTable = (update: GameUpdateMessage) => (update.tableId ?? update.gameState?.id) === tableId;

    this.websocket.gameUpdates$
      .pipe(takeUntil(this.destroy$), filter(forThisTable))
      .subscribe(update => {
        // The table itself can be removed out from under this page. Nothing here is
        // worth showing after that, and reloading would only ask for a table the server
        // no longer has, so go back to the room.
        if (update.type === 'TABLE_CLOSED') {
          this.returnToLobby('This table was removed.');
          return;
        }
        if (update.gameState?.tableStatus === 'CLOSED') {
          this.onTableClosed();
        }

        if (update.gameState) {
          this.store.setGameFromBroadcast(update.gameState);
        } else {
          this.store.loadTable(tableId);
        }
        if (update.type === 'PLAYER_ACTION') {
          this.playActionSound(update);
        }
      });

    // Our own view, which nobody else receives. This is where our two cards arrive, so
    // it is authoritative and replaces state outright.
    this.websocket.privateGameUpdates$
      .pipe(takeUntil(this.destroy$), filter(forThisTable))
      .subscribe(update => {
        if (update.gameState) {
          this.store.setGameFromPrivateView(update.gameState);
        }
      });
  }

  private setupSideEffects(): void {
    // Only a hand seen ending on this page gets the sound and the chips. Opening a table
    // whose hand is already over just shows the countdown to the next one.
    this.store.game$.pipe(
      takeUntil(this.destroy$),
      filter(game => game != null),
      map(game => game!.isFinished === true || game!.phase === 'SHOWDOWN'),
      distinctUntilChanged(),
      map((finished, index) => ({ finished, onArrival: index === 0 })),
      filter(({ finished }) => finished),
      tap(({ onArrival }) => (onArrival ? this.startNextHandCountdown() : this.handleGameEnd()))
    ).subscribe();

    // Clear the between-hands countdown the moment cards are actually in the air, rather
    // than leaving "dealing..." on screen over a hand that has already started.
    this.store.isGameFinished$.pipe(
      takeUntil(this.destroy$),
      filter(finished => !finished),
      tap(() => {
        this._nextHandIn.set(null);
        this.rabbitShown.set(false);
      })
    ).subscribe();
  }





  /** Fold asked to be confirmed, checking being free. */
  readonly foldConfirmOpen = signal(false);

  /** The Fold button: asks first when checking would cost nothing, if Settings says to. */
  requestFold(): void {
    if (this.gameSettings.confirmFoldWhenCheck() && this.canPlayerAct() && this.canCheck()) {
      this.foldConfirmOpen.set(true);
      return;
    }
    this.fold();
  }

  cancelFold(): void {
    this.foldConfirmOpen.set(false);
  }

  confirmFold(): void {
    this.foldConfirmOpen.set(false);
    this.fold();
  }

  /** Check, from the question: free, and still in the hand. */
  checkInstead(): void {
    this.foldConfirmOpen.set(false);
    this.check();
  }

  fold(): void {
    const player = this.humanPlayer();
    if (!player || !this.canPlayerAct()) return;

    this.store.playerAction({
      playerId: player.id,
      action: 'FOLD'
    });
  }

  check(): void {
    const player = this.humanPlayer();
    if (!player || !this.canPlayerAct() || !this.canCheck()) return;

    this.store.playerAction({
      playerId: player.id,
      action: 'CHECK'
    });
  }

  call(): void {
    const player = this.humanPlayer();
    if (!player || !this.canPlayerAct() || !this.canCall()) return;

    this.store.playerAction({
      playerId: player.id,
      action: 'CALL'
    });
  }

  bet(amount: number): void {
    const player = this.humanPlayer();
    if (!player || !this.canPlayerAct()) return;

    this.store.playerAction({
      playerId: player.id,
      action: 'BET',
      amount
    });
  }

  raise(amount: number): void {
    const player = this.humanPlayer();
    if (!player || !this.canPlayerAct()) return;

    const isAllIn = amount >= (player.chips + (player.betAmount ?? 0));
    this.store.playerAction({
      playerId: player.id,
      action: isAllIn ? 'ALL_IN' : 'RAISE',
      amount
    });
  }

  allIn(): void {
    const player = this.humanPlayer();
    if (!player || !this.canPlayerAct()) return;

    const totalAmount = player.chips + (player.betAmount ?? 0);
    this.store.playerAction({
      playerId: player.id,
      action: 'ALL_IN',
      amount: totalAmount
    });
  }








  /**
   * Gives up the seat and goes back to the poker room.
   *
   * <p>Tells the server before navigating. Walking away from the page on its own was not
   * enough: the seat stayed occupied, kept counting towards the two players a table needs
   * and kept being dealt in, so one real player could end up playing hand after hand
   * against somebody who had long since gone back to the lobby.
   *
   * <p>There is no "deal the next hand" button to pair with this: the table deals itself
   * on a timer, the way a real cash game does, so that one player does not decide when
   * everybody else's next hand starts.
   */
  leaveTable(): void {
    const tableId = this.currentTableId;
    const playerId = this.humanPlayer()?.id;

    this.clearTimers();
    if (tableId) {
      this.websocket.unsubscribeFromGame(tableId);
    }

    // Navigate either way. A failed request is not a reason to trap somebody at a table
    // they have asked to leave -- the server drops a silent seat on its own before long.
    if (tableId && playerId) {
      this.tableService.leaveTable(tableId, playerId)
        .pipe(catchError(() => of(null)))
        .subscribe();
    }

    if (this.hosted()) {
      this.closeTab.emit(null);
      return;
    }
    this.router.navigate(['/tables']);
  }

/** Leaves the table and returns to the lobby. */
  goToLobby(): void {
    this.leaveTable();
  }

  /**
   * Goes back to the room without giving up a seat, for when there is no longer a seat
   * to give up -- the table has been removed.
   */
  protected returnToLobby(reason: string): void {
    this.clearTimers();
    if (this.currentTableId) {
      this.websocket.unsubscribeFromGame(this.currentTableId);
    }
    this.currentTableId = null;
    this.leftTable(reason);
  }

  /** No table id to open: back to the cash room's list of tables. */
  protected noTableToOpen(): void {
    this.router.navigate(['/tables']);
  }

  /**
   * The server marked this table closed. A cash table closing says so with TABLE_CLOSED,
   * handled where it arrives; nothing more to do here.
   */
  protected onTableClosed(): void {
    // A cash table is removed with TABLE_CLOSED instead.
  }

  /** The table is gone from under this page: where the viewer goes next. */
  protected leftTable(reason: string): void {
    if (this.hosted()) {
      this.closeTab.emit(reason);
      return;
    }
    this.errorHandler.addInfo(reason);
    this.router.navigate(['/tables']);
  }

  /**
   * Whether this seat took a share of the pot just decided.
   *
   * <p>Matched on id rather than name so a split pot lights up every seat that won part
   * of it, and so two similarly named seats can never be confused for each other.
   */
  isWinner(player: Player): boolean {
    return this.isGameFinished() && this.winnerIds().includes(player.id);
  }

  /**
   * Whether this seat's badge should name an amount.
   *
   * <p>The server reports one figure for the hand, which is the whole pot only when one
   * player took it. In a split that number belongs to no single seat, so the badge says
   * what they won with and leaves the arithmetic alone.
   */
  showsWinAmount(player: Player): boolean {
    return this.isWinner(player) && this.wonAmount(player) > 0;
  }

  /**
   * What this seat won in the hand just settled, from every pot it took a share of. The
   * server records each pot's payouts, so a split pot or a side pot shows each winner's own
   * amount. Without that record, only a lone winner's amount is known.
   */
  wonAmount(player: Player): number {
    const pots = this.pots();
    if (pots.some(pot => pot.winners.length > 0)) {
      return pots.reduce((sum, pot) =>
        sum + pot.winners.filter(w => w.playerId === player.id).reduce((s, w) => s + w.amount, 0), 0);
    }
    return this.winnerIds().length === 1 && this.isWinner(player) ? this.winningAmount() : 0;
  }

  /** The main pot and side pots: as they stand, or as they were paid once settled. */
  readonly pots = computed(() => this.game()?.pots ?? []);

  /** Side pots are shown only when there are some: more than one pot. */
  readonly showsPotBreakdown = computed(() => this.pots().length > 1);

  /** A pot's label: "Main" or "Side 1", "Side 2"... */
  potLabel(index: number): string {
    return index === 0 ? 'Main' : `Side ${index}`;
  }

  /** Who could win a pot and, once it is settled, who did: for the pot's tooltip. */
  potDetail(pot: { eligiblePlayerIds: string[]; winners: { playerId: string; amount: number }[] }): string {
    const name = (id: string) => this.game()?.players?.find(p => p.id === id)?.name ?? '?';
    const eligible = pot.eligiblePlayerIds.map(name).join(', ');
    if (!pot.winners.length) return `Can be won by ${eligible}`;
    return `Won by ${pot.winners.map(w => `${name(w.playerId)} (${w.amount})`).join(', ')}; could be won by ${eligible}`;
  }

  trackByPot(index: number): number {
    return index;
  }

  // ------------------------------------------------------- blinds to come in --

  /** The viewer is seated but waiting for the big blind (new, rejoined, or owing blinds). */
  readonly waitingForBigBlind = computed(() => !!this.humanPlayer()?.waitingForBigBlind && this.isCashTable());

  /** The viewer has chosen to post and be dealt into the next hand. */
  readonly postingBlindNow = computed(() => !!this.humanPlayer()?.postBlindNow);

  /** What posting now costs: a big blind, plus a small blind if one was missed. */
  readonly postNowCost = computed(() => {
    const me = this.humanPlayer();
    const game = this.game();
    if (!me || !game) return 0;
    return (game.bigBlind ?? 0) + (me.missedSmallBlind ? game.smallBlind ?? 0 : 0);
  });

  /** Whether the seat was waiting for the big blind when last looked at. */
  private wasWaitingForBigBlind = false;

  /**
   * Wait For BB, unticked: a seat that comes in waiting for the big blind posts one at once
   * instead, to be dealt the next hand. Once each time it starts waiting, so a player who
   * then presses Wait For Big Blind is left waiting.
   */
  private readonly autoPostBlind = effect(() => {
    const waiting = this.waitingForBigBlind();
    untracked(() => {
      const started = waiting && !this.wasWaitingForBigBlind;
      this.wasWaitingForBigBlind = waiting;
      if (!started || this.gameSettings.waitForBigBlind() || this.postingBlindNow()) return;
      const tableId = this.currentTableId;
      const me = this.humanPlayer();
      if (!tableId || !me) return;
      this.tableService.postBlind(tableId, me.id, true)
        .pipe(takeUntil(this.destroy$))
        .subscribe({
          next: view => this.applyOwnView(view),
          // The Post Now button is still there to press: nothing to report.
          error: () => undefined,
        });
    });
  });

  /** Post now (true) or go back to waiting for the big blind (false). */
  setPostBlindNow(post: boolean): void {
    const tableId = this.currentTableId;
    const me = this.humanPlayer();
    if (!tableId || !me) return;
    this.tableService.postBlind(tableId, me.id, post)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: view => this.applyOwnView(view),
        error: err => this.reportFailure(err, 'Could not change how you come into the game.'),
      });
  }

  private handleGameEnd(): void {
    this.clearTimers();
    this.startNextHandCountdown();
    // After the seats have re-rendered as winners, so their positions are final.
    setTimeout(() => this.launchChipsToWinners());

    if (this.soundEnabled() && this.active()) {
      const human = this.humanPlayer();
      // Any share of the pot is a win: half of a split, one run of two, a side pot.
      if (human && this.isWinner(human)) {
        this.soundService.playWinSound();
      } else {
        this.soundService.playLoseSound();
      }
    }
  }

  /**
   * Counts down the gap the server leaves between hands.
   *
   * <p>Purely narration: the server runs the real timer and deals when it is ready. This
   * stops at zero rather than going negative, so a table whose server is configured for a
   * different gap reads as "dealing" instead of counting into nonsense.
   */
  private startNextHandCountdown(): void {
    if (this.nextHandTimer) {
      clearInterval(this.nextHandTimer);
      this.nextHandTimer = null;
    }

    this._nextHandIn.set(NEXT_HAND_SECONDS);
    this.nextHandTimer = setInterval(() => {
      const remaining = (this._nextHandIn() ?? 0) - 1;
      this._nextHandIn.set(Math.max(0, remaining));
      if (remaining <= 0 && this.nextHandTimer) {
        clearInterval(this.nextHandTimer);
        this.nextHandTimer = null;
      }
    }, 1000);
  }

  /**
   * Whether this seat's hole cards should be showing.
   *
   * The hero always sees their own. An opponent's are drawn face-up only once the server
   * has released them as a showdown winner and the reveal has begun -- the payload simply
   * does not contain anybody else's cards before that point.
   */
  isFaceUp(player: Player): boolean {
    if (this.isHero(player)) return true;
    return (player.hand?.length ?? 0) > 0;
  }

  /** The winner's revealed cards get the highlight. */
  isWinningCard(player: Player): boolean {
    return !this.isHero(player) && this.isWinner(player) && !!player.revealed;
  }

  /**
   * Whether this seat's cards are drawn at all. A folded or sat-out seat's are not,
   * unless its player chose to show them after the hand.
   */
  showsHoleCards(player: Player): boolean {
    if ((player.shownCards ?? 0) > 0 && (player.hand?.length ?? 0) > 0) return true;
    return !player.folded && !player.sittingOut;
  }

  /**
   * One entry per card this seat holds, each the card itself when the viewer may see
   * it and null for a back. A player who showed one card has just that card in `hand`,
   * and `shownCards` says which position it belongs in.
   */
  cardSlots(player: Player): CardSlot[] {
    const hand = player.hand ?? [];
    const count = Math.max(player.cardCount ?? 2, hand.length);
    const shown = player.shownCards ?? (hand.length >= count ? (1 << count) - 1 : 0);
    if (hand.length >= count) {
      return hand.map(card => ({ card }));
    }
    let next = 0;
    return Array.from({ length: count }, (_, i) =>
      ({ card: (shown & (1 << i)) !== 0 ? hand[next++] ?? null : null }));
  }





  /**
   * Re-anchors the bar to what the server just said, or clears it when nobody is on the
   * clock.
   *
   * <p>Between updates the bar is interpolated from the moment that figure arrived, so
   * it keeps moving without the client having to guess when the turn began. Measuring
   * elapsed time rather than counting ticks also means a tab the browser has throttled
   * comes back showing the real remaining time instead of however far it got.
   *
   * <p>Running out here only empties the bar. Acting as well would send a second action
   * for a turn the server has already timed out and closed -- and it would not cover the
   * case that matters most, a player whose browser is gone.
   */
  private restartTurnTimer(remainingSeconds: number | null, totalSeconds: number | null): void {
    if (this.turnTimer) {
      clearInterval(this.turnTimer);
      this.turnTimer = null;
    }

    if (remainingSeconds === null || !totalSeconds || totalSeconds <= 0) {
      this._turnProgress.set(null);
      this._turnTotal.set(null);
      return;
    }
    this._turnTotal.set(totalSeconds);

    const totalMs = totalSeconds * 1000;
    const remainingMs = Math.max(0, remainingSeconds * 1000);
    const anchoredAt = Date.now();

    const draw = () => {
      const left = Math.max(0, remainingMs - (Date.now() - anchoredAt));
      this._turnProgress.set(left / totalMs);

      if (left <= 0 && this.turnTimer) {
        clearInterval(this.turnTimer);
        this.turnTimer = null;
      }
    };

    draw();
    this.turnTimer = setInterval(draw, TURN_TICK_MS);
  }

  private clearTimers(): void {
    if (this.turnTimer) {
      clearInterval(this.turnTimer);
      this.turnTimer = null;
    }
    if (this.nextHandTimer) {
      clearInterval(this.nextHandTimer);
      this.nextHandTimer = null;
    }
    this._turnProgress.set(null);
    this._nextHandIn.set(null);
  }





  clearError(): void {
    this.store.clearError();
  }

  retryAction(): void {
    this.store.clearError();
    if (this.currentTableId) {
      this.store.loadTable(this.currentTableId);
    }
  }





  isCurrentPlayer(player: Player): boolean {
    return this.store.isPlayerTurn(player.id);
  }


  isPlayerTurn(player: Player): boolean {
    return this.isCurrentPlayer(player);
  }

  /** Whether the button is on this seat. `dealerPosition` indexes the server's seat list. */
  isDealer(player: Player): boolean {
    const game = this.game();
    const index = game?.dealerPosition;
    if (!game?.players || game.deadButton || index === undefined || index < 0) return false;
    return game.players[index]?.id === player.id;
  }

  getPlayerStatus(player: Player): string {
    return this.store.getPlayerStatus(player);
  }

  /** The tag over a seat's picture. Being all in is said where the stack was instead. */
  seatTag(player: Player): string {
    const status = this.getPlayerStatus(player);
    if (status === 'Folded') return 'Fold';
    return status === 'All-In' ? '' : status;
  }

  /** In for everything: there is no stack to show. */
  isAllInForAll(player: Player): boolean {
    return player.isAllIn && !player.folded && !player.sittingOut && (player.chips ?? 0) <= 0;
  }

  /**
   * What each player still in the hand holds, for the box under their nameplate, once the
   * hands are face up: from the moment an all-in has left nothing more to bet, card by card
   * as the board is run out, and at a showdown.
   *
   * <p>Only ever from cards this browser has been given. At a showdown the server turns over
   * the winners', so a hand that lost without being shown has no box, except its own
   * player's on their own screen.
   *
   * <p>Run twice, this is the first run's hand, and stays so while the second is dealt.
   */
  readonly handLabels = computed<ReadonlyMap<string, string>>(() => this.labelHands(this.communityCards()));

  /**
   * Run twice: what each hand comes to on the second run's board, card by card once it has
   * begun, for a second box under the first run's.
   */
  readonly secondRunHandLabels = computed<ReadonlyMap<string, string>>(() =>
    this.secondRunStarted() ? this.labelHands(this.game()?.secondBoard ?? []) : new Map<string, string>());

  /** What each face-up hand still in comes to with `board`, by player. */
  private labelHands(board: Card[]): Map<string, string> {
    const labels = new Map<string, string>();
    const contenders = this.sortedPlayers().filter(p => !p.folded && !p.sittingOut);
    if (contenders.length < 2) return labels;

    const faceUp = this.runningOut() || contenders.every(p => p.revealed);
    if (!faceUp && !this.isGameFinished()) return labels;

    for (const player of contenders) {
      const hand = player.hand ?? [];
      const whole = hand.length >= Math.max(2, player.cardCount ?? 2);
      const hidden = this.isHero(player) && this.hideOwnCards() && !player.revealed;
      const label = whole && !hidden ? labelBestHand(hand, board) : null;
      if (label) labels.set(player.id, label);
    }
    return labels;
  }

  /** A list of the one label, so a hand that improves is drawn as a new box. */
  handLabelOf(player: Player): string[] {
    const label = this.handLabels().get(player.id);
    return label ? [label] : [];
  }

  /** The same, for the second run's box under it. */
  secondRunLabelOf(player: Player): string[] {
    const label = this.secondRunHandLabels().get(player.id);
    return label ? [label] : [];
  }

  trackBySeat(index: number, slot: SeatSlot): string {
    return `${slot.seat}-${slot.player?.id ?? 'empty'}`;
  }

  trackByPlayerId(index: number, player: Player): string {
    return player.id;
  }

  trackByCardIndex(index: number): number {
    return index;
  }

  trackBySlot(index: number, slot: CardSlot): string {
    return slot.card ? `${index}-${slot.card.suit}-${slot.card.value}` : `${index}-back`;
  }

  /**
   * Identifies a card by what it is rather than by object identity.
   *
   * Each server update deserializes fresh card objects, so identity tracking rebuilt
   * every card in the DOM and replayed the deal animation whenever anyone acted. A card
   * keeps its rank and suit for the whole hand, so this keeps the node in place.
   */
  trackByCard(index: number, card: { suit: string; value: string }): string {
    return `${card.suit}-${card.value}`;
  }

  trackByCommunityCard(index: number, card: { suit: string; value: string }): string {
    return `${card.suit}-${card.value}`;
  }





  private getDefaultViewModel(): GameViewModel {
    return {
      game: null,
      currentPlayer: null,
      humanPlayer: undefined,
      isLoading: true,
      error: null,
      isHumanTurn: false,
      canCheck: false,
      canCall: false,
      callAmount: 0,
      minRaiseAmount: 20,
      maxRaiseAmount: 0,
      potSize: 0,
      phase: 'PRE_FLOP',
      phaseDisplayName: 'Pre-Flop',
      communityCards: [],
      isGameFinished: false,
      activePlayers: [],
      lastAction: null,
      canPlayerAct: false,
      dealerPosition: 0,
      winnerName: undefined,
      winningHandDescription: undefined,
      winningAmount: 0,
      winnerIds: [],
      handStrength: null,
      readyPlayerCount: 0
    };
  }
}
