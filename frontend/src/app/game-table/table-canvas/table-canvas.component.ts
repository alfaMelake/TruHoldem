import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  NgZone,
  afterNextRender,
  effect,
  inject,
  input,
  output,
  untracked,
} from '@angular/core';

import type { TableScene } from './table-scene';
import { CanvasLease, canvasBudget } from './canvas-budget';
import { SceneDirector } from './scene-director';
import { measureAnchors } from './table-canvas.measure';
import { SceneState } from './table-canvas.model';

/**
 * The table drawn on a WebGL canvas, the way Stake draws theirs: cards, chips, the
 * button and the clock are painted by Pixi and animated between states, while the
 * nameplates, buttons and dialogs stay ordinary HTML.
 *
 * <p>Sits inside the felt, over the seats' pictures and under their nameplates. The DOM
 * still lays the table out -- every card, bet and button it draws is there, transparent,
 * and is measured for where to paint it -- so each screen shape the stylesheet handles,
 * the canvas handles too, and the page reads the same to a screen reader or a test.
 *
 * <p>Updates go through a {@link SceneDirector}, which plays the hand's steps in order
 * rather than on top of each other, and the canvas itself comes out of a
 * {@link canvasBudget} shared by every open table, so six tables do not hold six WebGL
 * contexts.
 *
 * <p>Optional by design. Pixi is only fetched where WebGL exists, and {@link live} says
 * whether the canvas is drawing; until it says so, and if it ever stops (no WebGL, the
 * GPU dropped the context), the DOM table draws everything itself as it always has.
 */
