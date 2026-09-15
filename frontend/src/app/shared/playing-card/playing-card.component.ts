import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { NgFor, NgIf } from '@angular/common';

export type CardSuit = 'HEARTS' | 'DIAMONDS' | 'CLUBS' | 'SPADES' | string;

export interface CardLike {
  suit: CardSuit;
  value: string;
}

/** Card sizes used around the table. */
export type CardSize = 'board' | 'hero' | 'opponent';

interface SuitSpec {
  glyph: string;
  red: boolean;
  label: string;
}

const SUITS: Record<string, SuitSpec> = {
  HEARTS: { glyph: '♥', red: true, label: 'hearts' },
  DIAMONDS: { glyph: '♦', red: true, label: 'diamonds' },
  CLUBS: { glyph: '♣', red: false, label: 'clubs' },
  SPADES: { glyph: '♠', red: false, label: 'spades' },
};

const RANKS: Record<string, string> = {
  TWO: '2', THREE: '3', FOUR: '4', FIVE: '5', SIX: '6', SEVEN: '7',
  EIGHT: '8', NINE: '9', TEN: '10', JACK: 'J', QUEEN: 'Q', KING: 'K', ACE: 'A',
};

/**
 * Pip layout for each rank, as fractional (x, y) positions on the card face.
 *
 * These are the standard positions a real deck uses: two columns at x=0.28/0.72 with a
 * centre column at 0.5, and rows spaced so that 10 reads differently from 9. A pip with
 * `flip` is drawn upside-down, which is what makes the bottom half of a real card mirror
 * the top half.
 */
interface Pip {
  x: number;
  y: number;
  flip?: boolean;
}

const PIPS: Record<string, Pip[]> = {
  '2': [{ x: 0.5, y: 0.18 }, { x: 0.5, y: 0.82, flip: true }],
  '3': [{ x: 0.5, y: 0.18 }, { x: 0.5, y: 0.5 }, { x: 0.5, y: 0.82, flip: true }],
  '4': [
    { x: 0.28, y: 0.18 }, { x: 0.72, y: 0.18 },
    { x: 0.28, y: 0.82, flip: true }, { x: 0.72, y: 0.82, flip: true },
  ],
  '5': [
    { x: 0.28, y: 0.18 }, { x: 0.72, y: 0.18 }, { x: 0.5, y: 0.5 },
    { x: 0.28, y: 0.82, flip: true }, { x: 0.72, y: 0.82, flip: true },
  ],
  '6': [
    { x: 0.28, y: 0.18 }, { x: 0.72, y: 0.18 },
    { x: 0.28, y: 0.5 }, { x: 0.72, y: 0.5 },
    { x: 0.28, y: 0.82, flip: true }, { x: 0.72, y: 0.82, flip: true },
  ],
  '7': [
    { x: 0.28, y: 0.18 }, { x: 0.72, y: 0.18 }, { x: 0.5, y: 0.34 },
    { x: 0.28, y: 0.5 }, { x: 0.72, y: 0.5 },
    { x: 0.28, y: 0.82, flip: true }, { x: 0.72, y: 0.82, flip: true },
  ],
  '8': [
    { x: 0.28, y: 0.18 }, { x: 0.72, y: 0.18 }, { x: 0.5, y: 0.34 },
    { x: 0.28, y: 0.5 }, { x: 0.72, y: 0.5 }, { x: 0.5, y: 0.66, flip: true },
    { x: 0.28, y: 0.82, flip: true }, { x: 0.72, y: 0.82, flip: true },
  ],
  '9': [
    { x: 0.28, y: 0.16 }, { x: 0.72, y: 0.16 },
    { x: 0.28, y: 0.38 }, { x: 0.72, y: 0.38 }, { x: 0.5, y: 0.5 },
    { x: 0.28, y: 0.62, flip: true }, { x: 0.72, y: 0.62, flip: true },
    { x: 0.28, y: 0.84, flip: true }, { x: 0.72, y: 0.84, flip: true },
  ],
  '10': [
    { x: 0.28, y: 0.16 }, { x: 0.72, y: 0.16 }, { x: 0.5, y: 0.27 },
    { x: 0.28, y: 0.38 }, { x: 0.72, y: 0.38 },
    { x: 0.28, y: 0.62, flip: true }, { x: 0.72, y: 0.62, flip: true },
    { x: 0.5, y: 0.73, flip: true },
    { x: 0.28, y: 0.84, flip: true }, { x: 0.72, y: 0.84, flip: true },
  ],
};

/**
 * A single playing card, drawn rather than loaded as an image.
 *
 * The table previously used one `<img>` per card, which had two problems: the raster art
 * went soft whenever a card was scaled up, and a one-sided image cannot be flipped. This
 * renders both faces as real DOM inside a 3D-transformed shell, so
 * {@link faceUp} animates a genuine flip and the card stays sharp at any size.
 */
@Component({
  selector: 'app-playing-card',
  standalone: true,
  imports: [NgFor, NgIf],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './playing-card.component.html',
  styleUrls: ['./playing-card.component.scss'],
  host: {
    '[class]': 'hostClasses()',
    '[attr.role]': '"img"',
    '[attr.aria-label]': 'ariaLabel()',
    // The deal-in animation lives on the host so it cannot fight the shell's flip
    // transition over the `transform` property.
    '[style.animation-delay.s]': 'dealDelay()',
  },
})
export class PlayingCardComponent {
  /** The card to draw. Null renders an empty board slot. */
  readonly card = input<CardLike | null | undefined>(null);

  /** False shows the back. Toggling this to true runs the flip. */
  readonly faceUp = input<boolean>(true);

  /** An empty outline for a board position not yet dealt. */
  readonly placeholder = input<boolean>(false);

  readonly size = input<CardSize>('board');

  /** Back colour, so the choice made in Settings is honoured. */
  readonly backColor = input<string>('#1e3a5f');

  /** Adds the winner highlight. */
  readonly highlight = input<boolean>(false);

  /** Staggers the deal-in animation for cards dealt as a group. */
  readonly dealDelay = input<number>(0);

  private readonly suitSpec = computed<SuitSpec | null> (() => {
    const suit = this.card()?.suit;
    return suit ? SUITS[String(suit).toUpperCase()] ?? null : null;
  });

  readonly rank = computed(() => {
    const value = this.card()?.value;
    if (!value) return '';
    return RANKS[String(value).toUpperCase()] ?? String(value).toUpperCase();
  });

  readonly suitGlyph = computed(() => this.suitSpec()?.glyph ?? '');

  readonly isRed = computed(() => this.suitSpec()?.red ?? false);

  /** Face cards and aces get one large centre glyph instead of a pip grid. */
  readonly isCourt = computed(() => ['J', 'Q', 'K', 'A'].includes(this.rank()));

  readonly pips = computed<Pip[]>(() => PIPS[this.rank()] ?? []);

  readonly hostClasses = computed(() => {
    const classes = ['playing-card', `size-${this.size()}`];
    if (this.placeholder()) classes.push('is-placeholder');
    if (!this.faceUp()) classes.push('is-face-down');
    if (this.highlight()) classes.push('is-highlighted');
    if (this.isRed()) classes.push('is-red');
    return classes.join(' ');
  });

  readonly ariaLabel = computed(() => {
    if (this.placeholder()) return 'Empty card position';
    if (!this.faceUp()) return 'Face-down card';
    const suit = this.suitSpec()?.label;
    return suit ? `${this.rank()} of ${suit}` : 'Card';
  });
}
