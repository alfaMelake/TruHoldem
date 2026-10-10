import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../environments/environment';
import {
  CreateTournamentRequest,
  MyTournamentStatus,
  TournamentDetail,
  TournamentStanding,
  TournamentSummary,
} from '../model/tournament';

/**
 * The tournament API.
 *
 * Every call acts as the signed-in account: there is no player id to pass when
 * registering, rebuying or unregistering, because the server only ever lets you do
 * those for yourself. Start, pause, resume and cancel are for the tournament's organiser.
 */
@Injectable({ providedIn: 'root' })
export class TournamentService {
  private readonly http = inject(HttpClient);
  private readonly API_URL = `${environment.apiUrl}/v1/tournaments`;

  list(status: 'all' | 'open' | 'running' | 'completed' = 'all'): Observable<TournamentSummary[]> {
    return this.http.get<TournamentSummary[]>(this.API_URL, { params: { status } });
  }

  get(id: string): Observable<TournamentDetail> {
    return this.http.get<TournamentDetail>(`${this.API_URL}/${id}`);
  }

  me(id: string): Observable<MyTournamentStatus> {
    return this.http.get<MyTournamentStatus>(`${this.API_URL}/${id}/me`);
  }

  leaderboard(id: string): Observable<TournamentStanding[]> {
    return this.http.get<TournamentStanding[]>(`${this.API_URL}/${id}/leaderboard`);
  }

  create(request: CreateTournamentRequest): Observable<TournamentDetail> {
    return this.http.post<TournamentDetail>(this.API_URL, request);
  }

  register(id: string): Observable<TournamentDetail> {
    return this.http.post<TournamentDetail>(`${this.API_URL}/${id}/register`, {});
  }

  unregister(id: string): Observable<unknown> {
    return this.http.delete(`${this.API_URL}/${id}/register`);
  }

  start(id: string): Observable<TournamentDetail> {
    return this.http.post<TournamentDetail>(`${this.API_URL}/${id}/start`, {});
  }

  pause(id: string): Observable<TournamentDetail> {
    return this.http.post<TournamentDetail>(`${this.API_URL}/${id}/pause`, {});
  }

  resume(id: string): Observable<TournamentDetail> {
    return this.http.post<TournamentDetail>(`${this.API_URL}/${id}/resume`, {});
  }

  cancel(id: string): Observable<TournamentDetail> {
    return this.http.post<TournamentDetail>(`${this.API_URL}/${id}/cancel`, {});
  }

  rebuy(id: string): Observable<unknown> {
    return this.http.post(`${this.API_URL}/${id}/rebuy`, {});
  }

  addOn(id: string): Observable<unknown> {
    return this.http.post(`${this.API_URL}/${id}/addon`, {});
  }
}
