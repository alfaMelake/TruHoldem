import { Injectable, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { AuthService } from './auth.service';

/**
 * The account's money, as far as the server currently tells us.
 *
 * There is no wallet in the backend: no balance column, no deposit or cash-out
 * endpoint, and a buy-in is a number the client picks rather than something
 * debited from anywhere. The only money-shaped figure the API returns is
 * `User.totalWinnings`, which is a lifetime result, not a spendable balance.
 *
 * This service exists so the header and the buy-in control have one place to ask,
 * and so that adding a real wallet later means implementing `balance` here rather
 * than hunting through components. Until then `balance` is null and the UI shows
 * an unavailable state -- it must never invent a number for something a player
 * would reasonably read as their money.
 */
@Injectable({ providedIn: 'root' })
export class WalletService {
  private readonly auth = inject(AuthService);

  private readonly user = toSignal(this.auth.currentUser$, {
    initialValue: null,
  });

  /**
   * Spendable balance. Always null: no endpoint backs it yet.
   *
   * Kept as a signal rather than a constant so wiring it up later is a change to
   * this file alone.
   */
  private readonly _balance = signal<number | null>(null);
  readonly balance = this._balance.asReadonly();

  /** True while there is no balance to show, so callers can render a placeholder. */
  readonly balanceUnavailable = computed(() => this._balance() === null);

  /** Lifetime winnings. A statistic, and labelled as one wherever it appears. */
  readonly totalWinnings = computed(() => this.user()?.totalWinnings ?? null);

  readonly totalGamesPlayed = computed(() => this.user()?.totalGamesPlayed ?? null);

  /**
   * What a player may buy in for.
   *
   * With no balance to draw against, the ceiling is the table's own maximum. Once
   * a wallet exists this becomes min(tableMax, balance) and the buy-in control
   * will start refusing amounts the account cannot cover.
   */
  maxBuyIn(tableMax: number): number {
    const balance = this._balance();
    return balance === null ? tableMax : Math.min(tableMax, balance);
  }
}