@Component({
  selector: 'app-table-canvas',
  standalone: true,
  template: '',
  styleUrls: ['./table-canvas.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { 'aria-hidden': 'true' },
})
export class TableCanvasComponent {
  /** The table as the canvas should show it. */
  readonly state = input.required<SceneState>();

  /** The seat on the clock and the share of its time left, for the ring round it. */
  readonly turn = input<{ id: string | null; progress: number | null }>({ id: null, progress: null });

  /** On screen. A table hidden behind another tab draws nothing. */
  readonly active = input(true);

  /** Whether to animate at all; the player's own setting. */
  readonly animate = input(true);

  /** Whether cards are dealt and turned, and chips thrown and pushed; each its own setting. */
  readonly animateCards = input(true);
  readonly animateChips = input(true);

  /**
   * Bumped when the table was read afresh after updates went missing: whatever the canvas
   * was playing is out of date, so it is put straight at the new state.
   */
  readonly resync = input(0);

  /** Whether the canvas is drawing the table, so the DOM can stand back. */
  readonly live = output<boolean>();

  private readonly host: HTMLElement = inject(ElementRef<HTMLElement>).nativeElement;
  private readonly zone = inject(NgZone);

  private scene: TableScene | null = null;
  private director: SceneDirector | null = null;
  private lease: CanvasLease | null = null;
  private starting = false;
  /** The canvas failed once (no WebGL after all, or the GPU lost it): HTML from now on. */
  private failed = false;
  private frame = 0;
  /** The next draw puts everything straight rather than animating. */
  private snap = true;
  private resizeObserver: ResizeObserver | null = null;
  private destroyed = false;

  constructor() {
    let rendered = false;
    afterNextRender(() => {
      rendered = true;
      if (this.active()) this.start();
    });

    effect(() => {
      this.state();
      untracked(() => this.schedule());
    });

    effect(() => {
      const active = this.active();
      untracked(() => {
        this.lease?.setActive(active);
        // A table that gave its canvas up while out of sight asks for one back.
        if (active && rendered && !this.scene) this.start();
        this.scene?.setRunning(active);
        // Changes made out of sight are not worth replaying when it comes back.
        if (active) {
          this.snap = true;
          this.schedule();
        }
      });
    });

    effect(() => {
      this.resync();
      untracked(() => {
        this.snap = true;
        this.schedule();
      });
    });

    effect(() => {
      const { id, progress } = this.turn();
      untracked(() => this.scene?.setTurn(id, progress));
    });

    inject(DestroyRef).onDestroy(() => {
      this.destroyed = true;
      this.stop();
    });
  }

  private start(): void {
    if (!webGlAvailable() || this.starting || this.scene || this.destroyed || this.failed) return;
    const lease = canvasBudget.acquire(() => this.evicted());
    // Every canvas is on a table on screen: this one stays in HTML.
    if (!lease) return;
    this.lease = lease;
    this.starting = true;
    this.zone.runOutsideAngular(async () => {
      try {
        const { TableScene } = await import('./table-scene');
        if (this.destroyed || this.lease !== lease) return;
        const scene = await TableScene.create(this.host, { onContextLost: () => this.fallBack() });
        if (this.destroyed || this.lease !== lease) {
          scene.destroy();
          return;
        }
        this.scene = scene;
        this.director = new SceneDirector((state, animate) => this.apply(state, animate));
        scene.setRunning(this.active());
        const { id, progress } = this.turn();
        scene.setTurn(id, progress);

        const stage = this.stage();
        if (stage && typeof ResizeObserver !== 'undefined') {
          this.resizeObserver = new ResizeObserver(() => {
            this.snap = true;
            this.schedule();
          });
          this.resizeObserver.observe(stage);
        }
        this.snap = true;
        this.draw();
        this.zone.run(() => this.live.emit(true));
      } catch (err) {
        console.warn('Table canvas unavailable; drawing the table in HTML instead.', err);
        this.fallBack();
      } finally {
        this.starting = false;
      }
    });
  }

  /** Another table needed the canvas: this one draws in HTML until it is back on screen. */
  private evicted(): void {
    this.lease = null;
    this.stop();
    if (!this.destroyed) this.zone.run(() => this.live.emit(false));
  }

  /** Hands the table back to the DOM for good. */
  private fallBack(): void {
    this.failed = true;
    this.stop();
    if (!this.destroyed) this.zone.run(() => this.live.emit(false));
  }

  private stop(): void {
    if (this.frame) cancelAnimationFrame(this.frame);
    this.frame = 0;
    this.director?.dispose();
    this.director = null;
    this.lease?.release();
    this.lease = null;
    this.resizeObserver?.disconnect();
    this.resizeObserver = null;
    this.scene?.destroy();
    this.scene = null;
  }

  /**
   * Draws on the next frame, by which time Angular has rendered the change and the DOM
   * can be measured. Several changes in one frame make one draw.
   */
  private schedule(): void {
    if (!this.scene || this.frame) return;
    this.zone.runOutsideAngular(() => {
      this.frame = requestAnimationFrame(() => {
        this.frame = 0;
        this.draw();
      });
    });
  }

  private draw(): void {
    const scene = this.scene;
    const felt = this.host.parentElement;
    const stage = this.stage();
    if (!scene || !felt || !stage || !this.active()) return;

    // The canvas covers the whole stage, not just the felt: seats and their cards
    // overhang the rail.
    const stageBox = stage.getBoundingClientRect();
    const feltBox = felt.getBoundingClientRect();
    if (stageBox.width === 0 || stageBox.height === 0) return;
    const style = this.host.style;
    style.left = `${stageBox.left - feltBox.left}px`;
    style.top = `${stageBox.top - feltBox.top}px`;
    style.width = `${stageBox.width}px`;
    style.height = `${stageBox.height}px`;

    const animate = this.animate() && !this.snap && !prefersReducedMotion() && document.visibilityState === 'visible';
    this.snap = false;
    this.director?.push(this.state(), animate);
  }

  /**
   * Draws one step the director has released, measured now: a step held back is drawn
   * where the table is laid out when its turn comes.
   *
   * @returns seconds the step's story takes to play out
   */
  private apply(state: SceneState, animate: boolean): number {
    const scene = this.scene;
    const felt = this.host.parentElement;
    const stage = this.stage();
    if (!scene || !felt || !stage) return 0;
    const motion = { cards: animate && this.animateCards(), chips: animate && this.animateChips() };
    return scene.update(state, measureAnchors(felt, stage.getBoundingClientRect()), motion);
  }

  private stage(): HTMLElement | null {
    return this.host.parentElement?.parentElement ?? null;
  }
}

/**
 * Whether WebGL could be asked for at all. Checked before Pixi is fetched: a browser
 * without it -- or a test running in jsdom -- keeps the DOM table and loads nothing.
 */
function webGlAvailable(): boolean {
  return typeof window !== 'undefined'
    && typeof requestAnimationFrame === 'function'
    && (typeof WebGL2RenderingContext !== 'undefined' || typeof WebGLRenderingContext !== 'undefined');
}

function prefersReducedMotion(): boolean {
  return typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches;
}
