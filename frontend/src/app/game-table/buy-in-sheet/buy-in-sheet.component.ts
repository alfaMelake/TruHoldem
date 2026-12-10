import { DecimalPipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  afterNextRender,
  computed,
  input,
  output,
  viewChild,
} from '@angular/core';

import { ToBodyDirective } from '../../shared/to-body.directive';

/** The quick amounts between Min and Max, in big blinds. */
const PRESET_BIG_BLINDS = [60, 80] as const;

/** Stops marked along the slider, its ends included; every other one is labelled. */
const SLIDER_STOPS = 7;

export interface BuyInSheetPreset {
  label: string;
  amount: number;
  off: boolean;
}

let sheetCount = 0;

/**
 * The Buy-In sheet: how many chips to put on the table, and putting them there.
 *
 * <p>One look wherever chips go onto a stack -- sitting down, adding chips during the game,
 * refilling an empty stack -- so this draws the sheet and leaves the rules to whoever opens
 * it: the range, the step and what Buy-In And Accept does. On a phone it covers the whole
 * screen, header and footer too; on a larger screen it is a box in the middle, under the
 * header.
 *
 * <p>Amounts are in chips throughout. Typing, the slider and the quick amounts all come out
 * through `amountChange`, held to the range and the step; the owner keeps the amount.
 */
@Component({
  selector: 'app-buy-in-sheet',
  standalone: true,
  imports: [DecimalPipe, ToBodyDirective],
  templateUrl: './buy-in-sheet.component.html',
  styleUrl: './buy-in-sheet.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class BuyInSheetComponent {
  /** The game, as Game type names it: "NL Hold'em 25/50". */
  readonly gameName = input("NL Hold'em");
  readonly smallBlind = input.required<number>();
  readonly bigBlind = input.required<number>();

  /** The range on offer, in chips. A max under the min means nothing can be afforded. */
  readonly min = input.required<number>();
  readonly max = input.required<number>();

  /** What the amount moves in: a big blind for a buy-in, a chip for adding chips. */
  readonly step = input(1);

  readonly amount = input.required<number>();

  /** The spendable balance; null while the account has none to show. */
  readonly balance = input<number | null>(null);

  /**
   * What the chips are: REAL, birr paid from the wallet; PLAY, free chips that cost nothing.
   * Null when the table does not say, which shows the sheet as it always was.
   */
  readonly money = input<'PLAY' | 'REAL' | null | undefined>(null);

  /** Buy-In And Accept is on its way to the server: nothing more until it answers. */
  readonly busy = input(false);
  readonly error = input<string | null>(null);

  /** A line about this particular buy-in, such as when the chips arrive. */
  readonly notice = input<string | null>(null);

  /** Prefix for the test hooks: `buyin`, `topup`, `refill`. */
  readonly cy = input('buyin');

  readonly amountChange = output<number>();
  readonly accept = output<void>();
  readonly closed = output<void>();

  readonly titleId = `buyin-sheet-title-${++sheetCount}`;
  readonly cardShadeId = `buyin-sheet-card-${sheetCount}`;

  /** Whether any amount can be put on at all. */
  readonly affordable = computed(() => this.max() > 0 && this.max() >= this.min());

  /** The range leaves nothing to choose: one amount, or none. */
  readonly fixed = computed(() => !this.affordable() || this.max() <= this.min());

  /** How far along the slider the amount is, 0 to 1. */
  readonly fill = computed(() => {
    if (this.fixed()) return this.affordable() ? 1 : 0;
    const share = (this.amount() - this.min()) / (this.max() - this.min());
    return Math.min(1, Math.max(0, share));
  });

  /** The stops along the slider: where each sits, 0 to 1, and whether the amount has reached it. */
  readonly stops = computed(() => {
    const fill = this.fill();
    return Array.from({ length: SLIDER_STOPS }, (_, i) => {
      const at = i / (SLIDER_STOPS - 1);
      return { at, on: at <= fill + 1e-9 };
    });
  });

  /** The amounts under every other stop, ends included. */
  readonly marks = computed(() => {
    if (!this.affordable()) return [];
    const min = this.min();
    const span = Math.max(0, this.max() - min);
    return this.stops()
      .filter((_, i) => i % 2 === 0)
      .map(stop => ({ at: stop.at, amount: Math.round(min + stop.at * span) }));
  });

  readonly presets = computed<BuyInSheetPreset[]>(() => {
    const min = this.min();
    const max = this.max();
    const off = (amount: number) => !this.affordable() || amount < min || amount > max;
    return [
      { label: 'Min', amount: min, off: !this.affordable() },
      ...PRESET_BIG_BLINDS.map(bb => {
        const amount = bb * this.bigBlind();
        return { label: `${bb}BB`, amount, off: off(amount) };
      }),
      { label: 'Max', amount: max, off: !this.affordable() },
    ];
  });

  private readonly backdrop = viewChild<ElementRef<HTMLElement>>('backdrop');

  constructor() {
    // Into the sheet from the start, so the keyboard and a screen reader are with it.
    afterNextRender(() => this.backdrop()?.nativeElement.focus());
  }

  /** An amount held to the range and onto the step, counted from the bottom of the range. */
  private hold(value: number): number {
    const min = this.min();
    const max = this.max();
    const step = Math.max(1, this.step());
    const stepped = min + Math.round((value - min) / step) * step;
    return Math.min(max, Math.max(min, stepped));
  }

  pick(amount: number): void {
    if (this.busy() || !this.affordable()) return;
    this.amountChange.emit(Math.min(this.max(), Math.max(this.min(), amount)));
  }

  slid(event: Event): void {
    this.pick(this.hold(Number((event.target as HTMLInputElement).value)));
  }

  /** While typing: an amount already in range is taken as it stands. */
  typing(event: Event): void {
    const value = this.parse((event.target as HTMLInputElement).value);
    if (value !== null && value >= this.min() && value <= this.max()) this.pick(value);
  }

  /** On leaving the box or Enter: whatever was typed, held to the range and the step. */
  typed(event: Event): void {
    const field = event.target as HTMLInputElement;
    const value = this.parse(field.value);
    const amount = value === null ? this.amount() : this.hold(value);
    this.pick(amount);
    // The amount may not have changed, so put it back in the box by hand.
    field.value = String(this.affordable() ? amount : this.amount());
  }

  private parse(text: string): number | null {
    const digits = text.replace(/[^\d.]/g, '');
    if (!digits) return null;
    const value = Math.round(Number(digits));
    return Number.isFinite(value) ? value : null;
  }

  /** Auto Buy-In And Auto Rebuy: on the sheet, and coming later. */
  autoRebuy(): void {
    // Nothing yet.
  }

  confirm(): void {
    if (this.busy() || !this.affordable()) return;
    this.accept.emit();
  }

  close(): void {
    if (this.busy()) return;
    this.closed.emit();
  }

  /**
   * A click on the dimmed page around the box closes it. A method, not an expression in the
   * template: a template handler that comes out false cancels the click it was given.
   */
  onBackdropClick(event: MouseEvent): void {
    if (event.target === event.currentTarget) this.close();
  }
}
