import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';

import { environment } from '../../environments/environment';
import { ownErrors } from '../interceptors/own-errors';
import {
  AdminAdjustment,
  AdminCompletion,
  AdminDecision,
  AdminDepositDetail,
  AdminDepositRow,
  AdminPage,
  AdminPlayerWallet,
  AdminWithdrawalDetail,
  AdminWithdrawalRow,
  DepositSearch,
  LedgerRow,
  LedgerSearch,
  PlatformSetting,
  PlatformTotals,
  ReconciliationRun,
  WalletQueues,
  WithdrawalSearch,
} from '../model/admin-wallet';

/** Adds each value that is set; arrays as repeated parameters. */
function params(values: Record<string, string | number | null | undefined | readonly string[]>): HttpParams {
  let p = new HttpParams();
  for (const [key, value] of Object.entries(values)) {
    if (value === null || value === undefined || value === '') continue;
    if (Array.isArray(value)) {
      for (const v of value) p = p.append(key, v);
    } else {
      p = p.set(key, String(value));
    }
  }
  return p;
}

/**
 * The wallet's administration: deposit and withdrawal requests, players' wallets, the ledger,
 * reconciliation and the platform's settings. Administrators only: the server checks the
 * ADMIN role on every call. Every decision carries the version the administrator saw, so one
 * made on a request that changed meanwhile is refused rather than applied blind.
 */
@Injectable({ providedIn: 'root' })
export class AdminWalletService {
  private readonly http = inject(HttpClient);
  private readonly API = `${environment.apiUrl}/v1/admin/wallet`;

  queues(): Observable<WalletQueues> {
    return this.http.get<WalletQueues>(`${this.API}/queues`, ownErrors());
  }

  // ------------------------------------------------------------------- deposits --

  deposits(search: DepositSearch = {}): Observable<AdminPage<AdminDepositRow>> {
    return this.http.get<AdminPage<AdminDepositRow>>(`${this.API}/deposits`, {
      params: params({ ...search, status: search.status ?? [] }), ...ownErrors(),
    });
  }

  deposit(id: string): Observable<AdminDepositDetail> {
    return this.http.get<AdminDepositDetail>(`${this.API}/deposits/${encodeURIComponent(id)}`, ownErrors());
  }

  /** A file the player attached, as sent (the server checked its type when it was attached). */
  evidence(depositId: string, evidenceId: string): Observable<Blob> {
    return this.http.get(`${this.API}/deposits/${encodeURIComponent(depositId)}/evidence/${encodeURIComponent(evidenceId)}`,
      { responseType: 'blob', ...ownErrors() });
  }

  approveDeposit(id: string, decision: AdminDecision): Observable<AdminDepositDetail> {
    return this.http.post<AdminDepositDetail>(`${this.API}/deposits/${encodeURIComponent(id)}/approve`, decision, ownErrors());
  }

  rejectDeposit(id: string, decision: AdminDecision): Observable<AdminDepositDetail> {
    return this.http.post<AdminDepositDetail>(`${this.API}/deposits/${encodeURIComponent(id)}/reject`, decision, ownErrors());
  }

  reverseDeposit(id: string, reason: string, expectedVersion: number): Observable<AdminDepositDetail> {
    return this.http.post<AdminDepositDetail>(`${this.API}/deposits/${encodeURIComponent(id)}/reverse`,
      { reason, expectedVersion }, ownErrors());
  }

  noteDeposit(id: string, internalNote: string): Observable<AdminDepositDetail> {
    return this.http.post<AdminDepositDetail>(`${this.API}/deposits/${encodeURIComponent(id)}/notes`, { internalNote }, ownErrors());
  }

  // ---------------------------------------------------------------- withdrawals --

  withdrawals(search: WithdrawalSearch = {}): Observable<AdminPage<AdminWithdrawalRow>> {
    return this.http.get<AdminPage<AdminWithdrawalRow>>(`${this.API}/withdrawals`, {
      params: params({ ...search, status: search.status ?? [] }), ...ownErrors(),
    });
  }

