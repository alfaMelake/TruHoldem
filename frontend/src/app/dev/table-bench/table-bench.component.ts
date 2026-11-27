import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { DecimalPipe, NgFor, NgIf } from '@angular/common';

import { PlayingCardComponent } from '../../shared/playing-card/playing-card.component';
import { TableCanvasComponent } from '../../game-table/table-canvas/table-canvas.component';
import { SceneSeat, SceneState } from '../../game-table/table-canvas/table-canvas.model';
import { BENCH_SCENARIOS, BENCH_SEATS, BenchScenario } from './table-bench.scenarios';

/** Where each seat sits round the oval, as a share of the felt: the hero at the bottom. */
const SEAT_POSITIONS = Array.from({ length: BENCH_SEATS }, (_, i) => {
  const angle = Math.PI / 2 + (i / BENCH_SEATS) * Math.PI * 2;
  return { left: 50 + Math.cos(angle) * 46, top: 50 + Math.sin(angle) * 44 };
});

const EMPTY: SceneState = {
  handNumber: null,
  finished: false,
  pot: 0,
  winningAmount: 0,
  board: [],
  rabbit: [],
  dealerId: null,
  backColor: '#1e3a5f',
  seatCount: BENCH_SEATS,
  smallBlind: 10,
  bigBlind: 20,
  fourColor: false,
  seats: [],
};

/**
 * A test bench for the table canvas, at `/dev/table-bench` in development builds only.
 *
 * Plays the scripted hands in {@link BENCH_SCENARIOS} into the real canvas component,
 * over a felt laid out with the same class names the table uses, so the canvas measures
 * it exactly as it measures the table. Animations can be worked on, and checked in
 * Cypress, without a server or other players.
 */
@Component({
  selector: 'app-table-bench',
  standalone: true,
  imports: [NgFor, NgIf, DecimalPipe, PlayingCardComponent, TableCanvasComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './table-bench.component.html',
  styleUrls: ['./table-bench.component.scss'],
})
export class TableBenchComponent {
  readonly scenarios = BENCH_SCENARIOS;
  readonly positions = SEAT_POSITIONS;

  readonly state = signal<SceneState>(EMPTY);
  readonly live = signal<boolean | null>(null);
  readonly playing = signal<BenchScenario | null>(null);
  readonly note = signal('');
  /** The last scenario played to its end, for a test to wait on. */
  readonly finished = signal<string | null>(null);
  readonly animate = signal(true);
  readonly fourColor = signal(false);
  readonly resync = signal(0);

  readonly view = computed(() => ({ ...this.state(), fourColor: this.fourColor() }));
  readonly seats = computed(() => {
    const byNumber = new Map(this.state().seats.map(seat => [seat.seat, seat]));
    return this.positions.map((position, seat) => ({ position, seat, player: byNumber.get(seat) ?? null }));
  });
  readonly placeholders = computed(() => Array.from({ length: Math.max(0, 5 - this.state().board.length) }));

  private timers: ReturnType<typeof setTimeout>[] = [];

  constructor() {
    inject(DestroyRef).onDestroy(() => this.stop());
  }

  play(scenario: BenchScenario): void {
    this.stop();
    this.playing.set(scenario);
    this.finished.set(null);
    scenario.steps.forEach((step, i) => {
      this.timers.push(setTimeout(() => {
        this.state.set(step.state);
        this.note.set(step.note);
        if (i === scenario.steps.length - 1) {
          // Long enough for the last step's story to play out before calling it done.
          this.timers.push(setTimeout(() => {
            this.finished.set(scenario.id);
            this.playing.set(null);
          }, 3500));
        }
      }, step.at));
    });
  }

  stop(): void {
    this.timers.forEach(clearTimeout);
    this.timers = [];
    this.playing.set(null);
  }

  /** Puts the canvas straight at the current state, as a resync from the server would. */
  snap(): void {
    this.resync.update(n => n + 1);
  }

  isDealer(seat: SceneSeat): boolean {
    return this.state().dealerId === seat.id;
  }
}
