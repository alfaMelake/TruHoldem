import { DecimalPipe, NgFor, NgIf } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  afterNextRender,
  computed,
  inject,
  input,
  linkedSignal,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import { Game } from '../../model/game';
import { TableService } from '../../services/table.service';
import { WalletService } from '../../services/wallet.service';

/** A cash buy-in -- and so a refill -- is between 40 and 100 big blinds; the server enforces it. */
export const MIN_BUY_IN_BIG_BLINDS = 40;
export const MAX_BUY_IN_BIG_BLINDS = 100;

/** The quick buy-in amounts offered, in big blinds; Max is added after them. */
const BUY_IN_PRESETS = [40, 60, 80] as const;

/** What a buy-in needs to know about the table being sat down at. */
export interface BuyInTable {
  id: string;
  name: string;
  smallBlind: number;
  bigBlind: number;
}

let dialogCount = 0;

/**
 * Buying in: how much to sit down with, and taking the seat.
 *
 * <p>The one way into a seat at a cash table, wherever it starts -- an empty seat on the
 * felt, Join Table in the lobby, Quick Join in the table header -- so the choice looks and
 * works the same from all three, and every seat is taken by the server's own seating:
 * the amount is one it allows, the seat one it says is free, and the player is seated
 * only if all of that still holds when it answers.
 */
@Component({
  selector: 'app-buy-in-dialog',
  standalone: true,
  imports: [NgFor, NgIf, DecimalPipe],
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

  readonly heading = input('Buy in');

  /** Seated: the table as the new seat sees it, hole cards and all. */
  readonly joined = output<Game>();

  /** Dismissed without sitting down. */
  readonly closed = output<void>();

  /** The seat went to somebody else first, so the table should show itself as it is now. */
  readonly seatTaken = output<void>();

  /** Unique per dialog, for the heading it is labelled by. */
  readonly titleId = `buyin-title-${++dialogCount}`;

  /** The seat being asked for: the one picked, until it is taken, then whichever is free. */
  readonly requestedSeat = linkedSignal(() => this.seat());

  readonly minBb = MIN_BUY_IN_BIG_BLINDS;

  /**
   * The most the player can buy in for, in big blinds: the table's 100, or less when an
   * account balance exists and covers less.
   */
  readonly maxBb = computed(() => {
    const bigBlind = this.table().bigBlind;
    if (bigBlind <= 0) return MAX_BUY_IN_BIG_BLINDS;
    const affordable = this.wallet.maxBuyIn(bigBlind * MAX_BUY_IN_BIG_BLINDS);
    return Math.min(MAX_BUY_IN_BIG_BLINDS, Math.floor(affordable / bigBlind));
  });

  /** Whether the player can afford even the smallest buy-in. */
  readonly canAfford = computed(() => this.maxBb() >= MIN_BUY_IN_BIG_BLINDS);

  /** The buy-in chosen, in big blinds. It opens at the most allowed. */
  readonly bb = linkedSignal(() => Math.max(MIN_BUY_IN_BIG_BLINDS, this.maxBb()));

  readonly chips = computed(() => this.bb() * this.table().bigBlind);

  readonly presets = computed(() => [
    ...BUY_IN_PRESETS.map(bb => ({ label: `${bb} BB`, bb })),
    { label: 'Max', bb: this.maxBb() },
  ]);

  /** "Seat 3", or "First free seat". */
  readonly seatLabel = computed(() => {
    const seat = this.requestedSeat();
    return seat === null ? 'First free seat' : `Seat ${seat + 1}`;
  });

  /** A join is on its way to the server; until it answers, nothing can be pressed again. */
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  /** The spendable balance, when the account has one. */
  readonly walletBalance = this.wallet.balance;

  private readonly backdrop = viewChild<ElementRef<HTMLElement>>('backdrop');

  constructor() {
    // Into the dialog from the start, so the keyboard and a screen reader are with it.
    afterNextRender(() => this.backdrop()?.nativeElement.focus());
  }

  /** Sets the buy-in from a preset or the slider, held to what is allowed. */
  setBb(value: number | string): void {
    const bb = Math.round(Number(value) || 0);
    this.bb.set(Math.min(Math.max(bb, MIN_BUY_IN_BIG_BLINDS), Math.max(MIN_BUY_IN_BIG_BLINDS, this.maxBb())));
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
