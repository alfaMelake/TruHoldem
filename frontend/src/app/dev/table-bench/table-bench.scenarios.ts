import { CardLike } from '../../shared/playing-card/playing-card.component';
import { SceneSeat, SceneState } from '../../game-table/table-canvas/table-canvas.model';

/**
 * Scripted hands for the table bench: each a run of table states and when they arrive,
 * as the server would send them. They exist to put the canvas through what is hard to
 * catch at a live table -- a board run out in a burst, a split pot, the next hand dealt
 * on top of the last one's pot -- without a backend or other players.
 */

export interface BenchStep {
  /** Milliseconds after the scenario starts. */
  at: number;
  state: SceneState;
  /** What the step is, shown while it plays. */
  note: string;
}

export interface BenchScenario {
  id: string;
  name: string;
  steps: BenchStep[];
}

const NAMES = ['you', 'ana', 'ben', 'cleo', 'dev', 'eli'];
export const BENCH_SEATS = NAMES.length;

const c = (value: string, suit: string): CardLike => ({ value, suit });

interface SeatPatch {
  cards?: (CardLike | null)[];
  bet?: number;
  folded?: boolean;
  winner?: boolean;
  highlight?: boolean;
}

/** Builds a scenario's states one change at a time, as the hand goes. */
class Hand {
  private state: SceneState;
  readonly steps: BenchStep[] = [];
  private clock = 0;

  constructor(handNumber: number, hero: (CardLike | null)[], players: number, bigBlind = 20) {
    const seats: SceneSeat[] = NAMES.slice(0, players).map((name, seat) => ({
      id: name,
      seat,
      hero: seat === 0,
      cards: seat === 0 ? hero : [null, null],
      bet: 0,
      shown: 0,
      folded: false,
      dim: 1,
      winner: false,
      highlight: false,
    }));
    this.state = {
      handNumber,
      finished: false,
      pot: 0,
      winningAmount: 0,
      board: [],
      rabbit: [],
      dealerId: NAMES[players - 1],
      backColor: '#1e3a5f',
      seatCount: BENCH_SEATS,
      smallBlind: bigBlind / 2,
      bigBlind,
      fourColor: false,
      seats,
    };
  }

  /** The next state, `after` milliseconds after the last. */
  step(after: number, note: string, change: (state: SceneState) => SceneState): this {
    this.clock += after;
    this.state = change(this.state);
    this.steps.push({ at: this.clock, state: this.state, note });
    return this;
  }

  deal(after = 0): this {
    return this.step(after, 'Deal and post blinds', s => this.withBets(s, { ana: 10, ben: 20 }));
  }

  bets(after: number, note: string, bets: Record<string, number>, folds: string[] = []): this {
    return this.step(after, note, s => this.withBets(s, bets, folds));
  }

  /** The betting round is over: bets go into the pot, and `cards` join the board. */
  street(after: number, note: string, cards: CardLike[]): this {
    return this.step(after, note, s => ({
      ...s,
      board: [...s.board, ...cards],
      seats: s.seats.map(seat => ({ ...seat, bet: 0 })),
    }));
  }

  /** The hand is over: `shown` turn their cards over and `winners` take the pot. */
  finish(after: number, winners: string[], shown: Record<string, CardLike[]> = {}, note = 'Showdown'): this {
    return this.step(after, note, s => ({
      ...s,
      finished: true,
      // As the server sends it: the pot zeroed, what it was worth carried separately.
      pot: 0,
      winningAmount: s.pot,
      seats: s.seats.map(seat => ({
        ...seat,
        bet: 0,
        cards: shown[seat.id] ?? (seat.folded ? [] : seat.cards),
        winner: winners.includes(seat.id),
        highlight: winners.includes(seat.id) && (!!shown[seat.id] || seat.hero),
      })),
    }));
  }

  /** Sets each named seat's bet, and folds any listed; the pot counts every chip bet. */
  private withBets(s: SceneState, bets: Record<string, number>, folds: string[] = []): SceneState {
    let added = 0;
    const seats = s.seats.map(seat => {
      const patch: SeatPatch = {};
      if (seat.id in bets) {
        added += Math.max(0, bets[seat.id] - seat.bet);
        patch.bet = bets[seat.id];
      }
      if (folds.includes(seat.id)) {
        patch.folded = true;
        patch.cards = [];
      }
      const next = { ...seat, ...patch };
      return { ...next, dim: next.folded ? (next.hero ? 0.7 : 0.45) : 1 };
    });
    return { ...s, pot: s.pot + added, seats };
  }
}

function fullHand(): BenchScenario {
  const hand = new Hand(1, [c('ACE', 'SPADES'), c('KING', 'SPADES')], 6)
    .deal()
    .bets(900, 'Raise and calls', { you: 60, ana: 60, ben: 60 }, ['cleo', 'dev', 'eli'])
    .street(1200, 'Flop', [c('QUEEN', 'SPADES'), c('SEVEN', 'HEARTS'), c('TWO', 'SPADES')])
    .bets(2200, 'Bet and call', { ana: 120, ben: 0, you: 120 }, ['ben'])
    .street(900, 'Turn', [c('NINE', 'DIAMONDS')])
    .bets(1700, 'Bet and call', { ana: 300, you: 300 })
    .street(900, 'River', [c('JACK', 'SPADES')])
    .finish(1800, ['you'], { you: [c('ACE', 'SPADES'), c('KING', 'SPADES')], ana: [c('QUEEN', 'CLUBS'), c('QUEEN', 'DIAMONDS')] });
  return { id: 'full-hand', name: 'Full hand to showdown', steps: hand.steps };
}

