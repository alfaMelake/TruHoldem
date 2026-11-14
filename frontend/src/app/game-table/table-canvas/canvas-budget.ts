/**
 * How many tables may hold a WebGL canvas at once.
 *
 * Every canvas is its own WebGL context, and a browser keeps only so many: past its limit
 * (as few as eight on some phones) it silently takes the oldest one away. Six open tables
 * would sit close to that, so the tables share a budget instead. A table asks for a canvas
 * when it comes on screen; if the budget is spent, the table that has been out of sight
 * longest gives its canvas up and goes back to drawing in HTML -- unseen, behind its tab --
 * until it is brought back and asks again.
 *
 * Nothing here touches the DOM or Pixi, so it runs under Jest.
 */

export const MAX_LIVE_CANVASES = 4;

export interface CanvasLease {
  /** On screen or not. A lease on screen is never taken back. */
  setActive(active: boolean): void;
  release(): void;
}

interface Holder {
  active: boolean;
  /** When it was last on screen, for picking the one longest out of sight. */
  seen: number;
  evict: () => void;
}

export class CanvasBudget {
  private readonly holders = new Set<Holder>();
  private tick = 0;

  constructor(private readonly limit = MAX_LIVE_CANVASES) {}

  get size(): number {
    return this.holders.size;
  }

  /**
   * A canvas for a table on screen, or null when every canvas is on a table that is on
   * screen too. `evict` is called if the canvas is later needed elsewhere; the lease is
   * gone by then and needs no releasing.
   */
  acquire(evict: () => void): CanvasLease | null {
    if (this.holders.size >= this.limit) {
      let oldest: Holder | null = null;
      for (const holder of this.holders) {
        if (!holder.active && (!oldest || holder.seen < oldest.seen)) oldest = holder;
      }
      if (!oldest) return null;
      this.holders.delete(oldest);
      oldest.evict();
    }

    const holder: Holder = { active: true, seen: ++this.tick, evict };
    this.holders.add(holder);
    return {
      setActive: active => {
        holder.active = active;
        holder.seen = ++this.tick;
      },
      release: () => {
        this.holders.delete(holder);
      },
    };
  }
}

/** The one budget every table on the page draws from. */
export const canvasBudget = new CanvasBudget();
