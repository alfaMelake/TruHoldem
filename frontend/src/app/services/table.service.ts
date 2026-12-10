import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../environments/environment';
import { ownErrors } from '../interceptors/own-errors';
import { Game } from '../model/game';

/** Lobby-sized view of a table, mirroring the backend TableSummary DTO. */
export interface TableSummary {
  id: string;
  name: string;
  status: 'WAITING' | 'RUNNING' | 'CLOSED';
  seatedPlayers: number;
  maxSeats: number;
  openSeats: number;
  joinable: boolean;
  smallBlind: number;
  bigBlind: number;
  handNumber: number;
  currentPot: number;
  /** The average pot over the last hour's hands; absent from a server older than the field. */
  averagePot?: number;
  createdAt: string;
  playerNames: string[];
  /** PLAY (free chips) or REAL (wallet money); absent from a server older than the field. */
  moneyMode?: 'PLAY' | 'REAL';
  pendingMoneyMode?: 'PLAY' | 'REAL' | null;
  /** The buy-in range, in chips. */
  minBuyIn?: number;
  maxBuyIn?: number;
}

/**
 * A table the signed-in player is seated at, with their own place there. Mirrors the
 * backend MyTableDto: nothing about anybody else's seat but how many there are.
 */
export interface MyTable {
  id: string;
  name: string;
  status: 'WAITING' | 'RUNNING' | 'CLOSED';
  /** The tournament the table belongs to; null at a cash table. */
  tournamentId: string | null;
  smallBlind: number;
  bigBlind: number;
  ante: number;
  seatedPlayers: number;
  maxSeats: number;
  /** The player's own seat, counted from 0. */
  seatPosition: number;
  /** The player's own stack there. */
  chips: number;
  /** Sitting out, or out of chips. */
  away: boolean;
  /** A hand is being played there and the player is the one being asked to act. */
  yourTurn: boolean;
}

export interface CreateTableRequest {
  name: string;
  maxSeats: number;
  smallBlind: number;
  bigBlind: number;
}

/**
 * Taking a seat carries no name: the server labels the seat with your own account
 * username, which is also what your private card messages are addressed to.
 */
export interface JoinTableRequest {
  /** The buy-in: 40 to 100 big blinds, checked by the server. */
  startingChips: number;
  /** The seat picked, counted from 0; omitted for the first free one. */
  seatPosition?: number | null;
}

/**
 * Lobby API: list the tables that exist and sit down at one.
 *
 * These endpoints live under /v1 and require authentication - a seat is bound to the
 * signed-in user so only its owner can act on it.
 */
@Injectable({ providedIn: 'root' })
export class TableService {
  private readonly http = inject(HttpClient);
  private readonly API_URL = `${environment.apiUrl}/v1/poker/tables`;

  listTables(): Observable<TableSummary[]> {
    return this.http.get<TableSummary[]>(this.API_URL, ownErrors());
  }

  /** The tables the signed-in player holds a seat at. Watching a table is not a seat. */
  myTables(): Observable<MyTable[]> {
    return this.http.get<MyTable[]>(`${this.API_URL}/mine`, ownErrors());
  }

  /**
   * The table Quick Join would seat the player at: one with a free seat they are not at,
   * at the stakes of `nearTableId` or the nearest. Null when there is none. Nothing is
   * reserved by asking -- the seat is taken by joining.
   */
  quickJoin(nearTableId: string | null): Observable<TableSummary | null> {
    const params: Record<string, string> = nearTableId ? { near: nearTableId } : {};
    return this.http.get<TableSummary | null>(`${this.API_URL}/quick-join`, { params, ...ownErrors() });
  }

  createTable(request: CreateTableRequest): Observable<TableSummary> {
    return this.http.post<TableSummary>(this.API_URL, request);
  }

  /**
   * Removes a table from the room entirely.
   *
   * <p>Open to any signed-in player for now, so abandoned tables can be cleared out;
   * it will be narrowed to whoever created the table later.
   */
  deleteTable(tableId: string): Observable<unknown> {
    return this.http.delete(`${this.API_URL}/${tableId}`);
  }

