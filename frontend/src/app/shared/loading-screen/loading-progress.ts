import { Injectable } from '@angular/core';

/** Screens that come up within this of one another are one wait. */
const ONE_WAIT_MS = 600;

/** A loading screen, as far as another needs to know of it. */
export interface Waiting {
  /** How far its line has got, of 1. */
  seen(): number;
  /** Put it out of sight at once: another is in its place. */
  giveWay(): void;
}

/**
 * How far the line on the loading screen has got. One wait can have more than one screen --
 * going to the table's page is the shell's, and the table itself that page's -- and the line
 * carries on from one to the next.
 */
@Injectable({ providedIn: 'root' })
export class LoadingProgress {
  private readonly screens = new Set<Waiting>();
  private last: Waiting | null = null;
  private at = 0;
  private leftAt = -Infinity;

  /** A screen has come up. Where its line is to start. */
  enter(screen: Waiting): number {
    if (this.screens.size > 0) {
      this.at = Math.max(this.at, ...[...this.screens].map((other) => other.seen()));
    } else if (performance.now() - this.leftAt > ONE_WAIT_MS) {
      this.at = 0;
    }
    this.last?.giveWay();
    this.last = null;
    this.screens.add(screen);
    return this.at;
  }

  /** A screen has gone; out of sight at once if another has taken over from it. */
  leave(screen: Waiting): void {
    this.at = Math.max(this.at, screen.seen());
    this.screens.delete(screen);
    this.leftAt = performance.now();
    if (this.screens.size > 0) {
      screen.giveWay();
    } else {
      this.last = screen;
    }
  }
}
