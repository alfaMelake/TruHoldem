import { DirectorClock, MAX_QUEUED, MAX_WAIT_MS, SceneDirector, storyKey } from './scene-director';
import { SceneState } from './table-canvas.model';

/** A clock the test moves by hand. */
class FakeClock implements DirectorClock {
  time = 0;
  private timers: { at: number; run: () => void; id: number }[] = [];
  private nextId = 1;

  now(): number {
    return this.time;
  }

  setTimeout(run: () => void, ms: number): unknown {
    const id = this.nextId++;
    this.timers.push({ at: this.time + ms, run, id });
    return id;
  }

  clearTimeout(handle: unknown): void {
    this.timers = this.timers.filter(timer => timer.id !== handle);
  }

  advance(ms: number): void {
    const until = this.time + ms;
    for (;;) {
      const due = this.timers.filter(timer => timer.at <= until).sort((a, b) => a.at - b.at)[0];
      if (!due) break;
      this.timers = this.timers.filter(timer => timer !== due);
      this.time = due.at;
      due.run();
    }
    this.time = until;
  }
}

function table(patch: Partial<SceneState> = {}): SceneState {
  return {
    handNumber: 1,
    finished: false,
    pot: 30,
    winningAmount: 0,
    board: [],
    rabbit: [],
    dealerId: null,
    backColor: '#1e3a5f',
    seatCount: 6,
    smallBlind: 10,
    bigBlind: 20,
    fourColor: false,
    seats: [],
    ...patch,
  };
}

const flop = [
  { value: 'ACE', suit: 'HEARTS' },
  { value: 'TWO', suit: 'CLUBS' },
  { value: 'NINE', suit: 'SPADES' },
];
const turn = [...flop, { value: 'KING', suit: 'DIAMONDS' }];
const river = [...turn, { value: 'FIVE', suit: 'HEARTS' }];

describe('SceneDirector', () => {
  let clock: FakeClock;
  let drawn: { state: SceneState; animate: boolean }[];
  let holds: Map<string, number>;
  let director: SceneDirector;

  beforeEach(() => {
    clock = new FakeClock();
    drawn = [];
    holds = new Map();
    // Each step holds the table for however long the test says its story runs.
    director = new SceneDirector((state, animate) => {
      drawn.push({ state, animate });
      return holds.get(storyKey(state)) ?? 0;
    }, clock);
  });

  it('draws a step at once when nothing is playing', () => {
    director.push(table(), true);
    expect(drawn.length).toBe(1);
    expect(director.phase).toBe('idle');
  });

  it('holds the turn back until the flop has played out', () => {
    const flopped = table({ board: flop });
    holds.set(storyKey(flopped), 1.2);
    director.push(flopped, true);
    expect(director.phase).toBe('playing');

    director.push(table({ board: turn }), true);
    expect(drawn.length).toBe(1);
    expect(director.pending).toBe(1);

    clock.advance(1199);
    expect(drawn.length).toBe(1);
    clock.advance(1);
    expect(drawn.map(step => step.state.board.length)).toEqual([3, 4]);
    expect(director.phase).toBe('idle');
  });

  it('plays a burst of streets in order, one after another', () => {
    for (const board of [flop, turn, river]) holds.set(storyKey(table({ board })), 1);
    director.push(table({ board: flop }), true);
    director.push(table({ board: turn }), true);
    director.push(table({ board: river }), true);

    expect(drawn.length).toBe(1);
    clock.advance(1000);
    expect(drawn.length).toBe(2);
    clock.advance(1000);
    expect(drawn.map(step => step.state.board.length)).toEqual([3, 4, 5]);
  });

  it('draws a bet at once while a step plays, since it moves no story on', () => {
    const flopped = table({ board: flop });
    holds.set(storyKey(flopped), 1.2);
    director.push(flopped, true);
    director.push(table({ board: flop, pot: 90 }), true);

    expect(drawn.map(step => step.state.pot)).toEqual([30, 90]);
    expect(director.pending).toBe(0);
  });

  it('keeps a bet behind a step already waiting, so nothing is drawn out of order', () => {
    holds.set(storyKey(table({ board: flop })), 1);
    director.push(table({ board: flop }), true);
    director.push(table({ board: turn }), true);
    director.push(table({ board: turn, pot: 200 }), true);

    // The bet on the turn replaces the waiting turn rather than queueing behind it.
    expect(director.pending).toBe(1);
    clock.advance(1000);
    expect(drawn.map(step => [step.state.board.length, step.state.pot])).toEqual([[3, 30], [4, 200]]);
  });

  it('holds the next hand back until the last pot has been pushed', () => {
    const won = table({ board: river, finished: true });
    holds.set(storyKey(won), 2);
    director.push(won, true);
    director.push(table({ handNumber: 2 }), true);

    clock.advance(1500);
    expect(drawn.length).toBe(1);
    clock.advance(500);
    expect(drawn[1].state.handNumber).toBe(2);
  });

  it('gives up and puts the table straight when too many steps are waiting', () => {
    holds.set(storyKey(table({ board: flop })), 5);
    director.push(table({ board: flop }), true);
    director.push(table({ board: turn }), true);
    director.push(table({ board: river }), true);
    director.push(table({ board: river, finished: true }), true);
    expect(director.pending).toBe(MAX_QUEUED);
    expect(drawn.length).toBe(1);

    director.push(table({ handNumber: 2 }), true);

    expect(drawn.length).toBe(2);
    expect(drawn[1].animate).toBe(false);
    expect(drawn[1].state.handNumber).toBe(2);
    expect(director.pending).toBe(0);
  });

  it('gives up on a step held too long', () => {
    holds.set(storyKey(table({ board: flop })), 60);
    director.push(table({ board: flop }), true);
    director.push(table({ board: turn }), true);

    clock.advance(MAX_WAIT_MS + 1);
    director.push(table({ board: river }), true);

    const last = drawn[drawn.length - 1];
    expect(last.animate).toBe(false);
    expect(last.state.board.length).toBe(5);
  });

  it('drops the queue and draws straight away when told not to animate', () => {
    holds.set(storyKey(table({ board: flop })), 3);
    director.push(table({ board: flop }), true);
    director.push(table({ board: turn }), true);
    director.push(table({ board: river }), false);

    expect(drawn.map(step => [step.state.board.length, step.animate])).toEqual([[3, true], [5, false]]);
    expect(director.pending).toBe(0);
    expect(director.phase).toBe('idle');
    clock.advance(5000);
    expect(drawn.length).toBe(2);
  });

  it('draws nothing more once disposed', () => {
    holds.set(storyKey(table({ board: flop })), 1);
    director.push(table({ board: flop }), true);
    director.push(table({ board: turn }), true);
    director.dispose();
    clock.advance(2000);
    expect(drawn.length).toBe(1);
  });
});

describe('storyKey', () => {
  it('ignores bets and the pot, and changes with the hand, the board and the result', () => {
    expect(storyKey(table({ pot: 10 }))).toBe(storyKey(table({ pot: 500 })));
    expect(storyKey(table())).not.toBe(storyKey(table({ handNumber: 2 })));
    expect(storyKey(table())).not.toBe(storyKey(table({ board: flop })));
    expect(storyKey(table())).not.toBe(storyKey(table({ finished: true })));
  });

  it("makes each street of a second run a step of its own", () => {
    const ran = table({ board: river });
    expect(storyKey(ran)).toBe(storyKey(table({ board: river, secondRun: [] })));
    expect(storyKey(ran)).not.toBe(storyKey(table({ board: river, secondRun: [{ value: 'TWO', suit: 'CLUBS' }] })));
  });
});