  /**
   * Buys in and takes a seat -- the one asked for, or the first free one. Joining a
   * table mid-hand seats you for the next hand. Answers with the table as the new seat
   * sees it, hole cards and all.
   */
  joinTable(tableId: string, request: JoinTableRequest): Observable<Game> {
    return this.http.post<Game>(`${this.API_URL}/${tableId}/join`, request, ownErrors());
  }

  leaveTable(tableId: string, playerId: string): Observable<unknown> {
    return this.http.post(`${this.API_URL}/${tableId}/leave/${playerId}`, {}, ownErrors());
  }

  /**
   * Tells the server this table's page is still open.
   *
   * <p>Called on a short interval for as long as the table is on screen. A seat that
   * stops reporting is freed, which is what keeps a table from dealing hand after hand
   * to somebody who closed the tab.
   */
  heartbeat(tableId: string): Observable<unknown> {
    return this.http.post(`${this.API_URL}/${tableId}/heartbeat`, {}, ownErrors());
  }

  /** Deals the first hand. Requires at least two seated players. */
  /** Buys a busted seat back in. The server holds it for five minutes, then gives it up. */
  refill(tableId: string, playerId: string, amount: number, key?: string): Observable<Game> {
    return this.http.post<Game>(`${this.API_URL}/${tableId}/refill/${playerId}`, { amount },
      { ...ownErrors(), ...(key ? { headers: new HttpHeaders({ 'Idempotency-Key': key }) } : {}) });
  }

  /**
   * Adds chips to a stack that is not empty, up to the table's maximum. During a hand the
   * player is in, the chips join the stack when it ends. At a real-money table they are paid
   * from the wallet, and the key makes the same press sent twice add them once.
   */
  topUp(tableId: string, playerId: string, amount: number, key?: string): Observable<Game> {
    return this.http.post<Game>(`${this.API_URL}/${tableId}/top-up/${playerId}`, { amount },
      { ...ownErrors(), ...(key ? { headers: new HttpHeaders({ 'Idempotency-Key': key }) } : {}) });
  }

  /** Sits out from the next hand (`away`), or comes back. */
  sitOut(tableId: string, playerId: string, away: boolean): Observable<Game> {
    return this.http.post<Game>(`${this.API_URL}/${tableId}/sit-out/${playerId}`, { away }, ownErrors());
  }

  /**
   * Shows hole cards to the whole table, or with `shown` false hides them again, during
   * the hand or after it: bit 1 the first card, bit 2 the second.
   */
  showCards(tableId: string, playerId: string, cards: number, shown = true): Observable<Game> {
    return this.http.post<Game>(`${this.API_URL}/${tableId}/show/${playerId}`, { cards, shown }, ownErrors());
  }

  /**
   * A player waiting for the big blind: post now (a big blind, plus any small blind missed)
   * to be dealt into the next hand, or wait for the big blind.
   */
  postBlind(tableId: string, playerId: string, post: boolean): Observable<Game> {
    return this.http.post<Game>(`${this.API_URL}/${tableId}/post-blind/${playerId}`, { post }, ownErrors());
  }

  /** Answers the straddle on offer to this seat: true straddles, false declines. */
  straddle(tableId: string, playerId: string, straddle: boolean): Observable<Game> {
    return this.http.post<Game>(`${this.API_URL}/${tableId}/straddle/${playerId}`, { straddle }, ownErrors());
  }

  /** Answers the choice put to the players all in: run the board twice (true) or once. */
  runIt(tableId: string, playerId: string, twice: boolean): Observable<Game> {
    return this.http.post<Game>(`${this.API_URL}/${tableId}/run-it/${playerId}`, { twice }, ownErrors());
  }

  startHand(tableId: string): Observable<unknown> {
    return this.http.post(`${this.API_URL}/${tableId}/start`, {});
  }

  getTable(tableId: string): Observable<unknown> {
    return this.http.get(`${this.API_URL}/${tableId}`);
  }
}
