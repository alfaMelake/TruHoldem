import { CardLike } from '../../shared/playing-card/playing-card.component';

/**
 * What the canvas draws, and where.
 *
 * The canvas is a renderer, not a second copy of the table's rules: the table component
 * decides what is on the felt (which cards a seat shows, who has the button) and hands
 * it over as a {@link SceneState}; the DOM decides where everything goes, measured into
 * {@link SceneAnchors}. Nothing in this file touches Pixi, so it is safe to load anywhere
 * -- including under Jest, which has no WebGL.
 */

/** One seat as the canvas draws it. */
export interface SceneSeat {
  /** The player's id, which is how a seat is followed from one update to the next. */
  id: string;
  /** The seat's own number, which sets the order cards are dealt in. */
  seat: number;
  hero: boolean;
  /** Hole cards as drawn: a card face up, or null for a back. Empty draws none. */
  cards: (CardLike | null)[];
  /** Chips in front of the seat this betting round. */
  bet: number;
  /**
   * Which of its cards the table has been shown, a bit per card. Your own stand a little
   * higher when shown; the DOM places them, and this is here so the change is redrawn.
   */
  shown: number;
  folded: boolean;
  /** Opacity the seat is drawn at, matching the DOM's for a folded or sat-out seat. */
  dim: number;
  /** Took a share of the pot just decided. */
  winner: boolean;
  /** Its cards are the winning hand, and get the gold edge. */
  highlight: boolean;
}

export interface SceneState {
  /** Changes when a new hand is dealt, which clears the felt. */
  handNumber: number | null;
  finished: boolean;
  /** The whole pot, including chips still in front of the seats. */
  pot: number;
  /** What the hand just finished was worth, sent separately from the zeroed pot. */
  winningAmount: number;
  board: CardLike[];
  /** The rabbit hunt's cards, drawn faded after the board. */
  rabbit: CardLike[];
  /**
   * Run twice: the second run's own cards, once it is being dealt -- each drawn under the
   * first run's card in its place. Empty, or absent, when the board runs once.
   */
  secondRun?: CardLike[];
  dealerId: string | null;
  backColor: string;
  /** Seats the table has, to count round from the button when dealing. */
  seatCount: number;
  /** The small blind, whose bet is drawn as one red chip; 0 when unknown. */
  smallBlind: number;
  /**
   * The big blind, which says how big a pot is for this table and whose bet is drawn as
   * two red chips; 0 when unknown.
   */
  bigBlind: number;
  /** Diamonds blue and clubs green. */
  fourColor: boolean;
  seats: SceneSeat[];
}

/**
 * A moment in the table's animation that has a sound: the deck shuffled as a hand starts,
 * each card dealt to a seat, the flop put down, a turn or river card put down (`board`),
 * and chips moving -- blinds going in, bets swept into the pot, the pot pushed to the
 * winner. Sent as the animation reaches it, so the sound lands with the card rather than
 * with the update.
 */
export type TableCue = 'shuffle' | 'deal' | 'flop' | 'board' | 'chips';

/** A box in canvas pixels: its centre, its unrotated size, and its rotation in radians. */
export interface Box {
  x: number;
  y: number;
  w: number;
  h: number;
  rotation: number;
}

export interface SeatAnchors {
  avatar: Box;
  /** One per hole card the DOM lays out for this seat, in order. */
  cards: Box[];
  /** The slot the seat's chips sit in, when it has a bet. */
  bet: Box | null;
  /** Where the dealer button sits, on the seat that has it. */
  dealer: Box | null;
}

export interface SceneAnchors {
  width: number;
  height: number;
  /** The middle of the board, where cards are dealt from and mucked to. */
  centre: { x: number; y: number };
  /** The board's cards in order: the community cards, then any rabbit cards, then any second run's. */
  board: Box[];
  /** The pot's label, over the board. */
  pot: Box | null;
  /** Where the chips already in the pot stand, under the board, while there are any. */
  pile: Box | null;
  seats: Map<string, SeatAnchors>;
}

/** A card's identity: rank and suit, never object identity, which every update renews. */
export function cardKey(card: CardLike | null | undefined): string {
  return card ? `${card.value}-${card.suit}`.toUpperCase() : 'back';
}

// ------------------------------------------------------------------- chips --

/**
 * Chip values, smallest first. Absolute chip amounts rather than multiples of the blind,
 * so the same bet is the same colours at every table, as real chips are.
 */
export const CHIP_DENOMINATIONS = [1, 5, 25, 100, 500, 1_000, 5_000, 25_000, 100_000, 500_000, 1_000_000] as const;

/**
 * Chips needed for an amount, fewest first: the largest that fit, then the next, and so
 * on. Amounts are whole chips at the server; anything after the point is dropped.
 */
export function chipBreakdown(amount: number): number[] {
  let left = Math.floor(Math.max(0, amount));
  const chips: number[] = [];
  for (let i = CHIP_DENOMINATIONS.length - 1; i >= 0 && left > 0; i--) {
    const value = CHIP_DENOMINATIONS[i];
    const count = Math.floor(left / value);
    for (let n = 0; n < count; n++) chips.push(value);
    left -= count * value;
  }
  return chips;
}

/**
 * The amount as stacks to draw: one column per denomination, largest first, each at
 * most `perColumn` high. When there are more denominations than `maxColumns`, the
 * smallest share the last column -- a stack drawn a few chips short reads as the same
 * stack, while one spilling across the felt does not.
 */
export function chipColumns(amount: number, perColumn = 6, maxColumns = 3): number[][] {
  const columns: number[][] = [];
  for (const chip of chipBreakdown(amount)) {
    const last = columns[columns.length - 1];
    if (last && last[0] === chip) {
      last.push(chip);
    } else if (columns.length < maxColumns) {
      columns.push([chip]);
    } else {
      last.push(chip);
    }
  }
  return columns.map(column => column.slice(0, perColumn));
}

/** A table's blinds, in chips; 0 when unknown. */
export interface Blinds {
  small: number;
  big: number;
}

/** The chip the blinds are put in with: the red one. */
export const BLIND_CHIP = 5;

/**
 * A bet as it stands on its amount: a single column while it is only a few chips, and
 * once it is more, its biggest chips in one column with all the rest in a second beside
 * it, rather than one tall column of everything.
 *
 * <p>The blinds are the exception: whatever the stakes, a bet of the small blind is one
 * red chip and a bet of the big blind two, so the blinds read the same at every table
 * rather than as however many chips their amounts happen to come to.
 */
export function betColumns(amount: number, blinds: Blinds | null = null, perColumn = 5, oneColumnUpTo = 3): number[][] {
  if (blinds && amount > 0) {
    if (amount === blinds.small) return [[BLIND_CHIP]];
    if (amount === blinds.big) return [[BLIND_CHIP, BLIND_CHIP]];
  }
  const single = chipBreakdown(amount).length <= oneColumnUpTo;
  return chipColumns(amount, perColumn, single ? 1 : 2);
}
