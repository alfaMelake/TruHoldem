import { Card } from './card';
import { describeBestHand, labelBestHand } from './hand-strength';

/** Shorthand so a test case reads as the cards it is about: `c('AH', 'KH')`. */
const SUITS: Record<string, Card['suit']> = { H: 'HEARTS', D: 'DIAMONDS', C: 'CLUBS', S: 'SPADES' };
const VALUES: Record<string, Card['value']> = {
  '2': 'TWO', '3': 'THREE', '4': 'FOUR', '5': 'FIVE', '6': 'SIX', '7': 'SEVEN',
  '8': 'EIGHT', '9': 'NINE', T: 'TEN', J: 'JACK', Q: 'QUEEN', K: 'KING', A: 'ACE',
};

const c = (...codes: string[]): Card[] =>
  codes.map((code) => new Card(SUITS[code[1]], VALUES[code[0]]));

describe('describeBestHand', () => {
  it('names a pair held in the hole before any board is out', () => {
    expect(describeBestHand(c('KH', 'KS'), [])).toBe('One Pair, Kings');
  });

  it('falls back to the high card pre-flop', () => {
    expect(describeBestHand(c('AH', '7S'), [])).toBe('Ace High');
  });

  it('reads a pair made with the board', () => {
    expect(describeBestHand(c('AH', '9S'), c('9D', '4C', 'KH'))).toBe('One Pair, Nines');
  });

  it('reads two pair, highest first', () => {
    expect(describeBestHand(c('KH', '5S'), c('KD', '5C', 'QH'))).toBe('Two Pair, Kings and Fives');
  });

  it('reads trips', () => {
    expect(describeBestHand(c('QH', 'QS'), c('QD', '4C', '9H'))).toBe('Three of a Kind, Queens');
  });

  it('reads a straight by its top card', () => {
    expect(describeBestHand(c('9H', '8S'), c('7D', '6C', 'TH'))).toBe('Straight, Ten high');
  });

  // The ace plays low here and nowhere else, and the hand is a five-high straight -- not
  // an ace-high anything.
  it('finds the wheel and calls it five high', () => {
    expect(describeBestHand(c('AH', '2S'), c('3D', '4C', '5H'))).toBe('Straight, Five high');
  });

  it('reads a flush by its top card', () => {
    expect(describeBestHand(c('AH', '4H'), c('9H', 'JH', '2H'))).toBe('Flush, Ace high');
  });

  it('reads a full house as the trips full of the pair', () => {
    expect(describeBestHand(c('KH', 'KS'), c('KD', '3C', '3H'))).toBe('Full House, Kings full of Threes');
  });

  // Seven cards can hold two sets of trips; the higher one plays as the trips and the
  // lower is demoted to the pair.
  it('makes a full house out of two sets of trips', () => {
    expect(describeBestHand(c('KH', 'KS'), c('KD', '3C', '3H', '3S', '9D')))
      .toBe('Full House, Kings full of Threes');
  });

  it('reads quads', () => {
    expect(describeBestHand(c('9H', '9S'), c('9D', '9C', '2H'))).toBe('Four of a Kind, Nines');
  });

  it('reads a straight flush', () => {
    expect(describeBestHand(c('9H', '8H'), c('7H', '6H', '5H'))).toBe('Straight Flush, Nine high');
  });

  it('reads the royal', () => {
    expect(describeBestHand(c('AH', 'KH'), c('QH', 'JH', 'TH'))).toBe('Royal Flush');
  });

  // Five in a row and five of a suit, but not the same five cards: that is a flush and a
  // straight, and neither of them is a straight flush.
  it('does not mistake a straight alongside a flush for a straight flush', () => {
    // The straight runs 9-8-7-6-5 but the nine is a spade, so the flush is the five
    // hearts and its top card is the eight.
    expect(describeBestHand(c('9S', '8H'), c('7H', '6H', '5H', '2H'))).toBe('Flush, Eight high');
  });

  it('prefers the flush over the lower hands it contains', () => {
    expect(describeBestHand(c('AH', 'KH'), c('9H', '9S', '2H', '5H'))).toBe('Flush, Ace high');
  });

  it('says nothing when there is nothing to describe', () => {
    expect(describeBestHand([], [])).toBeNull();
    expect(describeBestHand(undefined, undefined)).toBeNull();
  });
});

// The same hands, in the few letters a box under a nameplate has room for.
describe('labelBestHand', () => {
  it('names every kind of hand', () => {
    expect(labelBestHand(c('AH', '7S'), [])).toBe('High Card A');
    expect(labelBestHand(c('TH', 'TS'), [])).toBe("Pair of 10's");
    expect(labelBestHand(c('KH', '5S'), c('KD', '5C', 'QH'))).toBe("Two Pair K's and 5's");
    expect(labelBestHand(c('QH', 'QS'), c('QD', '4C', '9H'))).toBe('Three of a Kind Q');
    expect(labelBestHand(c('9H', '8S'), c('7D', '6C', 'TH'))).toBe('Straight 10 high');
    expect(labelBestHand(c('AH', '4H'), c('9H', 'JH', '2H'))).toBe('Flush A high');
    expect(labelBestHand(c('4H', '4C'), c('3C', 'AS', 'AC', 'AD'))).toBe("Full House A's and 4's");
    expect(labelBestHand(c('AH', 'JS'), c('3C', '4S', 'AS', 'AC', 'AD'))).toBe('Four of a Kind A');
    expect(labelBestHand(c('9H', '8H'), c('7H', '6H', '5H'))).toBe('Straight Flush 9');
    expect(labelBestHand(c('AH', 'KH'), c('QH', 'JH', 'TH'))).toBe('Royal Flush');
  });

  it('names the best two of three pairs', () => {
    expect(labelBestHand(c('KH', '5S'), c('KD', '5C', '9H', '9S', '2D'))).toBe("Two Pair K's and 9's");
  });

  it('says nothing when there is nothing to name', () => {
    expect(labelBestHand([], [])).toBeNull();
    expect(labelBestHand(undefined, undefined)).toBeNull();
  });
});
