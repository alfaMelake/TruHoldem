import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams, HttpResponse } from '@angular/common/http';
import { Observable, map } from 'rxjs';

import { environment } from '../../environments/environment';
import { ownErrors } from '../interceptors/own-errors';
import {
  CashOverview,
  CashPlayerDetail,
  CashPlayerRow,
  CashReport,
  CashRevenue,
  CashTableRow,
  CashTableSettings,
  HandAction,
  LiveTable,
  RakeRuleChange,
  RakeRuleView,
  RakeRules,
  ReportPeriod,
} from '../model/admin-cash';

/** A file the server sent to be saved, with the name it gave it. */
export interface DownloadedFile {
  blob: Blob;
  fileName: string;
}

function range(from?: string | null, to?: string | null, extra: Record<string, string> = {}): HttpParams {
  let p = new HttpParams({ fromObject: extra });
  if (from) p = p.set('from', from);
  if (to) p = p.set('to', to);
  return p;
}

/** The file name in a Content-Disposition header, or the one given. */
export function fileNameOf(response: HttpResponse<Blob>, otherwise: string): string {
  const header = response.headers.get('Content-Disposition') ?? '';
  const quoted = /filename="([^"]+)"/i.exec(header);
  if (quoted) return quoted[1];
  const bare = /filename=([^;]+)/i.exec(header);
  return bare ? bare[1].trim() : otherwise;
}

/**
 * Cash games for administrators: the overview, tables, the live monitor, players, revenue,
 * reports and rake rules. Administrators only: the server checks the ADMIN role on every call.
 * Every change carries a reason, which the server writes to the audit log.
 */
@Injectable({ providedIn: 'root' })
export class AdminCashService {
  private readonly http = inject(HttpClient);
  private readonly API = `${environment.apiUrl}/v1/admin/cash`;

  overview(from?: string | null, to?: string | null): Observable<CashOverview> {
    return this.http.get<CashOverview>(`${this.API}/overview`, { params: range(from, to), ...ownErrors() });
  }

  // --------------------------------------------------------------------- tables --

  tables(): Observable<CashTableRow[]> {
    return this.http.get<CashTableRow[]>(`${this.API}/tables`, ownErrors());
  }

  createTable(settings: CashTableSettings): Observable<CashTableRow> {
    return this.http.post<CashTableRow>(`${this.API}/tables`, settings, ownErrors());
  }

  updateTable(id: string, settings: CashTableSettings): Observable<CashTableRow> {
    return this.http.put<CashTableRow>(`${this.API}/tables/${encodeURIComponent(id)}`, settings, ownErrors());
  }

  /** Takes a table out of service or back, or closes it to new players or opens it. */
  setAvailability(id: string, change: { active?: boolean; acceptingPlayers?: boolean }, reason: string): Observable<CashTableRow> {
    return this.http.put<CashTableRow>(`${this.API}/tables/${encodeURIComponent(id)}/availability`,
      { active: change.active ?? null, acceptingPlayers: change.acceptingPlayers ?? null, reason }, ownErrors());
  }

  handActions(tableId: string, handNumber: number): Observable<HandAction[]> {
    return this.http.get<HandAction[]>(
      `${this.API}/tables/${encodeURIComponent(tableId)}/hands/${handNumber}/actions`, ownErrors());
  }

  // ----------------------------------------------------------------------- live --

  live(): Observable<LiveTable[]> {
    return this.http.get<LiveTable[]>(`${this.API}/live`, ownErrors());
  }

  // -------------------------------------------------------------------- players --

  players(q?: string | null, limit = 50): Observable<CashPlayerRow[]> {
    let p = new HttpParams().set('limit', limit);
    if (q && q.trim()) p = p.set('q', q.trim());
    return this.http.get<CashPlayerRow[]>(`${this.API}/players`, { params: p, ...ownErrors() });
  }

  player(userId: string): Observable<CashPlayerDetail> {
    return this.http.get<CashPlayerDetail>(`${this.API}/players/${encodeURIComponent(userId)}`, ownErrors());
  }

  removeFromTable(userId: string, tableId: string, reason: string): Observable<void> {
    return this.http.post<void>(
      `${this.API}/players/${encodeURIComponent(userId)}/tables/${encodeURIComponent(tableId)}/remove`, { reason }, ownErrors());
  }

  /** Keeps a player from cash tables until a moment (ISO); null lets them back. */
  restrict(userId: string, until: string | null, reason: string): Observable<CashPlayerRow> {
    return this.http.put<CashPlayerRow>(`${this.API}/players/${encodeURIComponent(userId)}/restriction`, { until, reason }, ownErrors());
  }

  signOutEverywhere(userId: string, reason: string): Observable<void> {
    return this.http.post<void>(`${this.API}/players/${encodeURIComponent(userId)}/sign-out`, { reason }, ownErrors());
  }

  // ----------------------------------------------------------- revenue, reports --

  revenue(from?: string | null, to?: string | null): Observable<CashRevenue> {
    return this.http.get<CashRevenue>(`${this.API}/revenue`, { params: range(from, to), ...ownErrors() });
  }

  revenueCsv(from?: string | null, to?: string | null): Observable<DownloadedFile> {
    return this.download(`${this.API}/revenue/csv`, range(from, to), 'rake.csv');
  }

  report(period: ReportPeriod, from?: string | null, to?: string | null): Observable<CashReport> {
    return this.http.get<CashReport>(`${this.API}/reports`, { params: range(from, to, { period }), ...ownErrors() });
  }

  reportCsv(period: ReportPeriod, from?: string | null, to?: string | null): Observable<DownloadedFile> {
    return this.download(`${this.API}/reports/csv`, range(from, to, { period }), 'cash-report.csv');
  }

  private download(url: string, params: HttpParams, otherwise: string): Observable<DownloadedFile> {
    return this.http.get(url, { params, responseType: 'blob', observe: 'response', ...ownErrors() }).pipe(
      map(response => ({ blob: response.body ?? new Blob([]), fileName: fileNameOf(response, otherwise) })));
  }

  // ----------------------------------------------------------------------- rake --

  rakeRules(): Observable<RakeRules> {
    return this.http.get<RakeRules>(`${this.API}/rake`, ownErrors());
  }

  changeGlobalRake(gameType: string, rule: RakeRuleChange): Observable<RakeRuleView> {
    return this.http.put<RakeRuleView>(`${this.API}/rake/global/${encodeURIComponent(gameType)}`, rule, ownErrors());
  }

  changeTableRake(tableId: string, rule: RakeRuleChange): Observable<RakeRuleView> {
    return this.http.put<RakeRuleView>(`${this.API}/tables/${encodeURIComponent(tableId)}/rake`, rule, ownErrors());
  }

  clearTableRake(tableId: string, reason: string): Observable<void> {
    return this.http.delete<void>(`${this.API}/tables/${encodeURIComponent(tableId)}/rake`, { body: { reason }, ...ownErrors() });
  }
}
