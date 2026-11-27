import { Component, ChangeDetectionStrategy, computed, input } from '@angular/core';
import { DecimalPipe } from '@angular/common';

import { BlindLevel, formatClock } from '../../model/tournament';

/**
 * The tournament clock: the level, its blinds and ante, the time left, and what comes
 * next. During a break it counts the break down instead; while paused it stands still.
 *
 * Purely presentational. The page hosting it owns the countdown -- anchored to the
 * figure the server last sent, not to this browser's clock -- and passes the seconds in.
 */
@Component({
  selector: 'app-blind-timer',
  standalone: true,
  imports: [DecimalPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div
      class="blind-timer"
      [class.warning]="isWarning()"
      [class.critical]="isCritical()"
      [class.break]="onBreak()"
      [class.paused]="paused()"
      data-cy="blind-timer"
      role="timer"
      [attr.aria-label]="ariaLabel()"
    >
      <div class="level">
        <div class="level-badge" data-cy="level-badge">
          @if (onBreak()) { Break } @else { Level {{ level() }} }
        </div>

        <div class="current-blinds" data-cy="current-blinds">
          <span class="blinds-value numeric">
            {{ smallBlind() | number }}/{{ bigBlind() | number }}
          </span>
          @if (ante() > 0) {
            <span class="ante-value" data-cy="ante">BB ante {{ ante() | number }}</span>
          }
        </div>
      </div>

      <div class="timer-display" data-cy="timer-display">
        <svg class="timer-ring" viewBox="0 0 100 100" aria-hidden="true">
          <circle class="timer-ring-bg" cx="50" cy="50" r="45" />
          <circle class="timer-ring-progress" cx="50" cy="50" r="45"
            [style.stroke-dasharray]="circumference"
            [style.stroke-dashoffset]="dashOffset()" />
        </svg>
        <div class="timer-text">
          <span class="time-remaining numeric" data-cy="time-remaining">{{ formattedTime() }}</span>
          <span class="timer-label">{{ timerLabel() }}</span>
        </div>
      </div>

      @if (nextBlinds()) {
        <div class="next-blinds" data-cy="next-blinds">
          <span class="next-label">Next</span>
          <span class="next-value numeric">
            {{ nextBlinds()!.smallBlind | number }}/{{ nextBlinds()!.bigBlind | number }}
          </span>
          @if (nextBlinds()!.ante > 0) {
            <span class="next-ante">BB ante {{ nextBlinds()!.ante | number }}</span>
          }
        </div>
      }
    </div>
  `,
  styles: [`
    .blind-timer {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: var(--space-2);
      padding: var(--space-3) var(--space-4);
      background: var(--bg-inset);
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-lg);
      min-width: 168px;
      transition: border-color var(--duration-base) var(--ease-out), background var(--duration-base) var(--ease-out);
    }
    .blind-timer.warning { border-color: var(--warning); }
    .blind-timer.critical { border-color: var(--danger); background: var(--danger-dim); }
    .blind-timer.break { border-color: var(--success); background: var(--success-dim); }
    .blind-timer.paused { opacity: 0.75; }

    /* Two of the clock's parts, for a page that wants them as one; on its own it is not there. */
    .level { display: contents; }
    .level-badge {
      padding: 2px var(--space-3);
      background: var(--info-dim);
      color: var(--info);
      border-radius: var(--radius-pill);
      font-size: var(--text-xs);
      font-weight: var(--weight-semibold);
      text-transform: uppercase;
      letter-spacing: 0.05em;
    }
    .break .level-badge { background: var(--success-dim); color: var(--success); }

    .current-blinds { display: flex; flex-direction: column; align-items: center; gap: 2px; }
    .blinds-value { font-size: var(--text-xl); font-weight: var(--weight-bold); color: var(--text-primary); }
    .ante-value { font-size: var(--text-sm); color: var(--warning); }

    .timer-display { position: relative; width: 104px; height: 104px; }
    .timer-ring { width: 100%; height: 100%; transform: rotate(-90deg); }
    .timer-ring-bg { fill: none; stroke: var(--fill-muted); stroke-width: 6; }
    .timer-ring-progress {
      fill: none;
      stroke: var(--info);
      stroke-width: 6;
      stroke-linecap: round;
      transition: stroke-dashoffset 1s linear;
    }
    .warning .timer-ring-progress { stroke: var(--warning); }
    .critical .timer-ring-progress { stroke: var(--danger); }
    .break .timer-ring-progress { stroke: var(--success); }

    .timer-text {
      position: absolute;
      inset: 0;
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
    }
    .time-remaining { font-size: var(--text-lg); font-weight: var(--weight-bold); color: var(--text-primary); }
    .timer-label { font-size: var(--text-2xs); color: var(--text-muted); text-transform: uppercase; }

    .next-blinds {
      display: flex;
      align-items: baseline;
      gap: var(--space-2);
      font-size: var(--text-sm);
    }
    .next-label { color: var(--text-muted); }
    .next-value { color: var(--text-primary); font-weight: var(--weight-semibold); }
    .next-ante { color: var(--warning); font-size: var(--text-xs); }
  `]
})
export class BlindTimerComponent {
  readonly currentBlinds = input<BlindLevel | null>(null);
  readonly nextBlinds = input<BlindLevel | null>(null);
  /** Seconds left in the level -- or, on a break, in the break. */
  readonly secondsLeft = input<number>(0);
  /** The full length of what is being counted down, for the ring. */
  readonly totalSeconds = input<number>(900);
  readonly onBreak = input<boolean>(false);
  readonly paused = input<boolean>(false);

  readonly level = computed(() => this.currentBlinds()?.level ?? 1);
  readonly smallBlind = computed(() => this.currentBlinds()?.smallBlind ?? 0);
  readonly bigBlind = computed(() => this.currentBlinds()?.bigBlind ?? 0);
  readonly ante = computed(() => this.currentBlinds()?.ante ?? 0);

  readonly formattedTime = computed(() => formatClock(this.secondsLeft()));

  readonly timerLabel = computed(() => {
    if (this.paused()) return 'paused';
    if (this.onBreak()) return 'break left';
    return 'remaining';
  });

  readonly isWarning = computed(() => {
    const s = this.secondsLeft();
    return !this.onBreak() && !this.paused() && s > 15 && s <= 60;
  });

  readonly isCritical = computed(() => {
    const s = this.secondsLeft();
    return !this.onBreak() && !this.paused() && s > 0 && s <= 15;
  });

  readonly circumference = 2 * Math.PI * 45;

  readonly dashOffset = computed(() => {
    const total = Math.max(1, this.totalSeconds());
    const progress = Math.min(1, Math.max(0, this.secondsLeft() / total));
    return this.circumference * (1 - progress);
  });

  readonly ariaLabel = computed(() => this.onBreak()
    ? `Break, ${this.formattedTime()} left`
    : `Level ${this.level()}, blinds ${this.smallBlind()}/${this.bigBlind()}, ${this.formattedTime()} remaining`);
}
