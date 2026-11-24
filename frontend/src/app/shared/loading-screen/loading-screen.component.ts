import {
  AfterViewInit,
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  NgZone,
  effect,
  inject,
  input,
  viewChild,
} from '@angular/core';

import { BRAND } from '../brand';
import { LoadingProgress, Waiting } from './loading-progress';

/** Where on the logo its line begins and ends, across it. The styles below have them too. */
const LINE_FROM = 0.12;
const LINE_TO = 0.876;

/** How far past what is done the line goes on by itself, ever more slowly, and no further. */
const AHEAD = 0.36;
const MOST = 0.95;

/**
 * What a table's page is until there is a table to show: the logo, and the line under it
 * filling with blue from the left as the table loads. It covers whatever it is placed in,
 * which is everything under the main header.
 *
 * <p>Put `animate.leave="is-leaving"` on it: the line runs to its end, and then the screen
 * fades off the table it was covering -- unless another has taken over from it meanwhile,
 * whose line carries on from where this one's was.
 */
@Component({
  selector: 'app-loading-screen',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { role: 'status', 'data-cy': 'loading-overlay' },
  template: `
    <!-- The logo three times over: its words, its line as it is before it has loaded, and
         the line as far as it has. -->
    <div class="mark" #mark>
      <img class="words" [src]="logo.src" [attr.srcset]="srcset" alt="" draggable="false" />
      <img class="line is-waiting" [src]="logo.src" [attr.srcset]="srcset" alt="" draggable="false" />
      <img class="line is-done" [src]="logo.src" [attr.srcset]="srcset" alt="" draggable="false" />
    </div>
    <span class="sr-only">{{ label() }}</span>
  `,
  styles: [`
    :host {
      position: absolute;
      inset: 0;
      z-index: calc(var(--z-modal) + 1);
      display: grid;
      place-items: center;
      background:
        radial-gradient(80% 62% at 50% 48%, var(--loading-glow), transparent),
        linear-gradient(var(--loading-top), var(--bg-primary) 45%, var(--loading-foot));
    }

    .mark {
      /* How much of the line is blue, of 1, and so how far across the logo that is. */
      --load: 0;
      --at: calc(12% + var(--load) * 75.6%);

      position: relative;
      width: min(64%, 340px);
      aspect-ratio: 1032 / 224;
    }

    img {
      position: absolute;
      inset: 0;
      width: 100%;
      height: 100%;
      user-select: none;
    }

    /* The line, and the spade on it, have the logo's bottom third to themselves. */
    .words { clip-path: inset(0 0 33% 0); }

    /* Quick away, and slower the further it gets without word that anything more is done. */
    .line { transition: clip-path 6s cubic-bezier(0.08, 0.62, 0.14, 1); }

    .is-waiting {
      clip-path: inset(66% 0 0 var(--at));
      filter: brightness(0) invert(1);
    }

    .is-done { clip-path: inset(66% calc(100% - var(--at)) 0 0); }

    :host(.is-leaving) {
      pointer-events: none;
      animation: loading-leave 240ms var(--ease-out) both;
    }

    :host(.is-leaving) .mark { --load: 1 !important; }
    :host(.is-leaving) .line { transition: clip-path 180ms ease-out; }

    /* Another screen is in its place. */
    :host(.is-over) { visibility: hidden; }

    @keyframes loading-leave {
      from { opacity: 1; }
      to { opacity: 0; }
    }

    @media (prefers-reduced-motion: reduce) {
      .line,
      :host(.is-leaving) .line { transition-duration: 1ms; }
      :host(.is-leaving) { animation: loading-leave 1ms both; }
    }
  `],
})
export class LoadingScreenComponent implements AfterViewInit {
  private readonly progress = inject(LoadingProgress);
  private readonly zone = inject(NgZone);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly mark = viewChild.required<ElementRef<HTMLElement>>('mark');

  readonly label = input('Opening the table…');

  /** How much of what there is to wait for is done, of 1. */
  readonly reached = input(0);

  protected readonly logo = BRAND.logo;
  protected readonly srcset = `${BRAND.logo.src} 1x, ${BRAND.logo.src2x} 2x`;

  private readonly waiting: Waiting = {
    seen: () => this.seen(),
    giveWay: () => this.host.classList.add('is-over'),
  };
  private readonly start = this.progress.enter(this.waiting);
  private shown = false;

  constructor() {
    effect(() => {
      const reached = this.reached();
      if (this.shown) this.runTo(reached);
    });
    inject(DestroyRef).onDestroy(() => {
      this.progress.leave(this.waiting);
      this.zone.runOutsideAngular(() => this.fadeWhenFull());
    });
  }

  ngAfterViewInit(): void {
    const mark = this.mark().nativeElement;
    mark.style.setProperty('--load', String(this.start));
    // Drawn where it starts, so that it has somewhere to run from.
    void mark.offsetWidth;
    this.shown = true;
    this.runTo(this.reached());
  }

  private runTo(reached: number): void {
    const to = Math.max(this.start, Math.min(MOST, reached + AHEAD));
    this.mark().nativeElement.style.setProperty('--load', to.toFixed(3));
  }

  /**
   * Holds the fade until the line has been drawn all the way. A table that takes a moment to
   * build holds up everything on screen, and a fade timed from the start of that would be
   * over before the line had moved.
   */
  private fadeWhenFull(): void {
    const { style } = this.host;
    style.animationPlayState = 'paused';
    requestAnimationFrame(() => {
      const line = this.host.querySelector('.is-done');
      const runs = line?.getAnimations?.() ?? [];
      Promise.allSettled(runs.map((run) => run.finished)).then(() =>
        requestAnimationFrame(() => requestAnimationFrame(() => (style.animationPlayState = 'running'))),
      );
    });
  }

  /** How far the line has got on screen, which is not as far as it has been sent. */
  private seen(): number {
    const line = this.host.querySelector('.is-done');
    const right = line && /inset\(\S+ ([\d.]+)%/.exec(getComputedStyle(line).clipPath)?.[1];
    if (!right) return this.start;
    return Math.min(1, Math.max(0, (1 - Number(right) / 100 - LINE_FROM) / (LINE_TO - LINE_FROM)));
  }
}
