import { DestroyRef, Injectable, Injector, computed, inject, signal } from '@angular/core';
import { HttpClient, HttpHeaders, HttpParams } from '@angular/common/http';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { Observable, tap } from 'rxjs';
import type { StompSubscription } from '@stomp/stompjs';

import { environment } from '../../environments/environment';
import { ownErrors } from '../interceptors/own-errors';
import {
  DepositRequest,
  NewDeposit,
  NewWithdrawal,
  WalletMethods,
  WalletPage,
  WalletSummary,
  WalletTransaction,
  WithdrawalRequest,
  wholeChips,
} from '../model/wallet';
import { AuthService } from './auth.service';
import { WebSocketService } from './websocket.service';

/** A fresh key for one request, so the same request sent twice is done once by the server. */
export function newRequestKey(): string {
  const c = globalThis.crypto as Crypto | undefined;
  if (c?.randomUUID) return c.randomUUID();
  return `k-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 12)}`;
}

/**
 * The signed-in player's wallet, as the server tells it.
 *
 * <p>Every figure comes from the server: the balance is read after sign-in, again whenever the
 * server says on the player's own queue that the wallet changed (`/user/queue/wallet`), and
 * after anything the player does to it. Nothing here works a balance out for itself, and
 * nothing is shown while there is none to show.
 *
 * <p>`balance` is what a real-money table can be bought into, in whole chips (one chip is one
 * birr). Free-chip tables cost nothing, so a buy-in there is never capped by it
 * ({@link maxBuyIn}).
 */
@Injectable({ providedIn: 'root' })
export class WalletService {
  private readonly http = inject(HttpClient);
  private readonly auth = inject(AuthService);
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);
  private readonly API_URL = `${environment.apiUrl}/v1/wallet`;

  private readonly user = toSignal(this.auth.currentUser$, { initialValue: null });

  private readonly _summary = signal<WalletSummary | null>(null);
  /** The balances as last read from the server; null when signed out or not yet read. */
  readonly summary = this._summary.asReadonly();

  /** Spendable now, in santim; null while there is nothing to show. */
  readonly available = computed(() => this._summary()?.available ?? null);

  /** What a real-money buy-in can come to, in whole chips; null while there is nothing to show. */
  readonly balance = computed(() => {
    const summary = this._summary();
    return summary ? wholeChips(summary.available) : null;
  });

  /** True while there is no balance to show, so callers can render a placeholder. */
  readonly balanceUnavailable = computed(() => this._summary() === null);

  /** Lifetime winnings. A statistic, and labelled as one wherever it appears. */
  readonly totalWinnings = computed(() => this.user()?.totalWinnings ?? null);

  readonly totalGamesPlayed = computed(() => this.user()?.totalGamesPlayed ?? null);

  /** Goes up each time the server says the wallet changed: lists showing requests reload on it. */
  readonly changes = signal(0);

  private queue: StompSubscription | null = null;

  constructor() {
    this.auth.currentUser$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(user => {
      if (user) {
        this.refresh();
      } else {
        this._summary.set(null);
        this.queue?.unsubscribe();
        this.queue = null;
      }
    });
    // The socket is looked up when first needed rather than at construction, so the wallet can be
    // used where no socket is (tests, a page rendered on its own).
    queueMicrotask(() => this.listen());
  }

  private listen(): void {
    let socket: WebSocketService;
    try {
      socket = this.injector.get(WebSocketService);
    } catch {
      return;
    }
    socket.connectionStatus$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(connected => {
      if (!connected) {
        this.queue = null;
        return;
      }
      if (!this.user() || this.queue) return;
      this.queue = socket.subscribeToDestination('/user/queue/wallet', () => {
        this.refresh();
        this.changes.update(n => n + 1);
      });
    });
  }

  /** Reads the balances again. Quietly does nothing when signed out or on failure. */
  refresh(): void {
    if (!this.user()) return;
    this.http.get<WalletSummary>(this.API_URL, ownErrors()).subscribe({
      next: summary => this._summary.set(summary),
      error: () => { /* the balance stays as last read; the page says so if it cares */ },
    });
  }

  /**
   * The most the player may bring to a table, in chips: the table's own maximum, and at a
   * real-money table no more than the wallet covers. Free chips cost nothing.
   */
  maxBuyIn(tableMax: number, realMoney = false): number {
    if (!realMoney) return tableMax;
    const balance = this.balance();
    return balance === null ? tableMax : Math.min(tableMax, balance);
  }

  // ------------------------------------------------------------------------ reading --

  methods(): Observable<WalletMethods> {
    return this.http.get<WalletMethods>(`${this.API_URL}/methods`, ownErrors());
  }

  history(page = 0, size = 25): Observable<WalletPage<WalletTransaction>> {
    const params = new HttpParams().set('page', page).set('size', size);
    return this.http.get<WalletPage<WalletTransaction>>(`${this.API_URL}/transactions`, { params, ...ownErrors() });
  }

  deposits(limit = 25): Observable<DepositRequest[]> {
    return this.http.get<DepositRequest[]>(`${this.API_URL}/deposits`, { params: { limit }, ...ownErrors() });
  }

  withdrawals(limit = 25): Observable<WithdrawalRequest[]> {
    return this.http.get<WithdrawalRequest[]>(`${this.API_URL}/withdrawals`, { params: { limit }, ...ownErrors() });
  }

  // ------------------------------------------------------------------------ requests --

  /**
   * Tells the platform about a deposit paid. Nothing is credited until an administrator has
   * checked the payment. The key makes a double submission one request.
   */
  createDeposit(request: NewDeposit, key: string): Observable<DepositRequest> {
    return this.http.post<DepositRequest>(`${this.API_URL}/deposits`, request,
      { headers: new HttpHeaders({ 'Idempotency-Key': key }), ...ownErrors() })
      .pipe(tap(() => this.refresh()));
  }

  /** Attaches a receipt (a picture or PDF of at most 2 MB) to a deposit request that is waiting. */
  attachEvidence(depositId: string, file: File): Observable<DepositRequest> {
    const form = new FormData();
    form.append('file', file, file.name);
    return this.http.post<DepositRequest>(`${this.API_URL}/deposits/${encodeURIComponent(depositId)}/evidence`, form,
      ownErrors());
  }

  cancelDeposit(depositId: string): Observable<DepositRequest> {
    return this.http.post<DepositRequest>(`${this.API_URL}/deposits/${encodeURIComponent(depositId)}/cancel`, {},
      ownErrors()).pipe(tap(() => this.refresh()));
  }

  /** Asks to be paid out. The amount is set aside from the available balance at once. */
  createWithdrawal(request: NewWithdrawal, key: string): Observable<WithdrawalRequest> {
    return this.http.post<WithdrawalRequest>(`${this.API_URL}/withdrawals`, request,
      { headers: new HttpHeaders({ 'Idempotency-Key': key }), ...ownErrors() })
      .pipe(tap(() => this.refresh()));
  }

  cancelWithdrawal(withdrawalId: string): Observable<WithdrawalRequest> {
    return this.http.post<WithdrawalRequest>(`${this.API_URL}/withdrawals/${encodeURIComponent(withdrawalId)}/cancel`, {},
      ownErrors()).pipe(tap(() => this.refresh()));
  }
}
