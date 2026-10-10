import { DecimalPipe, NgClass, NgFor, NgIf } from '@angular/common';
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
  input,
  output,
} from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { Subject, takeUntil, filter, tap, interval, startWith, switchMap, catchError, of, merge, fromEvent } from 'rxjs';

import { Player } from '../model/player';
import { ErrorHandlerService } from '../services/error-handler.service';
import { GameSettingsService } from '../services/game-settings.service';
import { TableService } from '../services/table.service';
import { UiStateService } from '../services/ui-state.service';
import { SoundService } from '../services/sound.service';
import { WebSocketService } from '../services/websocket.service';
import { PlayingCardComponent } from '../shared/playing-card/playing-card.component';
import { ConnectionStatus, GameStore, GameViewModel } from '../store/game.store';
import { IconComponent } from '../shared/icon/icon.component';
import { BRAND } from '../shared/brand';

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
 * The pause between hands, mirroring the server's deal delay so the table can count it
 * down. The server owns the real timer; this only narrates it, and says "dealing" rather
 * than sit on a negative number if the two ever disagree.
 */
const NEXT_HAND_SECONDS = 5;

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


@Component({
  selector: 'app-game-table',
  standalone: true,
  templateUrl: './game-table.component.html',
  styleUrls: ['./game-table.component.scss'],
  imports: [NgFor, NgIf, NgClass, DecimalPipe, PlayingCardComponent, IconComponent],
  providers: [GameStore], 
  changeDetection: ChangeDetectionStrategy.OnPush,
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

  private readonly destroy$ = new Subject<void>();

  /**
   * The table to show. When absent the table comes from the `tableId` query parameter,
   * which is how the cash game room opens a table.
   */
  readonly tableId = input<string | null>(null);

  /**
   * Embedded in a tournament page. A tournament seat cannot be given up -- chips stay in
   * play until the player is out -- so leaving goes back to the tournament instead of
   * releasing the seat, and a table closing (the player was moved, or the tournament
   * ended) is reported to the host page rather than sending the player to the cash room.
   */
  readonly tournamentMode = input(false);

  /** Tournament mode: the player asked to go back to the tournament lobby. */
  readonly exitTable = output<void>();

  /** Tournament mode: this table was closed underneath the page. */
  readonly tableClosed = output<void>();

  
  
  

  
  readonly vm = toSignal(this.store.vm$, { 
    initialValue: this.getDefaultViewModel() 
  });

  
  
  

  
  readonly game = computed(() => this.vm().game);
  readonly isLoading = computed(() => this.vm().isLoading);
  readonly error = computed(() => this.vm().error);
  readonly currentPlayer = computed(() => this.vm().currentPlayer);
  readonly humanPlayer = computed(() => this.vm().humanPlayer);
  readonly isHumanTurn = computed(() => this.vm().isHumanTurn);
  readonly canCheck = computed(() => this.vm().canCheck);
  readonly canCall = computed(() => this.vm().canCall);
  readonly callAmount = computed(() => this.vm().callAmount);
  readonly canPlayerAct = computed(() => this.vm().canPlayerAct);
  readonly potSize = computed(() => this.vm().potSize);
  readonly communityCards = computed(() => this.vm().communityCards);
  readonly phase = computed(() => this.vm().phase);
  readonly phaseDisplayName = computed(() => this.vm().phaseDisplayName);
  readonly isGameFinished = computed(() => this.vm().isGameFinished);
  readonly winnerName = computed(() => this.vm().winnerName);
  readonly winningHandDescription = computed(() => this.vm().winningHandDescription);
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

  /**
   * Seconds until the table deals again, counted down from the end of the last hand.
   *
   * <p>Null whenever no hand is pending -- one is running, or there is nobody to play
   * against. Zero means the wait is up and the deal is due any moment.
   */
  private readonly _nextHandIn = signal<number | null>(null);
  readonly nextHandIn = this._nextHandIn.asReadonly();

  private turnTimer: ReturnType<typeof setInterval> | null = null;
  private nextHandTimer: ReturnType<typeof setInterval> | null = null;

  /** Card back chosen on the Settings page. */
  readonly cardBackColor = this.gameSettings.cardBackColor;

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
    const remaining = game?.turnSecondsRemaining;
    const total = game?.turnSeconds;
    untracked(() => this.restartTurnTimer(remaining ?? null, total ?? null));
  });

  /** True once the server has told us which seat at this table is ours. */
  readonly isSeated = computed(() => !!this.vm().game?.viewerPlayerId);

  
  
  

  
  readonly sortedPlayers = computed(() => {
    const game = this.game();
    if (!game?.players) return [];

    // Sort by seat position for stable positioning
    return [...game.players].sort((a, b) =>
      (a.seatPosition ?? 0) - (b.seatPosition ?? 0)
    );
  });

  /**
   * Players in display order, rotated so the viewer is always at the bottom of the
   * table. Every real poker client does this: you look at your own seat head-on and
   * read opponents around you, rather than hunting for yourself among the seats.
   */
  readonly seatedPlayers = computed(() => {
    const players = this.sortedPlayers();
    if (players.length === 0) return [];

    const me = this.humanPlayer();
    const myIndex = me ? players.findIndex((p) => p.id === me.id) : -1;
    if (myIndex <= 0) return players;

    return [...players.slice(myIndex), ...players.slice(0, myIndex)];
  });

  /** Number of seats the felt is laid out for, used to pick a seat-ring layout. */
  readonly seatCount = computed(() => Math.max(this.seatedPlayers().length, 2));

  isHero(player: { id?: string }): boolean {
    return !!player?.id && player.id === this.humanPlayer()?.id;
  }


  readonly isFolded = computed(() => this.humanPlayer()?.folded ?? false);

  
  readonly isAllIn = computed(() => this.humanPlayer()?.isAllIn ?? false);

  
  readonly humanChips = computed(() => this.humanPlayer()?.chips ?? 0);

  
  readonly humanBet = computed(() => this.humanPlayer()?.betAmount ?? 0);

  
  readonly humanHand = computed(() => this.humanPlayer()?.hand ?? []);


  readonly placeholderCards = computed(() => {
    const count = 5 - this.communityCards().length;
    return Array.from({ length: count }, (_, i) => i);
  });

  // ------------------------------------------------------- table chrome --

  /** Whether the live feed is up, shown in the table's status strip. */
  readonly connectionStatus = toSignal(this.store.connectionStatus$, {
    initialValue: 'disconnected' as ConnectionStatus,
  });

  readonly tableName = computed(
    () => this.route.snapshot.queryParamMap.get('tableName') ?? this.game()?.name ?? 'Table'
  );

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
    if (this.tournamentMode()) {
      // Nothing to give up: the seat stays, and is blinded off if nobody comes back.
      this.exitTable.emit();
      return;
    }
    if (this.handInProgress() && !this.isFolded()) {
      this.leaveConfirmOpen.set(true);
    } else {
      this.leaveTable();
    }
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

  readonly betPresets = computed(() => [
    { label: 'Min', amount: this.clampBet(this.betMin()) },
    { label: '½ Pot', amount: this.potRaise(0.5) },
    { label: '¾ Pot', amount: this.potRaise(0.75) },
    { label: 'Pot', amount: this.potRaise(1) },
    { label: 'Max', amount: this.betMax() },
  ]);

  private clampBet(amount: number): number {
    return Math.min(Math.max(Math.round(amount), this.betMin()), this.betMax());
  }

  setBet(amount: number | string): void {
    this.betAmount.set(this.clampBet(Number(amount) || 0));
  }

  /** Steps the amount by one big blind, which is how players think about sizing. */
  nudgeBet(direction: 1 | -1): void {
    const step = this.game()?.bigBlind || 1;
    this.setBet(this.betAmount() + step * direction);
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
        this.betAmount.set(this.clampBet(min));
      }
    });
  });

  /** Commits whatever is in the sizing control as a bet, raise or all-in. */
  confirmBet(): void {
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

    if (this.currentTableId) {
      this.websocket.unsubscribeFromGame();
      // A tournament page keeps the socket for its own feed; only a cash table owns it.
      if (!this.tournamentMode()) {
        this.websocket.disconnect();
      }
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
      if (!this.tournamentMode()) {
        this.router.navigate(['/tables']);
      }
      return;
    }

    this.store.setTableId(this.currentTableId);
    this.store.loadTable(this.currentTableId);
    this.connectToTable(this.currentTableId);
    this.reportPresence(this.currentTableId);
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

    // Subscribe once the socket is actually up; subscribing earlier is a no-op.
    this.websocket.connectionStatus$
      .pipe(takeUntil(this.destroy$), filter(connected => connected))
      .subscribe(() => this.websocket.subscribeToGame(tableId));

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
    this.websocket.gameUpdates$
      .pipe(takeUntil(this.destroy$))
      .subscribe(update => {
        // The table itself can be removed out from under this page. Nothing here is
        // worth showing after that, and reloading would only ask for a table the server
        // no longer has, so go back to the room.
        if (update.type === 'TABLE_CLOSED') {
          this.returnToLobby('This table was removed.');
          return;
        }
        if (this.tournamentMode() && update.gameState?.tableStatus === 'CLOSED') {
          this.tableClosed.emit();
        }

        if (update.gameState) {
          this.store.setGameFromBroadcast(update.gameState);
        } else {
          this.store.loadTable(tableId);
        }
      });

    // Our own view, which nobody else receives. This is where our two cards arrive, so
    // it is authoritative and replaces state outright.
    this.websocket.privateGameUpdates$
      .pipe(takeUntil(this.destroy$))
      .subscribe(update => {
        if (update.gameState) {
          this.store.setGameFromPrivateView(update.gameState);
        }
      });
  }

  private setupSideEffects(): void {

    this.store.lastAction$.pipe(
      takeUntil(this.destroy$),
      filter(action => action !== null),
      tap(action => {
        if (this.soundEnabled() && action) {
          this.soundService.playActionSound(action.type);
        }
      })
    ).subscribe();

    
    this.store.isGameFinished$.pipe(
      takeUntil(this.destroy$),
      filter(finished => finished),
      tap(() => this.handleGameEnd())
    ).subscribe();

    // Clear the between-hands countdown the moment cards are actually in the air, rather
    // than leaving "dealing..." on screen over a hand that has already started.
    this.store.isGameFinished$.pipe(
      takeUntil(this.destroy$),
      filter(finished => !finished),
      tap(() => this._nextHandIn.set(null))
    ).subscribe();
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
    this.websocket.unsubscribeFromGame();

    // Navigate either way. A failed request is not a reason to trap somebody at a table
    // they have asked to leave -- the server drops a silent seat on its own before long.
    if (tableId && playerId) {
      this.tableService.leaveTable(tableId, playerId)
        .pipe(catchError(() => of(null)))
        .subscribe();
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
  private returnToLobby(reason: string): void {
    this.clearTimers();
    this.websocket.unsubscribeFromGame();
    this.currentTableId = null;
    if (this.tournamentMode()) {
      this.tableClosed.emit();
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
    return this.isWinner(player) && this.winnerIds().length === 1 && this.winningAmount() > 0;
  }

  private handleGameEnd(): void {
    this.clearTimers();
    this.startNextHandCountdown();

    if (this.soundEnabled()) {
      const human = this.humanPlayer();
      if (human && this.winnerName() === human.name) {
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
    return this.revealingWinner() && !!player.revealed && (player.hand?.length ?? 0) > 0;
  }

  /** The winner's revealed cards get the highlight. */
  isWinningCard(player: Player): boolean {
    return !this.isHero(player) && this.revealingWinner() && !!player.revealed;
  }

  /**
   * One entry per card this seat holds, so face-down backs can be drawn for a hand the
   * client was never sent. Falls back to two for a server that has not been updated.
   */
  hiddenCardSlots(player: Player): number[] {
    const count = player.cardCount ?? 2;
    return Array.from({ length: count }, (_, i) => i);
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
      return;
    }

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

  isDealer(seatPosition: number): boolean {
    return this.store.isDealer(seatPosition);
  }

  getPlayerStatus(player: Player): string {
    return this.store.getPlayerStatus(player);
  }

  trackByPlayerId(index: number, player: Player): string {
    return player.id;
  }

  trackByCardIndex(index: number): number {
    return index;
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
