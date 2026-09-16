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
} from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { Subject, takeUntil, filter, tap } from 'rxjs';

import { Player } from '../model/player';
import { RaiseInputComponent } from '../raise-input/raise-input.component';
import { GameSettingsService } from '../services/game-settings.service';
import { UiStateService } from '../services/ui-state.service';
import { SoundService } from '../services/sound.service';
import { WebSocketService } from '../services/websocket.service';
import { PlayingCardComponent } from '../shared/playing-card/playing-card.component';
import { GameStore, GameViewModel } from '../store/game.store';

/**
 * How long the winning hand stays on screen before the result popup covers the table.
 */
const WINNER_REVEAL_MS = 2000;


@Component({
  selector: 'app-game-table',
  standalone: true,
  templateUrl: './game-table.component.html',
  styleUrls: ['./game-table.component.scss'],
  imports: [NgFor, NgIf, NgClass, DecimalPipe, RaiseInputComponent, PlayingCardComponent],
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

  private readonly destroy$ = new Subject<void>();

  
  
  

  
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

  
  readonly currentBet = computed(() => this.game()?.currentBet ?? 0);

  
  
  

  readonly showRaiseModal = this.uiState.showRaiseModal;
  readonly soundEnabled = this.uiState.soundEnabled;
  readonly animationsEnabled = this.uiState.animationsEnabled;

  
  
  

  /**
   * The headline on the result popup.
   *
   * Derived rather than captured once: the phase flips to SHOWDOWN in one update and the
   * winner's name can land in the next, so snapshotting it when the hand ended left the
   * popup permanently reading "Hand complete!" even though a winner was known.
   */
  readonly gameResultMessage = computed(() => {
    const winner = this.winnerName();
    if (!winner) return 'Hand complete!';

    const winningHand = this.winningHandDescription();
    return winningHand ? `${winner} wins with ${winningHand}!` : `${winner} wins!`;
  });

  
  private readonly _showModal = signal(false);
  readonly showModal = this._showModal.asReadonly();

  /**
   * True once the winning hand has been turned face-up. Stays true while the popup is
   * open so the revealed cards remain visible on the table behind it.
   */
  private readonly _revealingWinner = signal(false);
  readonly revealingWinner = this._revealingWinner.asReadonly();

  /** Seconds left on the hero's action clock, or null when it is not their turn. */
  private readonly _secondsLeft = signal<number | null>(null);
  readonly secondsLeft = this._secondsLeft.asReadonly();

  private revealTimer: ReturnType<typeof setTimeout> | null = null;
  private turnTimer: ReturnType<typeof setInterval> | null = null;

  /** Can another hand be dealt on the current stacks? */
  readonly canStartNextHand = toSignal(this.store.canStartNextHand$, { initialValue: false });

  /** Was the hand contested to the end, rather than everyone folding to the winner? */
  readonly wentToShowdown = toSignal(this.store.wentToShowdown$, { initialValue: false });

  /** Card back chosen on the Settings page. */
  readonly cardBackColor = this.gameSettings.cardBackColor;

  /** Seconds allowed per action, used to pace the draining timer bar. */
  readonly actionTimeLimit = this.gameSettings.actionTimeLimit;

  /**
   * Drives the hero's action clock.
   *
   * The clock starts whenever the hero may act and is torn down the moment they may
   * not. It is a display of the server's clock, not a replacement for it: the server
   * runs the authoritative deadline and acts for a player who has gone quiet.
   */
  private readonly turnClock = effect(() => {
    const active = this.canPlayerAct();
    untracked(() => this.restartTurnTimer(active));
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

  
  
  

  ngOnInit(): void {
    this.initializeGame();
    this.setupSideEffects();
  }

  ngOnDestroy(): void {
    this.clearTimers();

    if (this.tableId) {
      this.websocket.unsubscribeFromGame();
      this.websocket.disconnect();
    }
    this.destroy$.next();
    this.destroy$.complete();
  }

  
  
  

  /** Set when this page was opened for a specific multiplayer table. */
  private tableId: string | null = null;

  private initializeGame(): void {
    // Every game is a seat at a server-side table, and the route guard guarantees the
    // id is here -- there is no local game to fall back on.
    this.tableId = this.route.snapshot.queryParamMap.get('tableId');

    if (!this.tableId) {
      this.router.navigate(['/tables']);
      return;
    }

    this.store.setTableId(this.tableId);
    this.store.loadTable(this.tableId);
    this.connectToTable(this.tableId);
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

    // The shared feed: what everyone at the table can see. It carries no hole cards at
    // all, so it is merged over what we already hold rather than replacing it.
    this.websocket.gameUpdates$
      .pipe(takeUntil(this.destroy$))
      .subscribe(update => {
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

  
  
  

  openRaiseModal(): void {
    if (this.canPlayerAct()) {
      this.uiState.openRaiseModal();
    }
  }

  closeRaiseModal(): void {
    this.uiState.closeRaiseModal();
  }

  onRaiseConfirm(amount: number): void {
    this.raise(amount);
    this.closeRaiseModal();
  }

  
  
  

  /**
   * Gives up the seat and goes back to the poker room.
   *
   * <p>There is no "deal the next hand" button to pair with this: the table deals itself
   * on a timer, the way a real cash game does, so that one player closing a popup does
   * not decide when everybody else's next hand starts.
   */
  leaveTable(): void {
    this.endHandPresentation();
    this.websocket.unsubscribeFromGame();
    this.router.navigate(['/tables']);
  }

  /** Clears everything belonging to the hand that just finished. */
  private endHandPresentation(): void {
    this.clearTimers();
    this._showModal.set(false);
    this._revealingWinner.set(false);
  }

  // Methods required by template
  handleRaiseAction(amount: number): void {
    this.raise(amount);
  }

  openModal(): void {
    this._showModal.set(true);
  }

  closeModal(): void {
    this._showModal.set(false);
  }

  goToLobby(): void {
    this.leaveTable();
  }

  private handleGameEnd(): void {
    this.clearTimers();

    // Turn the winning hand over before covering the table. Skipped when the hero folded
    // -- they asked out of this hand and should not be made to sit through its ending --
    // and when nobody showed down, because an uncontested pot is won without showing.
    if (!this.isFolded() && this.wentToShowdown()) {
      this._revealingWinner.set(true);
      this.revealTimer = setTimeout(() => this._showModal.set(true), WINNER_REVEAL_MS);
    } else {
      this._revealingWinner.set(false);
      this._showModal.set(true);
    }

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
   * Starts or stops the hero's action clock.
   *
   * On expiry the table acts for them the way a real client does: check when the action
   * is free, fold when there is a bet to answer.
   */
  private restartTurnTimer(active: boolean): void {
    if (this.turnTimer) {
      clearInterval(this.turnTimer);
      this.turnTimer = null;
    }

    if (!active) {
      this._secondsLeft.set(null);
      return;
    }

    const limit = this.gameSettings.actionTimeLimit();
    if (!limit || limit <= 0) {
      this._secondsLeft.set(null);
      return;
    }

    this._secondsLeft.set(limit);

    this.turnTimer = setInterval(() => {
      const remaining = (this._secondsLeft() ?? 0) - 1;

      if (remaining > 0) {
        this._secondsLeft.set(remaining);
        return;
      }

      // The bar just runs out on screen. Acting here as well would send a second
      // action for a turn the server has already timed out and closed -- and it would
      // not cover the case that matters most, a player whose browser is gone.
      this._secondsLeft.set(0);
      this.restartTurnTimer(false);
    }, 1000);
  }

  private clearTimers(): void {
    if (this.revealTimer) {
      clearTimeout(this.revealTimer);
      this.revealTimer = null;
    }
    if (this.turnTimer) {
      clearInterval(this.turnTimer);
      this.turnTimer = null;
    }
    this._secondsLeft.set(null);
  }

  
  
  

  clearError(): void {
    this.store.clearError();
  }

  retryAction(): void {
    this.store.clearError();
    if (this.tableId) {
      this.store.loadTable(this.tableId);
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
      winningHandDescription: undefined
    };
  }
}
