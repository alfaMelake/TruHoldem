import { Card } from './card';

/**
 * Names the best poker hand a player currently holds.
 *
 * <p>This is a reading aid, not a ruling. The server decides who wins a pot and says so
 * in its own words; this exists so a player can see what they are holding while the hand
 * is still being played, when the server has deliberately told them nothing about it --
 * the whole point of hiding hole cards is that nobody, including you, gets a running
 * commentary on anyone else's. Everything needed is already in the browser: your two
 * cards and the board.
 *
 * <p>It evaluates whatever it is given, from two cards up to seven, so it can speak
 * pre-flop ("Ace High", "One Pair, Kings") as well as after the board is out. A hand of
 * fewer than five cards simply cannot be a straight or a flush, and the checks below fall
 * out that way on their own rather than needing to be special-cased.
 */

const RANK_ORDER: Record<Card['value'], number> = {
  TWO: 2, THREE: 3, FOUR: 4, FIVE: 5, SIX: 6, SEVEN: 7, EIGHT: 8,
  NINE: 9, TEN: 10, JACK: 11, QUEEN: 12, KING: 13, ACE: 14,
};

/** Singular and plural names per rank, e.g. 6 -> ['Six', 'Sixes']. */
const RANK_NAMES: Record<number, [string, string]> = {
  2: ['Two', 'Twos'],
  3: ['Three', 'Threes'],
  4: ['Four', 'Fours'],
  5: ['Five', 'Fives'],
  6: ['Six', 'Sixes'],
  7: ['Seven', 'Sevens'],
  8: ['Eight', 'Eights'],
  9: ['Nine', 'Nines'],
  10: ['Ten', 'Tens'],
  11: ['Jack', 'Jacks'],
  12: ['Queen', 'Queens'],
  13: ['King', 'Kings'],
  14: ['Ace', 'Aces'],
};

const one = (rank: number): string => RANK_NAMES[rank]?.[0] ?? '?';
const many = (rank: number): string => RANK_NAMES[rank]?.[1] ?? '?';

/** A hand by its kind, and the ranks that make it, the most telling first. */
interface BestHand {
  kind:
    | 'royal-flush' | 'straight-flush' | 'quads' | 'full-house' | 'flush'
    | 'straight' | 'trips' | 'two-pair' | 'pair' | 'high-card';
  ranks: number[];
}

/**
 * Describes the best hand available from these cards, or null if there is nothing to
 * describe yet.
 *
 * @param hole  the player's own cards
 * @param board the community cards, which may be empty
 */
export function describeBestHand(hole: Card[] | undefined, board: Card[] | undefined): string | null {
  const best = bestHand(hole, board);
  if (!best) return null;

  const [first, second] = best.ranks;
  switch (best.kind) {
    case 'royal-flush': return 'Royal Flush';
    case 'straight-flush': return `Straight Flush, ${one(first)} high`;
    case 'quads': return `Four of a Kind, ${many(first)}`;
    case 'full-house': return `Full House, ${many(first)} full of ${many(second)}`;
    case 'flush': return `Flush, ${one(first)} high`;
    case 'straight': return `Straight, ${one(first)} high`;
    case 'trips': return `Three of a Kind, ${many(first)}`;
    case 'two-pair': return `Two Pair, ${many(first)} and ${many(second)}`;
    case 'pair': return `One Pair, ${many(first)}`;
    case 'high-card': return `${one(first)} High`;
  }
}

/** The same, in as few letters as a box under a nameplate has room for. */
export function labelBestHand(hole: Card[] | undefined, board: Card[] | undefined): string | null {
  const best = bestHand(hole, board);
  if (!best) return null;

  const [first, second] = best.ranks.map(short);
  switch (best.kind) {
    case 'royal-flush': return 'Royal Flush';
    case 'straight-flush': return `Straight Flush ${first}`;
    case 'quads': return `Four of a Kind ${first}`;
    case 'full-house': return `Full House ${first}'s and ${second}'s`;
    case 'flush': return `Flush ${first} high`;
    case 'straight': return `Straight ${first} high`;
    case 'trips': return `Three of a Kind ${first}`;
    case 'two-pair': return `Two Pair ${first}'s and ${second}'s`;
    case 'pair': return `Pair of ${first}'s`;
    case 'high-card': return `High Card ${first}`;
  }
}

