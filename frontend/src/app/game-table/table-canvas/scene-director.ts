import { SceneState } from './table-canvas.model';

/**
 * Puts the table's story on the canvas one step at a time.
 *
 * The server sends the table as it now is, and sends it as fast as things happen: on an
 * all-in the turn can arrive while the flop is still turning over, and the next hand can
 * be dealt while the last pot is on its way to the winner. Drawn as they come, those
 * steps land on top of each other. The director holds a step back until the one before
 * it has played out, the way a live client does.
 *
 * Only steps that move the story on are held: a new hand, more of the board, the hand
 * being won. A bet, a fold or the clock is the same chapter and is drawn at once -- unless
 * something is already waiting, when it waits its turn behind it so nothing is drawn out
 * of order.
 *
 * The machine has two states. {@link idle}: the last step has played out, and the next
 * is drawn as it arrives. {@link playing}: a step is still running until `holdUntil`, and
 * what arrives meanwhile is queued. A queue that grows too long, or a step held too long,
 * is given up on and the table put straight at the latest state -- falling behind the
 * server is worse than skipping an animation.
 *
 * Pure TypeScript with an injected clock, so it runs under Jest.
 */

/** Draws a state; returns how many seconds the story it started takes to play out. */
export type ApplyStep = (state: SceneState, animate: boolean) => number;

export interface DirectorClock {
  now(): number;
  setTimeout(run: () => void, ms: number): unknown;
  clearTimeout(handle: unknown): void;
}

export type DirectorPhase = 'idle' | 'playing';

/** Story steps that may wait their turn before the table is put straight instead. */
export const MAX_QUEUED = 3;
/** Longest a step may wait to be drawn, in milliseconds. */
export const MAX_WAIT_MS = 4000;

const browserClock: DirectorClock = {
  now: () => performance.now(),
  setTimeout: (run, ms) => setTimeout(run, ms),
  clearTimeout: handle => clearTimeout(handle as ReturnType<typeof setTimeout>),
};

interface Queued {
  state: SceneState;
  since: number;
}

export class SceneDirector {
  private state: DirectorPhase = 'idle';
  private holdUntil = 0;
  private timer: unknown = null;
  private readonly queue: Queued[] = [];
  private shown: SceneState | null = null;

  constructor(private readonly apply: ApplyStep, private readonly clock: DirectorClock = browserClock) {}

  get phase(): DirectorPhase {
    return this.state;
  }

  /** Steps waiting to be drawn. */
  get pending(): number {
    return this.queue.length;
  }

  /**
   * The table as it now is. With `animate` off the queue is dropped and the table put
   * straight at once: a resize, a table brought back on screen, a resync.
   */
  push(state: SceneState, animate: boolean): void {
    if (!animate) {
      this.snap(state);
      return;
    }
    const now = this.clock.now();
    if (this.queue.length === 0) {
      if (now >= this.holdUntil || storyKey(state) === storyKey(this.shown)) {
        this.run(state);
        return;
      }
    }
    this.enqueue(state, now);
  }

  /** Draws the latest state straight away, without animation, dropping anything queued. */
  flush(): void {
    const last = this.queue[this.queue.length - 1]?.state ?? this.shown;
    if (last) this.snap(last);
  }

  dispose(): void {
    this.cancelTimer();
    this.queue.length = 0;
  }

  private snap(state: SceneState): void {
    this.cancelTimer();
    this.queue.length = 0;
    this.holdUntil = 0;
    this.state = 'idle';
    this.shown = state;
    this.apply(state, false);
  }

  private enqueue(state: SceneState, now: number): void {
    const tail = this.queue[this.queue.length - 1];
    if (tail && storyKey(tail.state) === storyKey(state)) {
      // The same step, a little further on: draw only the later one.
      tail.state = state;
    } else {
      this.queue.push({ state, since: now });
    }
    if (this.queue.length > MAX_QUEUED || now - this.queue[0].since > MAX_WAIT_MS) {
      this.flush();
      return;
    }
    this.schedule();
  }

  private run(state: SceneState): void {
    const hold = Math.max(0, this.apply(state, true) || 0);
    this.shown = state;
    this.holdUntil = Math.max(this.holdUntil, this.clock.now() + hold * 1000);
    this.state = this.clock.now() < this.holdUntil ? 'playing' : 'idle';
    this.schedule();
  }

  /** Wakes when the step being played is done, to draw the next or go idle. */
  private schedule(): void {
    this.cancelTimer();
    const wait = this.holdUntil - this.clock.now();
    if (wait <= 0) {
      this.next();
      return;
    }
    this.timer = this.clock.setTimeout(() => {
      this.timer = null;
      this.next();
    }, wait);
  }

  private next(): void {
    const step = this.queue.shift();
    if (!step) {
      this.state = 'idle';
      return;
    }
    if (this.clock.now() - step.since > MAX_WAIT_MS) {
      this.queue.unshift(step);
      this.flush();
      return;
    }
    this.run(step.state);
  }

  private cancelTimer(): void {
    if (this.timer !== null) this.clock.clearTimeout(this.timer);
    this.timer = null;
  }
}

/**
 * Which chapter of the hand a state is in. Two states with the same key differ only in
 * bets, folds and the clock; a different key is a step that has to play out in order.
 */
export function storyKey(state: SceneState | null): string {
  if (!state) return '';
  return `${state.handNumber}|${state.board.length}|${state.rabbit.length}|${state.secondRun?.length ?? 0}|${state.finished}`;
}
