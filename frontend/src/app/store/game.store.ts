import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { ComponentStore } from '@ngrx/component-store';
import { tapResponse } from '@ngrx/operators';
import { Observable, EMPTY } from 'rxjs';
import {
  switchMap,
  tap,
  withLatestFrom,
  exhaustMap,
  map
} from 'rxjs/operators';
import { environment } from '../../environments/environment';
import { ownErrors } from '../interceptors/own-errors';
import { describeHttpError } from '../shared/http-error';
import { Game } from '../model/game';
import { Player } from '../model/player';
import { Card } from '../model/card';
import { describeBestHand } from '../model/hand-strength';






export interface PlayerActionRecord {
  type: PlayerActionType;
  playerId: string;
  playerName: string;
  amount?: number;
  timestamp: number;
}

/** A fresh id for one action, so a resent copy of it is recognised as the same action. */
function newActionId(): string {
  const c = globalThis.crypto;
  if (c && typeof c.randomUUID === 'function') return c.randomUUID();
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 12)}`;
}

export type PlayerActionType = 'FOLD' | 'CHECK' | 'CALL' | 'BET' | 'RAISE' | 'ALL_IN';


export interface GameResult {
  message: string;
  winnerName?: string;
  winningHand?: string;
}


export type ConnectionStatus = 'connected' | 'disconnected' | 'reconnecting';


export interface GameStoreState {
  game: Game | null;
  gameHistory: Game[];
  isLoading: boolean;
  error: string | null;
  lastAction: PlayerActionRecord | null;
  connectionStatus: ConnectionStatus;
  actionInProgress: boolean;
  /**
   * Which table this page was opened for. Every game is a table, so this is set for
   * the whole life of the page and actions are addressed to it.
   */
  tableId: string | null;
  /**
   * Which seat is ours, as told by the server. A client must never infer this from the
   * player list: at a table of real players every browser would pick the same seat.
   */
  myPlayerId: string | null;
  /**
   * When a state last arrived over the WebSocket (ms since epoch). An HTTP read sent
   * before then may describe the table as it was before that push, and is dropped.
   */
  lastPushAt: number;
}


export interface GameViewModel {
  game: Game | null;
  currentPlayer: Player | null;
  humanPlayer: Player | undefined;
  isLoading: boolean;
  error: string | null;
  isHumanTurn: boolean;
  canCheck: boolean;
  canCall: boolean;
  callAmount: number;
  minRaiseAmount: number;
  maxRaiseAmount: number;
  potSize: number;
  phase: string;
  phaseDisplayName: string;
  communityCards: Card[];
  isGameFinished: boolean;
  activePlayers: Player[];
  lastAction: PlayerActionRecord | null;
  canPlayerAct: boolean;
  dealerPosition: number;
  winnerName: string | undefined;
  winningHandDescription: string | undefined;
  winningAmount: number;
  winnerIds: string[];
  /** What the viewer is currently holding, e.g. "Two Pair, Kings and Fives". */
  handStrength: string | null;
  /** How many seated players could actually be dealt into a hand right now. */
  readyPlayerCount: number;
}





/** How many tables read lately the store keeps; see {@link GameStore.addToHistory}. */
const MAX_HISTORY = 50;

const initialState: GameStoreState = {
  game: null,
  gameHistory: [],
  isLoading: false,
  error: null,
  lastAction: null,
  connectionStatus: 'disconnected',
  actionInProgress: false,
  tableId: null,
  myPlayerId: null,
  lastPushAt: 0
};

/**
 * A hand is dealt and still being bet: the only time anybody can be on the clock. Not
 * while the table waits for players or between hands, and not while a finished hand's
 * result is up.
 */
function handBeingPlayed(game: Game): boolean {
  return game.tableStatus === 'RUNNING' && !game.isFinished && game.phase !== 'SHOWDOWN';
}






@Injectable()
export class GameStore extends ComponentStore<GameStoreState> {
  private readonly http = inject(HttpClient);
  private readonly apiUrl = `${environment.apiUrl}/poker`;

  constructor() {
    super(initialState);
  }

  
  
  

  
  readonly game$ = this.select(state => state.game);

  
  readonly isLoading$ = this.select(state => state.isLoading);

  
  readonly error$ = this.select(state => state.error);

  
  readonly lastAction$ = this.select(state => state.lastAction);

  
  readonly connectionStatus$ = this.select(state => state.connectionStatus);

  
  readonly gameHistory$ = this.select(state => state.gameHistory);

  
  readonly actionInProgress$ = this.select(state => state.actionInProgress);

  readonly tableId$ = this.select(state => state.tableId);

  readonly myPlayerId$ = this.select(state => state.myPlayerId);

  
  
  

  
  readonly players$ = this.select(
    this.game$,
    game => game?.players ?? []
  );

  
  /**
   * The seat on the clock, or null when nobody is: always so unless a hand is being played.
   *
   * <p>`currentPlayerIndex` is not cleared between hands -- it still points at whoever
   * acted last, or at the first seat at a table that has never dealt -- so read on its own
   * it put that seat on the clock at a table that was only waiting, and gave it live
   * action buttons for a hand nobody had been dealt.
   */
  readonly currentPlayer$ = this.select(
    this.game$,
    game => {
      if (!game || !handBeingPlayed(game)) {
        return null;
      }
      if (game.currentPlayerIndex === undefined || game.currentPlayerIndex === null) {
        return null;
      }
      if (game.currentPlayerIndex < 0 || game.currentPlayerIndex >= game.players.length) {
        return null;
      }
      return game.players[game.currentPlayerIndex] ?? null;
    }
  );

  
  /**
   * The seat this browser controls.
   *
   * Always the id the server assigned us, never a guess from the player list: at a table
   * of real players every browser would guess the same seat.
   */
  readonly humanPlayer$ = this.select(
    this.game$,
    this.myPlayerId$,
    (game, myPlayerId) => {
      if (!game?.players?.length) return undefined;

      if (myPlayerId) {
        return game.players.find(p => p.id === myPlayerId);
      }

      // No named seat means we are watching rather than playing. There is deliberately
      // no fallback: guessing a seat would show a spectator somebody else's cards and
      // action buttons, and every action they took would be rejected by the server.
      return undefined;
    }
  );

  
  readonly isHumanTurn$ = this.select(
    this.currentPlayer$,
    this.humanPlayer$,
    (currentPlayer, humanPlayer) => {
      const result = currentPlayer && humanPlayer && currentPlayer.id === humanPlayer.id;
      console.log('[GameStore] isHumanTurn check:', {
        currentPlayerExists: !!currentPlayer,
        currentPlayerId: currentPlayer?.id,
        currentPlayerName: currentPlayer?.name,
        humanPlayerExists: !!humanPlayer,
        humanPlayerId: humanPlayer?.id,
        humanPlayerName: humanPlayer?.name,
        idsMatch: currentPlayer?.id === humanPlayer?.id,
        result: !!result
      });
      if (!currentPlayer || !humanPlayer) return false;
      return currentPlayer.id === humanPlayer.id;
    }
  );

  
  readonly potSize$ = this.select(
    this.game$,
    game => game?.currentPot ?? 0
  );

  
  readonly phase$ = this.select(
    this.game$,
    game => game?.phase ?? 'PRE_FLOP'
  );

  
  readonly phaseDisplayName$ = this.select(
    this.phase$,
    phase => {
      const phases: Record<string, string> = {
        'PRE_FLOP': 'Pre-Flop',
        'FLOP': 'Flop',
        'TURN': 'Turn',
        'RIVER': 'River',
        'SHOWDOWN': 'Showdown'
      };
      return phases[phase] || phase;
    }
  );

  
  readonly communityCards$ = this.select(
    this.game$,
    game => game?.communityCards ?? []
  );

  
  readonly currentBet$ = this.select(
    this.game$,
    game => game?.currentBet ?? 0
  );

  
  readonly canCheck$ = this.select(
    this.humanPlayer$,
    this.currentBet$,
    this.game$,
    (humanPlayer, currentBet, game) => {
      // Safety: require game to exist
      if (!humanPlayer || !game) return false;
      const playerBet = humanPlayer.betAmount ?? 0;
      const canCheck = playerBet >= currentBet;
      console.log('[GameStore] canCheck:', { playerBet, currentBet, canCheck });
      return canCheck;
    }
  );

  
  readonly callAmount$ = this.select(
    this.humanPlayer$,
    this.currentBet$,
    (humanPlayer, currentBet) => {
      if (!humanPlayer) return 0;
      return Math.max(0, currentBet - (humanPlayer.betAmount ?? 0));
    }
  );

  
  readonly canCall$ = this.select(
    this.callAmount$,
    this.humanPlayer$,
    (callAmount, humanPlayer) => {
      if (!humanPlayer || callAmount <= 0) return false;
      return (humanPlayer.chips ?? 0) >= callAmount;
    }
  );

  
  readonly minRaiseAmount$ = this.select(
    this.game$,
    this.currentBet$,
    (game, currentBet) => {
      if (!game) return environment.defaultBigBlind * 2;
      // The server's own figure: it knows the last full raise, and that an all-in for less
      // than the big blind still leaves the next raise a full big blind on top of it.
      if (game.minRaiseTo !== undefined && game.minRaiseTo !== null) return game.minRaiseTo;
      const minRaise = game.minRaiseAmount ?? game.bigBlind ?? environment.defaultBigBlind;
      return currentBet + minRaise;
    }
  );

  
  readonly maxRaiseAmount$ = this.select(
    this.humanPlayer$,
    humanPlayer => (humanPlayer?.chips ?? 0) + (humanPlayer?.betAmount ?? 0)
  );

  
  readonly isGameFinished$ = this.select(
    this.game$,
    this.phase$,
    (game, phase) => {
      return game?.isFinished === true || phase === 'SHOWDOWN';
    }
  );

  
  readonly activePlayers$ = this.select(
    this.players$,
    players => players.filter(p => !p.folded)
  );

  
  readonly activePlayerCount$ = this.select(
    this.activePlayers$,
    players => players.length
  );

  
  readonly canPlayerAct$ = this.select(
    this.isHumanTurn$,
    this.humanPlayer$,
    this.isGameFinished$,
    this.actionInProgress$,
    (isHumanTurn, humanPlayer, isGameFinished, actionInProgress) => {
      // Not our turn, not our seat, hand over, or an action already in flight.
      if (!isHumanTurn || !humanPlayer || isGameFinished || actionInProgress) {
        return false;
      }
      return !humanPlayer.folded && !humanPlayer.isAllIn;
    }
  );

  
  readonly dealerPosition$ = this.select(
    this.game$,
    game => game?.dealerPosition ?? 0
  );

  
  readonly winnerName$ = this.select(
    this.game$,
    game => game?.winnerName
  );

  
  readonly winningHandDescription$ = this.select(
    this.game$,
    game => game?.winningHandDescription
  );

  /** What the finished hand paid its winner. */
  readonly winningAmount$ = this.select(
    this.game$,
    game => game?.winningAmount ?? 0
  );

  /** Every seat that took a share of the pot, including split pots. */
  readonly winnerIds$ = this.select(
    this.game$,
    game => game?.winnerIds ?? []
  );

  /**
   * The best hand the viewer currently holds, named in full.
   *
   * <p>Worked out in the browser rather than asked of the server, because the server
   * deliberately does not narrate anyone's hand while it is being played -- that is the
   * point of hiding hole cards. Our own two cards and the board are already here, and
   * they are all this needs.
   */
  readonly handStrength$ = this.select(
    this.humanPlayer$,
    this.communityCards$,
    (humanPlayer, communityCards) => {
      if (!humanPlayer || !humanPlayer.hand?.length) return null;
      // Nothing to say for a hand that is not being played: someone who has folded is
      // out of the pot, and someone sitting out was never dealt in. Naming what they
      // hold would read as though it still counted for something.
      if (humanPlayer.folded || humanPlayer.sittingOut) return null;
      return describeBestHand(humanPlayer.hand, communityCards);
    }
  );

  /**
   * How many players the table could deal a hand to.
   *
   * <p>Seats on the way out and busted stacks are not players: a table with one of each
   * left has nobody to play against, and the server will not deal it a hand. The table
   * says so rather than looking like it has stalled.
   */
  readonly readyPlayerCount$ = this.select(
    this.players$,
    players => players.filter(p => !p.leaving && !p.away && (p.chips ?? 0) > 0).length
  );

  
  
  
  

  
  readonly vm$: Observable<GameViewModel> = this.select(
    this.game$,
    this.currentPlayer$,
    this.humanPlayer$,
    this.isLoading$,
    this.error$,
    this.isHumanTurn$,
    this.canCheck$,
    this.canCall$,
    this.callAmount$,
    this.minRaiseAmount$,
    this.maxRaiseAmount$,
    this.potSize$,
    this.phase$,
    this.phaseDisplayName$,
    this.communityCards$,
    this.isGameFinished$,
    this.activePlayers$,
    this.lastAction$,
    this.canPlayerAct$,
    this.dealerPosition$,
    this.winnerName$,
    this.winningHandDescription$,
    this.winningAmount$,
    this.winnerIds$,
    this.handStrength$,
    this.readyPlayerCount$,
    (
      game, currentPlayer, humanPlayer, isLoading, error,
      isHumanTurn, canCheck, canCall, callAmount, minRaiseAmount, maxRaiseAmount,
      potSize, phase, phaseDisplayName, communityCards, isGameFinished,
      activePlayers, lastAction, canPlayerAct,
      dealerPosition, winnerName, winningHandDescription,
      winningAmount, winnerIds, handStrength, readyPlayerCount
    ): GameViewModel => ({
      game,
      currentPlayer,
      humanPlayer,
      isLoading,
      error,
      isHumanTurn,
      canCheck,
      canCall,
      callAmount,
      minRaiseAmount,
      maxRaiseAmount,
      potSize,
      phase,
      phaseDisplayName,
      communityCards,
      isGameFinished,
      activePlayers,
      lastAction,
      canPlayerAct,
      dealerPosition,
      winnerName,
      winningHandDescription,
      winningAmount,
      winnerIds,
      handStrength,
      readyPlayerCount
    }),
    { debounce: true }
  );

  
  
  

  
  readonly setGame = this.updater((state, game: Game | null) => ({
    ...state,
    game,
    // Only a per-request payload names our seat; the shared broadcast cannot, so an
    // absent id leaves whatever we were already told in place.
    myPlayerId: game?.viewerPlayerId ?? state.myPlayerId,
    error: null,
    isLoading: false
  }));

  readonly setTableId = this.updater((state, tableId: string | null) => ({
    ...state,
    tableId
  }));

  /**
   * Applies a state pushed over the table's shared WebSocket topic.
   *
   * That topic has many subscribers and so carries no private hands: every seat arrives
   * with an empty `hand`. Applying it verbatim would blank out your own hole cards on
   * every opponent action, so within a hand the cards already held are carried across --
   * they cannot change until the hand does.
   *
   * A new hand number means the cards we hold are last hand's, so they are dropped rather
   * than carried into a hand they do not belong to. The replacements arrive moments later
   * on the private queue, which is the only channel that ever carries them; see
   * {@link setGameFromPrivateView}.
   */
  readonly setGameFromBroadcast = this.updater((state, incoming: Game | null) => {
    const previous = state.game;

    const lastPushAt = Date.now();
    if (!incoming || !previous || incoming.handNumber !== previous.handNumber) {
      return { ...state, game: incoming, error: null, isLoading: false, lastPushAt };
    }

    // Same reasoning as the per-player spread below: `Game` is a class, but what the
    // store holds is always deserialized JSON without its methods.
    const merged = {
      ...incoming,
      players: incoming.players.map(player => {
        // Cards cannot change within a hand, so whichever copy holds more of them wins.
        // That covers our own seat, which the broadcast sends empty -- or holding just
        // the one card we chose to show -- while we already hold both.
        const known = previous.players.find(p => p.id === player.id);
        // Players arrive as deserialized JSON, so `Player`'s methods are never present
        // at runtime and spreading loses nothing the store relies on.
        return known && (known.hand?.length ?? 0) > (player.hand?.length ?? 0)
          ? ({ ...player, hand: known.hand } as Player)
          : player;
      })
    } as Game;

    return { ...state, game: merged, error: null, isLoading: false, lastPushAt };
  });

  /**
   * Applies the private view the server sends to this player alone.
   *
   * <p>This is the only inbound message that carries our own hole cards, so it replaces
   * state outright rather than merging: it is by definition more complete than anything
   * already held. It arrives on `/user/queue/game/{id}`, which has exactly one recipient.
   */
  readonly setGameFromPrivateView = this.updater((state, incoming: Game | null) => {
    if (!incoming) {
      return state;
    }
    return {
      ...state,
      game: incoming,
      // A private view names our seat. Taking one is the moment that matters: a spectator
      // who has just bought in is seated from this answer, not from the next reload.
      myPlayerId: incoming.viewerPlayerId ?? state.myPlayerId,
      error: null,
      isLoading: false,
      lastPushAt: Date.now(),
    };
  });

  /**
   * Applies a state read over HTTP, unless the feed has pushed one since the read was
   * sent. A read and a push race whenever two players act close together: the read can
   * land after the push of the other player's action and put the table back to before
   * it, leaving the turn on a player who has already acted. The push is at least as
   * fresh, and the private queue has already brought our own cards.
   */
  private applyRead(game: Game, sentAt: number): void {
    if (this.get().lastPushAt > sentAt) {
      this.setLoading(false);
      return;
    }
    this.setGame(game);
    this.addToHistory(game);
  }

  
  readonly setLoading = this.updater((state, isLoading: boolean) => ({
    ...state,
    isLoading
  }));

  
  readonly setError = this.updater((state, error: string | null) => ({
    ...state,
    error,
    isLoading: false
  }));

  
  readonly clearError = this.updater(state => ({
    ...state,
    error: null
  }));

  
  readonly recordAction = this.updater((state, action: PlayerActionRecord) => ({
    ...state,
    lastAction: action
  }));

  
  readonly clearLastAction = this.updater(state => ({
    ...state,
    lastAction: null
  }));

  
  readonly setConnectionStatus = this.updater((state, connectionStatus: ConnectionStatus) => ({
    ...state,
    connectionStatus
  }));

  
  readonly setActionInProgress = this.updater((state, actionInProgress: boolean) => ({
    ...state,
    actionInProgress
  }));

  /**
   * Keeps the tables read lately. Bounded: a table waiting for players is read every few
   * seconds, and a page left open would otherwise hold every one of those reads for good.
   */
  readonly addToHistory = this.updater((state, game: Game) => ({
    ...state,
    gameHistory: [...state.gameHistory, game].slice(-MAX_HISTORY)
  }));

  
  readonly clearHistory = this.updater(state => ({
    ...state,
    gameHistory: []
  }));

  
  readonly reset = this.updater(() => initialState);

  
  
  

  
  
  /**
   * Loads one table by id, as the signed-in caller is allowed to see it -- which is
   * the one response that carries our own hole cards.
   */
  readonly loadTable = this.effect<string>(tableId$ =>
    tableId$.pipe(
      // Only the first load covers the table. A refresh mid-game -- after an action, or a
      // feed message that carried no state -- happens underneath the table already drawn.
      tap(() => {
        if (!this.get().game) this.setLoading(true);
      }),
      switchMap(tableId => {
        const sentAt = Date.now();
        return this.http.get<Game>(`${environment.apiUrl}/v1/poker/tables/${tableId}`, ownErrors()).pipe(
          tapResponse(
            game => this.applyRead(game, sentAt),
            (error: HttpErrorResponse) => this.handleError(error)
          )
        );
      })
    )
  );

  
  readonly playerAction = this.effect<{
    playerId: string;
    action: PlayerActionType;
    amount?: number;
  }>(action$ =>
    action$.pipe(
      tap(() => this.setActionInProgress(true)),
      withLatestFrom(this.players$, this.tableId$, this.game$),
      exhaustMap(([{ playerId, action, amount }, players, tableId, game]) => {
        const player = players.find(p => p.id === playerId);
        const playerName = player?.name ?? 'Unknown';

        const record = () => this.recordAction({
          type: action, playerId, playerName, amount, timestamp: Date.now()
        });

        // At a multiplayer table the action has to name the table's game. The legacy
        // endpoints below act on one global game held in a field on the controller, so
        // sending a table's actions there either moved the wrong game or failed outright
        // -- which is why nobody could act at a table.
        if (tableId) {
          return this.http.post<Game>(
            `${environment.apiUrl}/v1/poker/game/${tableId}/player/${playerId}/action`,
            {
              playerId,
              action,
              amount: amount ?? 0,
              // Applied once however often it is sent, and only to the table as it was seen:
              // a double click or a resend is not a second action, and an action chosen
              // against a table that has since moved on is refused rather than misapplied.
              actionId: newActionId(),
              expectedSequence: game?.actionSequence,
            },
            ownErrors()
          ).pipe(
            tap(record),
            // Re-read through the table endpoint: the action's response is a view built
            // for this caller, but going back through loadTable keeps one code path for
            // how a table's state arrives.
            switchMap(() => {
              const sentAt = Date.now();
              return this.http.get<Game>(`${environment.apiUrl}/v1/poker/tables/${tableId}`, ownErrors())
                .pipe(map(game => ({ game, sentAt })));
            }),
            tapResponse(
              ({ game, sentAt }) => {
                this.applyRead(game, sentAt);
                this.setActionInProgress(false);
              },
              (error: HttpErrorResponse) => {
                this.handleError(error);
                this.setActionInProgress(false);
              }
            )
          );
        }

        // A seat that is not ours cannot be acted on, and there is no table-less
        // game to fall back to.
        return EMPTY;
      })
    )
  );

  
  
  
  

  
  getPlayerById(playerId: string): Player | undefined {
    return this.get(state => state.game?.players.find(p => p.id === playerId));
  }

  
  isPlayerTurn(playerId: string): boolean {
    const state = this.get();
    if (!state.game || !handBeingPlayed(state.game) || state.game.currentPlayerIndex === undefined) {
      return false;
    }
    const currentPlayer = state.game.players[state.game.currentPlayerIndex];
    return currentPlayer?.id === playerId;
  }

  
  isDealer(seatPosition: number): boolean {
    return this.get(state => state.game?.dealerPosition === seatPosition);
  }

  
  getPlayerStatus(player: Player): string {
    // Checked before `folded`, which the engine also sets on a player who is merely
    // sitting out, so they would otherwise read as having folded a hand never dealt.
    if (player.sittingOut) return player.away ? 'Sitting out' : 'Waiting';
    if (player.folded) return 'Folded';
    if (player.isAllIn) return 'All-In';
    if ((player.chips ?? 0) <= 0) return 'Out';
    return '';
  }

  
  
  

  
  
  private inferActionType(player: Player): PlayerActionType {
    if (player.folded) return 'FOLD';
    if (player.isAllIn) return 'ALL_IN';
    if ((player.betAmount ?? 0) > 0) return 'BET';
    return 'CHECK';
  }

  
  private handleError(error: HttpErrorResponse): void {
    const errorMessage = describeHttpError(error);

    this.setError(errorMessage);
    this.logDebug('API Error', { error, errorMessage });
  }

  
  private logDebug(message: string, data?: unknown): void {
    if (environment.logApiCalls) {
      console.log(`[GameStore] ${message}`, data);
    }
  }
}
