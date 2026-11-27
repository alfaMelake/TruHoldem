import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../environments/environment';
import { ownErrors } from '../interceptors/own-errors';
import {
  CreateTournamentRequest,
  MyTournamentStatus,
  PlayerTournamentHistory,
  TournamentDetail,
  TournamentStanding,
  TournamentSummary,
} from '../model/tournament';

/**
 * The tournament API.
 *
 * Every call acts as the signed-in account: there is no player id to pass when
 * registering, rebuying or unregistering, because the server only ever lets you do
 * those for yourself. The organiser may edit, start and cancel a tournament until it
 * starts; after that, and to pause or resume it, only an administrator may (the server
 * decides, whatever this client shows).
 */
@Injectable({ providedIn: 'root' })
export class TournamentService {
  private readonly http = inject(HttpClient);
  private readonly API_URL = `${environment.apiUrl}/v1/tournaments`;

  list(status: 'all' | 'open' | 'running' | 'completed' = 'all'): Observable<TournamentSummary[]> {
    return this.http.get<TournamentSummary[]>(this.API_URL, { params: { status }, ...ownErrors() });
  }

  get(id: string): Observable<TournamentDetail> {
    return this.http.get<TournamentDetail>(`${this.API_URL}/${id}`, ownErrors());
  }

  me(id: string): Observable<MyTournamentStatus> {
    return this.http.get<MyTournamentStatus>(`${this.API_URL}/${id}/me`, ownErrors());
  }

  leaderboard(id: string): Observable<TournamentStanding[]> {
    return this.http.get<TournamentStanding[]>(`${this.API_URL}/${id}/leaderboard`, ownErrors());
  }

  /** The signed-in player's tournaments, entry by entry, with their record. */
  history(): Observable<PlayerTournamentHistory> {
    return this.http.get<PlayerTournamentHistory>(`${this.API_URL}/history/me`, ownErrors());
  }

  create(request: CreateTournamentRequest): Observable<TournamentDetail> {
    return this.http.post<TournamentDetail>(this.API_URL, request, ownErrors());
  }

  /** Changes a tournament's settings before it starts. */
  update(id: string, request: CreateTournamentRequest): Observable<TournamentDetail> {
    return this.http.put<TournamentDetail>(`${this.API_URL}/${id}`, request, ownErrors());
  }

  register(id: string): Observable<TournamentDetail> {
    return this.http.post<TournamentDetail>(`${this.API_URL}/${id}/register`, {}, ownErrors());
  }

  unregister(id: string): Observable<unknown> {
    return this.http.delete(`${this.API_URL}/${id}/register`, ownErrors());
  }

  /** A new entry after busting, while late registration is open (re-entry tournaments). */
  reenter(id: string): Observable<TournamentDetail> {
    return this.http.post<TournamentDetail>(`${this.API_URL}/${id}/reenter`, {}, ownErrors());
  }

  joinWaitlist(id: string): Observable<TournamentDetail> {
    return this.http.post<TournamentDetail>(`${this.API_URL}/${id}/waitlist`, {}, ownErrors());
  }

  leaveWaitlist(id: string): Observable<unknown> {
    return this.http.delete(`${this.API_URL}/${id}/waitlist`, ownErrors());
  }

  start(id: string): Observable<TournamentDetail> {
    return this.http.post<TournamentDetail>(`${this.API_URL}/${id}/start`, {}, ownErrors());
  }

  pause(id: string): Observable<TournamentDetail> {
    return this.http.post<TournamentDetail>(`${this.API_URL}/${id}/pause`, {}, ownErrors());
  }

  resume(id: string): Observable<TournamentDetail> {
    return this.http.post<TournamentDetail>(`${this.API_URL}/${id}/resume`, {}, ownErrors());
  }

  cancel(id: string, reason?: string | null): Observable<TournamentDetail> {
    return this.http.post<TournamentDetail>(`${this.API_URL}/${id}/cancel`, { reason: reason ?? null }, ownErrors());
  }

  rebuy(id: string): Observable<unknown> {
    return this.http.post(`${this.API_URL}/${id}/rebuy`, {}, ownErrors());
  }

  addOn(id: string): Observable<unknown> {
    return this.http.post(`${this.API_URL}/${id}/addon`, {}, ownErrors());
  }
}
