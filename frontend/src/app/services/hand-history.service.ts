import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, BehaviorSubject, of } from 'rxjs';
import { catchError, tap } from 'rxjs/operators';
import { environment } from '../../environments/environment';
import { ownErrors } from '../interceptors/own-errors';
import { HandSettlement } from '../model/hand-settlement';

/** A hand the signed-in player was dealt, and how it came out for them. */
export interface HandSummary {
  id: string;
  gameId: string;
  handNumber: number;
  playedAt: string;
  smallBlind: number;
  bigBlind: number;
  winnerName: string;
  winningHandDescription: string;
  finalPot: number;
  /** Whether the player took any of the pot. */
  won: boolean;
  /** What they came out ahead by, or behind; null for a hand from before that was kept. */
  net: number | null;
  /**
   * Everybody who took chips, the most first: more than one when the pot was split between
   * tied hands, side pots or the two runs of a board run twice.
   */
  winners?: { playerName: string; amount: number }[];
  /** 1, or 2 when the board was run twice. */
  runoutCount?: number;
}

/** One winner's share of one pot on one run, in a hand's history. */
export interface ResultRecord {
  runNumber: number;
  /** 0 the main pot, then each side pot. */
  potIndex: number;
  playerId: string | null;
  playerName: string;
  amount: number;
  /** Null for a pot nobody else could win, which no card decided. */
  handDescription: string | null;
}

/** Hole cards are the viewer's own, or those the table was shown; null otherwise. */
export interface HandHistory {
  id: string;
  gameId: string;
  handNumber: number;
  playedAt: string;
  smallBlind: number;
  bigBlind: number;
  dealerPosition: number;
  winnerName: string;
  winningHandDescription: string;
  finalPot: number;
  players: HandHistoryPlayer[];
  actions: ActionRecord[];
  /** The board; run 1's when it was run twice. */
  board: CardRecord[];
  settlement?: string | null;
  /** 1, or 2 when the board was run twice. */
  runoutCount?: number;
  /** Run 2's whole board, shared cards first; empty when run once. */
  secondBoard?: CardRecord[];
  /** Who won what, by run and pot; empty for hands from before it was kept. */
  results?: ResultRecord[];
}

export interface HandHistoryPlayer {
  playerId: string;
  playerName: string;
  startingChips: number;
  seatPosition: number;
  holeCard1Suit: string | null;
  holeCard1Value: string | null;
  holeCard2Suit: string | null;
  holeCard2Value: string | null;
}

export interface ActionRecord {
  playerId: string;
  playerName: string;
  action: string;
  amount: number;
  phase: string;
  timestamp: string;
}

export interface CardRecord {
  suit: string;
  value: string;
}

export interface ReplayData {
  id: string;
  handNumber: number;
  smallBlind: number;
  bigBlind: number;
  dealerPosition: number;
  players: PlayerSnapshot[];
  actions: ReplayAction[];
  /** The board; run 1's when it was run twice. */
  board: string[];
  winnerName: string;
  winningHand: string;
  finalPot: number;
  /** 1, or 2 when the board was run twice. */
  runoutCount?: number;
  /** Run 2's whole board, shared cards first; empty when run once. */
  secondBoard?: string[];
  /** Who won what: each winner's share of each pot on each run. */
  results?: ReplayResult[];
}

/** One winner's share of one pot on one run. */
export interface ReplayResult {
  run: number;
  /** 0 the main pot, then each side pot. */
  pot: number;
  playerName: string;
  amount: number;
  /** Null for a pot nobody else could win, which no card decided. */
  hand: string | null;
}

export interface PlayerSnapshot {
  id: string;
  name: string;
  startingChips: number;
  seatPosition: number;
  /** Null when the table was not shown them. */
  holeCard1: string | null;
  holeCard2: string | null;
  /** Dealt cards, seen or not; a seat that sat the hand out was not. */
  dealtIn?: boolean;
  /** What they took out of the pot, as the hand ended. */
  chipsWon?: number;
}

