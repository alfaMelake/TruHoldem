import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../environments/environment';
import { ownErrors } from '../interceptors/own-errors';
import {
  AdminAudit,
  AdminEvent,
  AdminOverview,
  AdminTournamentDetail,
  CreateTournamentRequest,
} from '../model/tournament';

/**
 * The tournament administration API, `/v1/admin/tournaments`.
 *
 * Administrators only. The server checks the role on every call, whatever this client
 * shows, and records every change in its audit log with the administrator's name and the
 * reason given. Changes that cannot be undone, or that touch chips, entries or prizes,
 * need a reason.
 */
@Injectable({ providedIn: 'root' })
export class AdminTournamentService {
  private readonly http = inject(HttpClient);
  private readonly API_URL = `${environment.apiUrl}/v1/admin/tournaments`;

  overview(): Observable<AdminOverview> {
    return this.http.get<AdminOverview>(this.API_URL, ownErrors());
  }

  detail(id: string): Observable<AdminTournamentDetail> {
    return this.http.get<AdminTournamentDetail>(`${this.API_URL}/${id}`, ownErrors());
  }

  events(id: string, after = 0): Observable<AdminEvent[]> {
    return this.http.get<AdminEvent[]>(`${this.API_URL}/${id}/events`, { params: { after }, ...ownErrors() });
  }

  audit(limit = 200): Observable<AdminAudit[]> {
    return this.http.get<AdminAudit[]>(`${this.API_URL}/audit`, { params: { limit }, ...ownErrors() });
  }

  create(request: CreateTournamentRequest): Observable<{ id: string }> {
    return this.http.post<{ id: string }>(this.API_URL, request, ownErrors());
  }

  update(id: string, settings: CreateTournamentRequest, reason: string | null): Observable<void> {
    return this.http.put<void>(`${this.API_URL}/${id}`, { settings, reason }, ownErrors());
  }

  start(id: string): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/${id}/start`, {}, ownErrors());
  }

  pause(id: string, reason: string | null): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/${id}/pause`, { reason }, ownErrors());
  }

  resume(id: string, reason: string | null): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/${id}/resume`, { reason }, ownErrors());
  }

  cancel(id: string, reason: string): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/${id}/cancel`, { reason }, ownErrors());
  }

  addPlayer(id: string, username: string, reason: string | null): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/${id}/entries`, { username, reason }, ownErrors());
  }

  removeEntry(id: string, entryId: string, reason: string): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/${id}/entries/${entryId}`, { body: { reason }, ...ownErrors() });
  }

  disqualify(id: string, entryId: string, reason: string): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/${id}/entries/${entryId}/disqualify`, { reason }, ownErrors());
  }

  promoteWaitlisted(id: string, waitlistId: string, reason: string | null): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/${id}/waitlist/${waitlistId}/promote`, { reason }, ownErrors());
  }

  removeWaitlisted(id: string, waitlistId: string, reason: string | null): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/${id}/waitlist/${waitlistId}`, { body: { reason }, ...ownErrors() });
  }

  closeLateRegistration(id: string, reason: string): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/${id}/late-registration/close`, { reason }, ownErrors());
  }

  extendLateRegistration(id: string, throughLevel: number, reason: string): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/${id}/late-registration/extend`, { throughLevel, reason }, ownErrors());
  }

  endRebuyPeriod(id: string, reason: string): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/${id}/rebuy-period/end`, { reason }, ownErrors());
  }

  transferChips(id: string, fromEntryId: string, toEntryId: string, amount: number, reason: string): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/${id}/corrections/chip-transfer`,
      { fromEntryId, toEntryId, amount, reason }, ownErrors());
  }

  voidHand(id: string, tableId: string, reason: string): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/${id}/tables/${tableId}/void-hand`, { reason }, ownErrors());
  }

  runDirector(id: string, reason: string | null): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/${id}/director/run`, { reason }, ownErrors());
  }
}