/** A rank as a card prints it: A, K, Q, J, 10, 9. */
const short = (rank: number): string =>
  ({ 14: 'A', 13: 'K', 12: 'Q', 11: 'J' } as Record<number, string>)[rank] ?? String(rank);

function bestHand(hole: Card[] | undefined, board: Card[] | undefined): BestHand | null {
  const cards = [...(hole ?? []), ...(board ?? [])].filter(Boolean);
  if (cards.length < 2) return null;

  const ranks = cards.map((c) => RANK_ORDER[c.value]).filter((r) => !!r);
  if (ranks.length < 2) return null;

  // Rank -> how many of it we hold, biggest count first and biggest rank breaking ties,
  // which is the order every "pair of kings and fives" style description is read in.
  const counts = new Map<number, number>();
  for (const rank of ranks) counts.set(rank, (counts.get(rank) ?? 0) + 1);

  const byCount = [...counts.entries()].sort((a, b) => b[1] - a[1] || b[0] - a[0]);
  const quads = byCount.filter(([, n]) => n === 4).map(([r]) => r);
  const trips = byCount.filter(([, n]) => n === 3).map(([r]) => r);
  const pairs = byCount.filter(([, n]) => n === 2).map(([r]) => r);

  const flushSuit = findFlushSuit(cards);
  const flushRanks = flushSuit
    ? cards.filter((c) => c.suit === flushSuit).map((c) => RANK_ORDER[c.value])
    : [];

  // A straight flush has to be a straight among the flushing suit alone -- five cards in
  // a row spread across two suits is neither hand.
  const straightFlushHigh = flushSuit ? highestStraight(flushRanks) : null;
  if (straightFlushHigh) {
    return straightFlushHigh === RANK_ORDER.ACE
      ? { kind: 'royal-flush', ranks: [] }
      : { kind: 'straight-flush', ranks: [straightFlushHigh] };
  }

  if (quads.length) return { kind: 'quads', ranks: [quads[0]] };

  // Two sets of trips make a full house out of the higher set and a pair from the lower.
  if (trips.length >= 2) return { kind: 'full-house', ranks: [trips[0], trips[1]] };
  if (trips.length && pairs.length) return { kind: 'full-house', ranks: [trips[0], pairs[0]] };

  if (flushSuit) return { kind: 'flush', ranks: [Math.max(...flushRanks)] };

  const straightHigh = highestStraight(ranks);
  if (straightHigh) return { kind: 'straight', ranks: [straightHigh] };

  if (trips.length) return { kind: 'trips', ranks: [trips[0]] };
  if (pairs.length >= 2) return { kind: 'two-pair', ranks: [pairs[0], pairs[1]] };
  if (pairs.length) return { kind: 'pair', ranks: [pairs[0]] };

  return { kind: 'high-card', ranks: [Math.max(...ranks)] };
}

/** The suit we hold five or more of, if any. */
function findFlushSuit(cards: Card[]): Card['suit'] | null {
  const bySuit = new Map<Card['suit'], number>();
  for (const card of cards) bySuit.set(card.suit, (bySuit.get(card.suit) ?? 0) + 1);

  for (const [suit, count] of bySuit) {
    if (count >= 5) return suit;
  }
  return null;
}

/**
 * The top card of the highest five-in-a-row among these ranks, or null for none.
 *
 * <p>The ace is counted as a one as well as its usual high self, so A-2-3-4-5 is found
 * and reported as a five-high straight, which is what it is.
 */
function highestStraight(ranks: number[]): number | null {
  const present = new Set(ranks);
  if (present.has(RANK_ORDER.ACE)) present.add(1);

  for (let high = RANK_ORDER.ACE; high >= 5; high--) {
    if ([0, 1, 2, 3, 4].every((step) => present.has(high - step))) {
      return high;
    }
  }
  return null;
}
