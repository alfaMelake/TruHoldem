import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../environments/environment';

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
  createdAt: string;
  playerNames: string[];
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
  startingChips: number;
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
    return this.http.get<TableSummary[]>(this.API_URL);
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

  /** Takes a free seat. Joining a table mid-hand seats you for the next hand. */
  joinTable(tableId: string, request: JoinTableRequest): Observable<unknown> {
    return this.http.post(`${this.API_URL}/${tableId}/join`, request);
  }

  leaveTable(tableId: string, playerId: string): Observable<unknown> {
    return this.http.post(`${this.API_URL}/${tableId}/leave/${playerId}`, {});
  }

  /**
   * Tells the server this table's page is still open.
   *
   * <p>Called on a short interval for as long as the table is on screen. A seat that
   * stops reporting is freed, which is what keeps a table from dealing hand after hand
   * to somebody who closed the tab.
   */
  heartbeat(tableId: string): Observable<unknown> {
    return this.http.post(`${this.API_URL}/${tableId}/heartbeat`, {});
  }

  /** Deals the first hand. Requires at least two seated players. */
  startHand(tableId: string): Observable<unknown> {
    return this.http.post(`${this.API_URL}/${tableId}/start`, {});
  }

  getTable(tableId: string): Observable<unknown> {
    return this.http.get(`${this.API_URL}/${tableId}`);
  }
}