/** An all-in before the flop, and the whole board sent in a burst: the director's case. */
function runoutBurst(): BenchScenario {
  const hand = new Hand(2, [c('TEN', 'HEARTS'), c('TEN', 'CLUBS')], 3)
    .deal()
    .bets(900, 'All in and call', { you: 1000, ana: 1000 }, ['ben'])
    .step(700, 'Hands shown for the run-out', s => ({
      ...s,
      seats: s.seats.map(seat => (seat.id === 'ana' ? { ...seat, cards: [c('ACE', 'CLUBS'), c('KING', 'DIAMONDS')] } : seat)),
    }))
    .street(150, 'Flop', [c('ACE', 'HEARTS'), c('FOUR', 'CLUBS'), c('TEN', 'DIAMONDS')])
    .street(150, 'Turn', [c('SIX', 'SPADES')])
    .street(150, 'River', [c('KING', 'HEARTS')])
    .finish(150, ['you'], {
      you: [c('TEN', 'HEARTS'), c('TEN', 'CLUBS')],
      ana: [c('ACE', 'CLUBS'), c('KING', 'DIAMONDS')],
    }, 'Result, sent with the river');
  return { id: 'runout-burst', name: 'All-in run-out in a burst', steps: hand.steps };
}

function splitPot(): BenchScenario {
  const hand = new Hand(3, [c('ACE', 'DIAMONDS'), c('QUEEN', 'CLUBS')], 4)
    .deal()
    .bets(800, 'Calls', { you: 20, ana: 20, ben: 20, cleo: 20 })
    .street(900, 'Flop', [c('ACE', 'CLUBS'), c('QUEEN', 'HEARTS'), c('FIVE', 'SPADES')])
    .bets(1800, 'Bet, call, folds', { ana: 80, you: 80 }, ['ben', 'cleo'])
    .street(900, 'Turn', [c('THREE', 'DIAMONDS')])
    .street(1600, 'River', [c('TWO', 'HEARTS')])
    .finish(1500, ['you', 'ana'], {
      you: [c('ACE', 'DIAMONDS'), c('QUEEN', 'CLUBS')],
      ana: [c('ACE', 'HEARTS'), c('QUEEN', 'SPADES')],
    }, 'Split pot');
  return { id: 'split-pot', name: 'Split pot', steps: hand.steps };
}

function foldAround(): BenchScenario {
  const hand = new Hand(4, [c('SEVEN', 'CLUBS'), c('TWO', 'DIAMONDS')], 6)
    .deal()
    .bets(700, 'Raise', { cleo: 60 })
    .bets(500, 'Everyone folds', {}, ['dev', 'eli', 'you', 'ana', 'ben'])
    .finish(300, ['cleo'], {}, 'Won without a showdown');
  return { id: 'fold-around', name: 'Everyone folds', steps: hand.steps };
}

/** The next hand dealt while the last pot is still in the air. */
function backToBack(): BenchScenario {
  const first = new Hand(5, [c('JACK', 'HEARTS'), c('JACK', 'DIAMONDS')], 4)
    .deal()
    .bets(700, 'All in and call', { you: 400, ben: 400 }, ['ana', 'cleo'])
    .street(600, 'Board', [c('TWO', 'CLUBS'), c('NINE', 'SPADES'), c('KING', 'HEARTS'), c('FOUR', 'DIAMONDS'), c('JACK', 'CLUBS')])
    .finish(100, ['you'], { you: [c('JACK', 'HEARTS'), c('JACK', 'DIAMONDS')], ben: [c('KING', 'CLUBS'), c('QUEEN', 'CLUBS')] });
  const last = first.steps[first.steps.length - 1].at;
  const second = new Hand(6, [c('FIVE', 'SPADES'), c('SIX', 'SPADES')], 4).deal();
  return {
    id: 'back-to-back',
    name: 'Next hand on top of the pot',
    steps: [
      ...first.steps,
      ...second.steps.map(step => ({ ...step, at: last + 300 + step.at, note: 'Next hand, 300 ms later' })),
    ],
  };
}

function bigPot(): BenchScenario {
  const hand = new Hand(7, [c('ACE', 'HEARTS'), c('ACE', 'CLUBS')], 3, 10)
    .deal()
    .bets(800, 'Shove and call', { you: 2500, ana: 2500 }, ['ben'])
    .street(900, 'Board', [c('ACE', 'DIAMONDS'), c('EIGHT', 'CLUBS'), c('THREE', 'HEARTS'), c('TEN', 'SPADES'), c('FIVE', 'CLUBS')])
    .finish(2600, ['you'], { you: [c('ACE', 'HEARTS'), c('ACE', 'CLUBS')], ana: [c('KING', 'HEARTS'), c('KING', 'CLUBS')] }, 'A pot of 500 big blinds');
  return { id: 'big-pot', name: 'Big pot', steps: hand.steps };
}

export const BENCH_SCENARIOS: BenchScenario[] = [fullHand(), runoutBurst(), splitPot(), foldAround(), backToBack(), bigPot()];