/**
 * One thing that happened: what a player chose to do, or chips moved without their
 * choosing -- a BLIND, an ANTE, an UNCALLED bet given back.
 */
export interface ReplayAction {
  playerName: string;
  action: string;
  /** The chips it moved. */
  amount: number;
  phase: string;
  /** The player's whole bet on that street after it. */
  total?: number;
}

export interface PagedResult<T> {
  content: T[];
  totalElements: number;
  totalPages: number;
  number: number;
  size: number;
}

/** How much of the board is out on each street. */
const BOARD_CARDS: Record<string, number> = { PRE_FLOP: 0, FLOP: 3, TURN: 4, RIVER: 5 };

/** Which of the player's hands: cash games, tournaments, or both. */
export type HandScope = 'cash' | 'tournament' | 'all';

@Injectable({
  providedIn: 'root'
})
export class HandHistoryService {
  private http = inject(HttpClient);
  
  private readonly apiUrl = `${environment.apiUrl}/v1/history`;
  
  
  private currentReplaySubject = new BehaviorSubject<ReplayData | null>(null);
  public currentReplay$ = this.currentReplaySubject.asObservable();
  
  private replayIndexSubject = new BehaviorSubject<number>(0);
  public replayIndex$ = this.replayIndexSubject.asObservable();

  

  /**
   * The hands the signed-in player was dealt lately, newest first: at cash tables, at
   * tournament tables (one tournament's, given its id), or both. Cash and tournament play
   * are kept apart, as their statistics are.
   */
  getOwnHands(scope: HandScope = 'cash', tournamentId?: string | null): Observable<HandSummary[]> {
    const params: Record<string, string> = { scope };
    if (tournamentId) params['tournamentId'] = tournamentId;
    return this.http.get<HandSummary[]>(`${this.apiUrl}/mine`, { params, ...ownErrors() });
  }

  getHandHistory(historyId: string): Observable<HandHistory> {
    return this.http.get<HandHistory>(`${this.apiUrl}/${historyId}`).pipe(
      catchError(error => {
        console.error('Error fetching hand history:', error);
        throw error;
      })
    );
  }

  getGameHistory(gameId: string): Observable<HandHistory[]> {
    return this.http.get<HandHistory[]>(`${this.apiUrl}/game/${gameId}`).pipe(
      catchError(error => {
        console.error('Error fetching game history:', error);
        return of([]);
      })
    );
  }

  getGameHistoryPaged(gameId: string, page = 0, size = 20): Observable<PagedResult<HandHistory>> {
    return this.http.get<PagedResult<HandHistory>>(`${this.apiUrl}/game/${gameId}/paged`, {
      params: { page: page.toString(), size: size.toString() }
    }).pipe(
      catchError(error => {
        console.error('Error fetching paged game history:', error);
        return of({ content: [], totalElements: 0, totalPages: 0, number: 0, size });
      })
    );
  }

  getPlayerHistory(playerId: string): Observable<HandHistory[]> {
    return this.http.get<HandHistory[]>(`${this.apiUrl}/player/${playerId}`).pipe(
      catchError(() => of([]))
    );
  }

  getPlayerWins(playerName: string): Observable<HandHistory[]> {
    return this.http.get<HandHistory[]>(`${this.apiUrl}/wins/${encodeURIComponent(playerName)}`).pipe(
      catchError(() => of([]))
    );
  }

  getRecentHands(): Observable<HandHistory[]> {
    return this.http.get<HandHistory[]>(`${this.apiUrl}/recent`).pipe(
      catchError(() => of([]))
    );
  }

  getBiggestPots(): Observable<HandHistory[]> {
    return this.http.get<HandHistory[]>(`${this.apiUrl}/biggest-pots`).pipe(
      catchError(() => of([]))
    );
  }