  withdrawal(id: string): Observable<AdminWithdrawalDetail> {
    return this.http.get<AdminWithdrawalDetail>(`${this.API}/withdrawals/${encodeURIComponent(id)}`, ownErrors());
  }

  /** Moves a withdrawal on: approve, processing, reject or fail. */
  decideWithdrawal(id: string, step: 'approve' | 'processing' | 'reject' | 'fail',
                   decision: AdminDecision): Observable<AdminWithdrawalDetail> {
    return this.http.post<AdminWithdrawalDetail>(`${this.API}/withdrawals/${encodeURIComponent(id)}/${step}`, decision, ownErrors());
  }

  completeWithdrawal(id: string, completion: AdminCompletion): Observable<AdminWithdrawalDetail> {
    return this.http.post<AdminWithdrawalDetail>(`${this.API}/withdrawals/${encodeURIComponent(id)}/complete`, completion, ownErrors());
  }

  noteWithdrawal(id: string, internalNote: string): Observable<AdminWithdrawalDetail> {
    return this.http.post<AdminWithdrawalDetail>(`${this.API}/withdrawals/${encodeURIComponent(id)}/notes`, { internalNote }, ownErrors());
  }

  // -------------------------------------------------------------------- players --

  /** Players whose name contains the text, or the one with this user id. */
  players(q: string): Observable<AdminPlayerWallet[]> {
    return this.http.get<AdminPlayerWallet[]>(`${this.API}/players`, { params: params({ q }), ...ownErrors() });
  }

  player(userId: string): Observable<AdminPlayerWallet> {
    return this.http.get<AdminPlayerWallet>(`${this.API}/players/${encodeURIComponent(userId)}`, ownErrors());
  }

  /** A credit or debit with a reason; sent twice with the same key, it is made once. */
  adjust(adjustment: AdminAdjustment): Observable<AdminPlayerWallet> {
    return this.http.post<AdminPlayerWallet>(`${this.API}/adjustments`, adjustment, ownErrors());
  }

  // --------------------------------------------------------------------- ledger --

  ledger(search: LedgerSearch = {}): Observable<AdminPage<LedgerRow>> {
    return this.http.get<AdminPage<LedgerRow>>(`${this.API}/ledger`, {
      params: params({ ...search, kind: search.kind ?? [] }), ...ownErrors(),
    });
  }

  totals(): Observable<PlatformTotals> {
    return this.http.get<PlatformTotals>(`${this.API}/totals`, ownErrors());
  }

  // ------------------------------------------------------------- reconciliation --

  reconciliationRuns(limit = 20): Observable<ReconciliationRun[]> {
    return this.http.get<ReconciliationRun[]>(`${this.API}/reconciliation`, { params: params({ limit }), ...ownErrors() });
  }

  reconciliationRun(id: string): Observable<ReconciliationRun> {
    return this.http.get<ReconciliationRun>(`${this.API}/reconciliation/${encodeURIComponent(id)}`, ownErrors());
  }

  /** Checks the books now. Detects only: nothing is corrected. */
  runReconciliation(): Observable<ReconciliationRun> {
    return this.http.post<ReconciliationRun>(`${this.API}/reconciliation/run`, {}, ownErrors());
  }

  // ------------------------------------------------------------------- settings --

  settings(): Observable<PlatformSetting[]> {
    return this.http.get<PlatformSetting[]>(`${this.API}/settings`, ownErrors());
  }

  /** Changes a setting; the value is written as an administrator would (money in birr). */
  changeSetting(key: string, value: string, reason: string): Observable<{ key: string; value: string }> {
    return this.http.put<{ key: string; value: string }>(`${this.API}/settings/${encodeURIComponent(key)}`,
      { value, reason }, ownErrors());
  }
}
