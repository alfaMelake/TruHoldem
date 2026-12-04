import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';

import { environment } from '../../environments/environment';
import { ownErrors } from '../interceptors/own-errors';
import { HandSettlement, HandSettlementSummary } from '../model/hand-settlement';

/** What to look for among the settlement records. */
export interface SettlementFilter {
  /** One table's records; all tables' when absent. */
  gameId?: string | null;
  /** One hand at that table. */
  handNumber?: number | null;
  limit?: number;
}

/**
 * The hands' permanent settlement records, for administrators: read-only. The server checks
 * the ADMIN role on every call, and sends every seat's cards.
 */
@Injectable({ providedIn: 'root' })
export class AdminSettlementService {
  private readonly http = inject(HttpClient);
  private readonly API_URL = `${environment.apiUrl}/v1/admin/settlements`;

  /** Newest first: one table's, one hand's, or the latest everywhere. */
  list(filter: SettlementFilter = {}): Observable<HandSettlementSummary[]> {
    let params = new HttpParams().set('limit', filter.limit ?? 50);
    if (filter.gameId) params = params.set('gameId', filter.gameId);
    if (filter.gameId && filter.handNumber != null) params = params.set('handNumber', filter.handNumber);
    return this.http.get<HandSettlementSummary[]>(this.API_URL, { params, ...ownErrors() });
  }

  /** One record in full. */
  get(id: string): Observable<HandSettlement> {
    return this.http.get<HandSettlement>(`${this.API_URL}/${encodeURIComponent(id)}`, ownErrors());
  }
}