  getHandCount(gameId: string): Observable<number> {
    return this.http.get<number>(`${this.apiUrl}/game/${gameId}/count`).pipe(
      catchError(() => of(0))
    );
  }

  

  /**
   * How a hand the player was in was settled: every pot with each share paid from it run by
   * run, refunds, and each seat's answer to running the board twice. 404 for a hand played
   * before settlements were recorded.
   */
  getSettlement(historyId: string): Observable<HandSettlement> {
    return this.http.get<HandSettlement>(`${this.apiUrl}/${historyId}/settlement`, ownErrors());
  }

  getReplayData(historyId: string): Observable<ReplayData> {
    return this.http.get<ReplayData>(`${this.apiUrl}/${historyId}/replay`, ownErrors()).pipe(
      tap(data => {
        this.currentReplaySubject.next(data);
        this.replayIndexSubject.next(0);
      }),
      catchError(error => {
        console.error('Error fetching replay data:', error);
        throw error;
      })
    );
  }

  
  startReplay(historyId: string): void {
    this.getReplayData(historyId).subscribe();
  }

  nextAction(): void {
    const replay = this.currentReplaySubject.value;
    const currentIndex = this.replayIndexSubject.value;
    
    if (replay && currentIndex < replay.actions.length) {
      this.replayIndexSubject.next(currentIndex + 1);
    }
  }

  previousAction(): void {
    const currentIndex = this.replayIndexSubject.value;
    if (currentIndex > 0) {
      this.replayIndexSubject.next(currentIndex - 1);
    }
  }

  goToAction(index: number): void {
    const replay = this.currentReplaySubject.value;
    if (replay && index >= 0 && index <= replay.actions.length) {
      this.replayIndexSubject.next(index);
    }
  }

  resetReplay(): void {
    this.replayIndexSubject.next(0);
  }

  clearReplay(): void {
    this.currentReplaySubject.next(null);
    this.replayIndexSubject.next(0);
  }

  
  getCurrentReplayState(): ReplayState | null {
    const replay = this.currentReplaySubject.value;
    const actionIndex = this.replayIndexSubject.value;
    
    if (!replay) return null;

    
    const playerStates = new Map<string, PlayerReplayState>();
    replay.players.forEach(p => {
      playerStates.set(p.name, {
        name: p.name,
        chips: p.startingChips,
        bet: 0,
        folded: p.dealtIn === false,
        cards: [p.holeCard1, p.holeCard2]
      });
    });

    
    let pot = 0;
    let currentBet = 0;
    let phase = 'PRE_FLOP';

    for (let i = 0; i < actionIndex && i < replay.actions.length; i++) {
      const action = replay.actions[i];
      const player = playerStates.get(action.playerName);

      if (!player) continue;

      if (action.phase !== phase) {
        phase = action.phase;
        currentBet = 0;
        playerStates.forEach(p => p.bet = 0);
      }

      // What is recorded is the chips each thing moved.
      const { amount } = action;
      switch (action.action.toUpperCase()) {
        case 'FOLD':
          player.folded = true;
          break;
        case 'ANTE':
          player.chips -= amount;
          pot += amount;
          break;
        case 'UNCALLED':
          player.chips += amount;
          player.bet = Math.max(0, player.bet - amount);
          pot -= amount;
          break;
        case 'BLIND':
        case 'STRADDLE':
        case 'CALL':
        case 'BET':
        case 'RAISE':
        case 'ALL_IN':
          player.chips -= amount;
          player.bet += amount;
          pot += amount;
          currentBet = Math.max(currentBet, player.bet);
          break;
      }
    }

    // The board comes out street by street as the hand is acted through. When nobody was
    // left to act the rest of it came with nothing more to say, so it is there at the end.
    const isComplete = actionIndex >= replay.actions.length;
    const board = isComplete ? replay.board : replay.board.slice(0, BOARD_CARDS[phase] ?? 0);
    // Run twice, the second run's board is there at the end, under the first's.
    const secondBoard = isComplete && (replay.runoutCount ?? 1) === 2 ? replay.secondBoard ?? [] : [];
    if (isComplete) {
      phase = Object.keys(BOARD_CARDS).find(street => BOARD_CARDS[street] === board.length) ?? phase;
      // The pot has gone to whoever won it.
      for (const p of replay.players) {
        const state = playerStates.get(p.name);
        if (state) {
          state.chips += p.chipsWon ?? 0;
          state.bet = 0;
        }
      }
    }

    return {
      players: Array.from(playerStates.values()),
      pot,
      currentBet,
      phase,
      board,
      secondBoard,
      actionIndex,
      totalActions: replay.actions.length,
      currentAction: actionIndex > 0 ? replay.actions[actionIndex - 1] : null,
      isComplete
    };
  }

  

