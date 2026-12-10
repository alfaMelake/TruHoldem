import { ChangeDetectionStrategy, Component, computed, effect, input, output, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { addDays, localToday } from './admin-format';

/** A range of calendar days, both ends included. */
export interface DayRange {
  from: string;
  to: string;
}

const PRESETS = [
  { label: 'Today', back: 0 },
  { label: '7 days', back: 6 },
  { label: '30 days', back: 29 },
  { label: '90 days', back: 89 },
] as const;

/**
 * The date range a page's figures cover: presets first, then any range. Days are the
 * platform's reporting days, so "today" is the server's today once a page has heard it.
 */
@Component({
  selector: 'app-admin-range',
  standalone: true,
  imports: [FormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="range" role="group" aria-label="Date range" data-cy="admin-range">
      @for (p of presets; track p.back) {
        <button type="button" class="btn btn-sm" [class.btn-primary]="presetOn() === p.back"
          [class.btn-ghost]="presetOn() !== p.back" [attr.aria-pressed]="presetOn() === p.back"
          (click)="pick(p.back)" [attr.data-cy]="'admin-range-' + p.back">{{ p.label }}</button>
      }
      <span class="custom">
        <label><span class="sr-only">From</span>
          <input class="form-control" type="date" name="from" [max]="draftTo()" [ngModel]="draftFrom()"
            (ngModelChange)="draftFrom.set($event)" data-cy="admin-range-from" /></label>
        <span class="muted">to</span>
        <label><span class="sr-only">To</span>
          <input class="form-control" type="date" name="to" [min]="draftFrom()" [max]="today()" [ngModel]="draftTo()"
            (ngModelChange)="draftTo.set($event)" data-cy="admin-range-to" /></label>
        <button type="button" class="btn btn-secondary btn-sm" (click)="apply()" [disabled]="!valid()"
          data-cy="admin-range-apply">Apply</button>
      </span>
    </div>
  `,
  styles: [`
    .range { display: flex; align-items: center; gap: var(--space-2); flex-wrap: wrap; }
    .custom { display: inline-flex; align-items: center; gap: var(--space-2); flex-wrap: wrap; margin-left: var(--space-2); }
    .custom .form-control { width: 9.5rem; padding-block: 4px; }
    .muted { color: var(--text-muted); font-size: var(--text-xs); }
    .sr-only { position: absolute; width: 1px; height: 1px; overflow: hidden; clip: rect(0 0 0 0); white-space: nowrap; }
  `],
})
export class AdminRangeComponent {
  readonly from = input.required<string>();
  readonly to = input.required<string>();
  /** The server's today, once known. */
  readonly today = input<string>(localToday());
  readonly changed = output<DayRange>();

  readonly presets = PRESETS;
  readonly draftFrom = signal('');
  readonly draftTo = signal('');

  private readonly seed = effect(() => {
    const from = this.from();
    const to = this.to();
    untracked(() => {
      this.draftFrom.set(from);
      this.draftTo.set(to);
    });
  });

  readonly presetOn = computed(() => {
    if (this.to() !== this.today()) return null;
    const match = PRESETS.find(p => addDays(this.today(), -p.back) === this.from());
    return match ? match.back : null;
  });

  readonly valid = computed(() => {
    const from = this.draftFrom();
    const to = this.draftTo();
    return /^\d{4}-\d{2}-\d{2}$/.test(from) && /^\d{4}-\d{2}-\d{2}$/.test(to) && from <= to;
  });

  pick(back: number): void {
    this.changed.emit({ from: addDays(this.today(), -back), to: this.today() });
  }

  apply(): void {
    if (this.valid()) this.changed.emit({ from: this.draftFrom(), to: this.draftTo() });
  }
}
