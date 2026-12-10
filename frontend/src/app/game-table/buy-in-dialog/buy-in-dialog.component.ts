import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  computed,
  inject,
  input,
  linkedSignal,
  output,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import { Game } from '../../model/game';
import { TableService } from '../../services/table.service';
import { WalletService } from '../../services/wallet.service';
import { BuyInSheetComponent } from '../buy-in-sheet/buy-in-sheet.component';

/**
 * A cash buy-in -- and so a refill -- is between 40 and 100 big blinds unless the table says
 * otherwise; the server enforces each table's own range.
 */
export const MIN_BUY_IN_BIG_BLINDS = 40;
export const MAX_BUY_IN_BIG_BLINDS = 100;

/** What a buy-in needs to know about the table being sat down at. */
export interface BuyInTable {
  id: string;
  name: string;
  smallBlind: number;
  bigBlind: number;
  /** REAL: the buy-in is paid from the wallet. PLAY or absent: free chips. */
  moneyMode?: 'PLAY' | 'REAL';
  /** The table's own buy-in range in chips, when the server says. */
  minBuyIn?: number;
  maxBuyIn?: number;
}

/** A table's buy-in range in big blinds: its own, or 40 to 100. */
export function buyInRangeBb(table: Pick<BuyInTable, 'bigBlind' | 'minBuyIn' | 'maxBuyIn'>): { min: number; max: number } {
  const bb = table.bigBlind;
  if (!bb || bb <= 0) return { min: MIN_BUY_IN_BIG_BLINDS, max: MAX_BUY_IN_BIG_BLINDS };
  const min = table.minBuyIn ? Math.round(table.minBuyIn / bb) : MIN_BUY_IN_BIG_BLINDS;
  const max = table.maxBuyIn ? Math.round(table.maxBuyIn / bb) : MAX_BUY_IN_BIG_BLINDS;
  return { min, max: Math.max(min, max) };
}

/**
 * Buying in: how much to sit down with, and taking the seat.
 *
 * <p>The one way into a seat at a cash table, wherever it starts -- an empty seat on the
 * felt, Join Table in the lobby, Quick Join in the table header -- so the choice looks and
 * works the same from all three, and every seat is taken by the server's own seating:
 * the amount is one it allows, the seat one it says is free, and the player is seated
 * only if all of that still holds when it answers. It is shown on the Buy-In sheet that
 * adding chips at the table uses too.
 */
@Component({
  selector: 'app-buy-in-dialog',
  standalone: true,
  imports: [BuyInSheetComponent],
  templateUrl: './buy-in-dialog.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class BuyInDialogComponent {
  private readonly tableService = inject(TableService);
  private readonly wallet = inject(WalletService);
  private readonly destroyRef = inject(DestroyRef);

  readonly table = input.required<BuyInTable>();

  /** The seat picked, counted from 0; null for whichever is free when the buy-in is confirmed. */
  readonly seat = input<number | null>(null);

  /** Seated: the table as the new seat sees it, hole cards and all. */
  readonly joined = output<Game>();

  /** Dismissed without sitting down. */
  readonly closed = output<void>();

  /** The seat went to somebody else first, so the table should show itself as it is now. */
  readonly seatTaken = output<void>();

  /** The seat being asked for: the one picked, until it is taken, then whichever is free. */
  readonly requestedSeat = linkedSignal(() => this.seat());

  /** Whether this buy-in is paid from the wallet. */
  readonly realMoney = computed(() => this.table().moneyMode === 'REAL');

  /** The table's range, in big blinds. */
  private readonly range = computed(() => buyInRangeBb(this.table()));

  readonly minBb = computed(() => this.range().min);

  /**
   * The most the player can buy in for, in big blinds: the table's maximum, or at a real-money
   * table less when the wallet covers less.
   */
  readonly maxBb = computed(() => {
    const bigBlind = this.table().bigBlind;
    const tableMax = this.range().max;
    if (bigBlind <= 0) return tableMax;
    const affordable = this.wallet.maxBuyIn(bigBlind * tableMax, this.realMoney());
    return Math.min(tableMax, Math.floor(affordable / bigBlind));
  });

  /** Whether the player can afford even the smallest buy-in. */
  readonly canAfford = computed(() => this.maxBb() >= this.minBb());

  /** The buy-in chosen, in big blinds. It opens at the most allowed. */
  readonly bb = linkedSignal(() => Math.max(this.minBb(), this.maxBb()));

  readonly chips = computed(() => this.bb() * this.table().bigBlind);

  /** The range on the sheet, in chips. */
  readonly minChips = computed(() => this.minBb() * this.table().bigBlind);
  readonly maxChips = computed(() => this.maxBb() * this.table().bigBlind);

  /** A join is on its way to the server; until it answers, nothing can be pressed again. */
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  /** The spendable balance at a real-money table; free chips have none to show. */
  readonly walletBalance = computed(() => (this.realMoney() ? this.wallet.balance() : null));

  /** Sets the buy-in in big blinds, held to what is allowed. */
  setBb(value: number | string): void {
    const bb = Math.round(Number(value) || 0);
    this.bb.set(Math.min(Math.max(bb, this.minBb()), Math.max(this.minBb(), this.maxBb())));
  }

  /** Sets the buy-in from the sheet, which counts in chips: to the nearest big blind. */
  setChips(chips: number): void {
    const bigBlind = this.table().bigBlind;
    if (bigBlind > 0) this.setBb(chips / bigBlind);
  }

  close(): void {
    if (this.busy()) return;
    this.closed.emit();
  }

  /** Takes the seat, with the amount chosen. */
  confirm(): void {
    if (this.busy()) return;
    if (!this.canAfford()) {
      this.error.set('Your balance does not cover the smallest buy-in.');
      return;
    }

    this.busy.set(true);
    this.error.set(null);
    this.tableService.joinTable(this.table().id, { startingChips: this.chips(), seatPosition: this.requestedSeat() })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: view => {
          this.busy.set(false);
          if (this.realMoney()) this.wallet.refresh();
          this.joined.emit(view);
        },
        error: (err: { status?: number; error?: { message?: string } }) => {
          this.busy.set(false);
          // Somebody else got there first: let the next press take whichever seat is free
          // rather than the same one again.
          if (err?.status === 409) {
            this.requestedSeat.set(null);
            this.seatTaken.emit();
          }
          this.error.set(err?.error?.message ?? 'Could not take the seat. Please try again.');
        },
      });
  }
}