  formatAction(action: ReplayAction): string {
    switch (action.action.toUpperCase()) {
      case 'FOLD': return `${action.playerName} folds`;
      case 'CHECK': return `${action.playerName} checks`;
      case 'CALL': return `${action.playerName} calls $${action.amount}`;
      case 'BET': return `${action.playerName} bets $${action.amount}`;
      case 'RAISE': return `${action.playerName} raises to $${action.total ?? action.amount}`;
      case 'ALL_IN': return `${action.playerName} is all in for $${action.total ?? action.amount}`;
      case 'BLIND': return `${action.playerName} posts a blind of $${action.amount}`;
      case 'STRADDLE': return `${action.playerName} straddles to $${action.total ?? action.amount}`;
      case 'ANTE': return `${action.playerName} antes $${action.amount}`;
      case 'UNCALLED': return `$${action.amount} nobody called goes back to ${action.playerName}`;
      default: return `${action.playerName} ${action.action.toLowerCase()}`;
    }
  }

  formatCard(cardString: string | null): { suit: string, value: string, symbol: string } {
    const parts = (cardString ?? '').split(' of ');
    if (parts.length !== 2) {
      return { suit: '', value: '', symbol: '?' };
    }

    const value = parts[0];
    const suit = parts[1];
    
    const suitSymbols: Record<string, string> = {
      'SPADES': '♠',
      'HEARTS': '♥',
      'DIAMONDS': '♦',
      'CLUBS': '♣'
    };

    const valueShort: Record<string, string> = {
      'ACE': 'A', 'KING': 'K', 'QUEEN': 'Q', 'JACK': 'J',
      'TEN': '10', 'NINE': '9', 'EIGHT': '8', 'SEVEN': '7',
      'SIX': '6', 'FIVE': '5', 'FOUR': '4', 'THREE': '3', 'TWO': '2'
    };

    return {
      suit: suit,
      value: value,
      symbol: (valueShort[value] || value) + (suitSymbols[suit] || '')
    };
  }

  formatPhase(phase: string): string {
    const phases: Record<string, string> = {
      'PRE_FLOP': 'Pre-Flop',
      'FLOP': 'Flop',
      'TURN': 'Turn',
      'RIVER': 'River',
      'SHOWDOWN': 'Showdown'
    };
    return phases[phase] || phase;
  }

  

  deleteGameHistory(gameId: string): Observable<void> {
    return this.http.delete<void>(`${this.apiUrl}/game/${gameId}`).pipe(
      catchError(error => {
        console.error('Error deleting game history:', error);
        throw error;
      })
    );
  }
}


export interface PlayerReplayState {
  name: string;
  chips: number;
  bet: number;
  folded: boolean;
  cards: (string | null)[];
}

export interface ReplayState {
  players: PlayerReplayState[];
  pot: number;
  currentBet: number;
  phase: string;
  /** The board as far as it is out; run 1's when it was run twice. */
  board: string[];
  /** Run 2's whole board, once the replay reaches the end of a hand run twice; empty otherwise. */
  secondBoard: string[];
  actionIndex: number;
  totalActions: number;
  currentAction: ReplayAction | null;
  isComplete: boolean;
}
