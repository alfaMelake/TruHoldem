import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { NgIf } from '@angular/common';

import { GameSettingsService } from '../../services/game-settings.service';
import { FourColorDeckService } from './four-color-deck';

export type CardSuit = 'HEARTS' | 'DIAMONDS' | 'CLUBS' | 'SPADES' | string;

export interface CardLike {
  suit: CardSuit;
  value: string;
}

/** Card sizes used around the table. */
export type CardSize = 'board' | 'hero' | 'opponent';

interface SuitSpec {
  /** Suit as the deck's file names spell it: `ace_of_spades.png`. */
  file: string;
  red: boolean;
  label: string;
}

const SUITS: Record<string, SuitSpec> = {
  HEARTS: { file: 'hearts', red: true, label: 'hearts' },
  DIAMONDS: { file: 'diamonds', red: true, label: 'diamonds' },
  CLUBS: { file: 'clubs', red: false, label: 'clubs' },
  SPADES: { file: 'spades', red: false, label: 'spades' },
};

const RANKS: Record<string, string> = {
  TWO: '2', THREE: '3', FOUR: '4', FIVE: '5', SIX: '6', SEVEN: '7',
  EIGHT: '8', NINE: '9', TEN: '10', JACK: 'J', QUEEN: 'Q', KING: 'K', ACE: 'A',
};

/** How the deck's file names spell each rank. */
const RANK_FILE_NAME: Record<string, string> = {
  A: 'ace', '2': '2', '3': '3', '4': '4', '5': '5', '6': '6', '7': '7',
  '8': '8', '9': '9', '10': '10', J: 'jack', Q: 'queen', K: 'king',
};

const CARD_ASSETS = 'assets/cards';

/**
 * Height over width of a card face: the deck's own proportions, 1240 x 1748. The
 * stylesheet's `aspect-ratio` says the same and has to be kept in step.
 */
export const CARD_ASPECT = 1748 / 1240;

/**
 * Card backs, keyed by the colour stored in Settings. The blue one, the default, is
 * TruHoldem's own; the red is the deck's.
 */
export const CARD_BACKS = [
  { name: 'Blue', color: '#1e3a5f', image: `${CARD_ASSETS}/Back-B.png` },
  { name: 'Red', color: '#7f1d1d', image: `${CARD_ASSETS}/Back-R.png` },
] as const;

/** Image for a card face, or null when the card is not one the deck has. */
export function cardImageSrc(card: CardLike | null | undefined): string | null {
  if (!card) return null;
  const suit = SUITS[String(card.suit).toUpperCase()];
  const rank = RANKS[String(card.value).toUpperCase()] ?? String(card.value).toUpperCase();
  const name = RANK_FILE_NAME[rank];
  return suit && name ? `${CARD_ASSETS}/${name}_of_${suit.file}.png` : null;
}

/** Back image for a Settings colour; anything unrecognised gets the blue back. */
export function cardBackSrc(color: string | null | undefined): string {
  const match = CARD_BACKS.find(back => back.color.toLowerCase() === String(color ?? '').toLowerCase());
  return (match ?? CARD_BACKS[0]).image;
}

/**
 * A single playing card.
 *
 * Both faces are images from the deck in `assets/cards`, mounted back to back inside a
 * 3D-transformed shell, so {@link faceUp} animates a genuine flip rather than swapping
 * one picture for another.
 */
@Component({
  selector: 'app-playing-card',
  standalone: true,
  imports: [NgIf],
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

  /** Back colour chosen in Settings; picks which back image is drawn. */
  readonly backColor = input<string>('#1e3a5f');

  /** Adds the winner highlight. */
  readonly highlight = input<boolean>(false);

  /**
   * Drawn faded, for a card that was never really dealt: the rabbit hunt's look at the
   * board a hand that ended early would have had.
   */
  readonly ghost = input<boolean>(false);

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

  readonly isRed = computed(() => this.suitSpec()?.red ?? false);

  private readonly settings = inject(GameSettingsService);
  private readonly fourColor = inject(FourColorDeckService);

  /** The deck's image, or its four-color version when that is chosen in Settings. */
  readonly faceSrc = computed(() => {
    const card = this.card();
    return (this.settings.fourColorDeck() ? this.fourColor.src(card) : null) ?? cardImageSrc(card);
  });

  readonly backSrc = computed(() => cardBackSrc(this.backColor()));

  readonly hostClasses = computed(() => {
    const classes = ['playing-card', `size-${this.size()}`];
    if (this.placeholder()) classes.push('is-placeholder');
    if (!this.faceUp()) classes.push('is-face-down');
    if (this.highlight()) classes.push('is-highlighted');
    if (this.ghost()) classes.push('is-ghost');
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
