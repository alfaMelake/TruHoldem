import { ChangeDetectionStrategy, Component, computed, effect, input, output, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';

/** What an administrator confirmed: the reason they gave, and the number asked for, if any. */
export interface AdminConfirmation {
  reason: string;
  value: number | null;
}

/**
 * Asks an administrator to confirm an action, and why. The reason goes into the audit log
 * with their name; for an action that cannot be undone, or that touches chips, entries or
 * prizes, one is required (the server requires it too).
 */
@Component({
  selector: 'app-admin-confirm-dialog',
  standalone: true,
  imports: [FormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="admin-confirm-title"
      (keydown.escape)="cancelled.emit()" data-cy="admin-confirm">
      <form class="modal-panel confirm-panel" (ngSubmit)="confirm()">
        <div class="modal-header"><h2 class="modal-title" id="admin-confirm-title">{{ title() }}</h2></div>
        <div class="modal-body">
          <p class="message">{{ message() }}</p>
          @if (valueLabel()) {
            <label class="field-group">
              <span class="field-label">{{ valueLabel() }}</span>
              <input class="form-control" type="number" name="value" [min]="valueMin()" required
                [ngModel]="value()" (ngModelChange)="value.set($event === '' || $event === null ? null : +$event)"
                data-cy="admin-confirm-value" />
            </label>
          }
          <label class="field-group">
            <span class="field-label">Reason{{ reasonRequired() ? '' : ' (optional)' }}</span>
            <textarea class="form-control" name="reason" rows="3" maxlength="500"
              [ngModel]="reason()" (ngModelChange)="reason.set($event)" data-cy="admin-confirm-reason"></textarea>
            <span class="field-hint">Recorded in the audit log with your name.</span>
          </label>
          @if (error()) {
            <p class="error" role="alert" data-cy="admin-confirm-error">{{ error() }}</p>
          }
        </div>
        <div class="modal-footer">
          <button type="button" class="btn btn-secondary" (click)="cancelled.emit()" [disabled]="busy()">Back</button>
          <button type="submit" class="btn" [class.btn-danger]="danger()" [class.btn-primary]="!danger()"
            [disabled]="busy() || !ready()" data-cy="admin-confirm-btn">
            {{ busy() ? 'Working…' : confirmLabel() }}
          </button>
        </div>
      </form>
    </div>
  `,
  styles: [`
    .confirm-panel { width: min(480px, calc(100vw - 32px)); }
    .message { margin: 0 0 var(--space-3); color: var(--text-secondary); }
    .field-group { display: flex; flex-direction: column; gap: var(--space-1); margin-bottom: var(--space-3); }
    .field-hint { color: var(--text-muted); font-size: var(--text-xs); }
    .error { margin: 0; padding: var(--space-2) var(--space-3); border-radius: var(--radius-md); background: var(--danger-dim); color: var(--danger); }
  `],
})
export class AdminConfirmDialogComponent {
  readonly title = input.required<string>();
  readonly message = input('');
  readonly confirmLabel = input('Confirm');
  readonly danger = input(false);
  readonly reasonRequired = input(true);
  /** Asks for a number as well (a level, an amount) when set. */
  readonly valueLabel = input<string | null>(null);
  readonly valueMin = input(1);
  readonly initialValue = input<number | null>(null);
  readonly busy = input(false);
  readonly error = input<string | null>(null);

  readonly confirmed = output<AdminConfirmation>();
  readonly cancelled = output<void>();

  readonly reason = signal('');
  readonly value = signal<number | null>(null);

  private readonly seed = effect(() => {
    const initial = this.initialValue();
    untracked(() => this.value.set(initial));
  });

  readonly ready = computed(() => {
    if (this.reasonRequired() && this.reason().trim().length === 0) return false;
    if (this.valueLabel()) {
      const value = this.value();
      return value !== null && Number.isFinite(value) && value >= this.valueMin();
    }
    return true;
  });

  confirm(): void {
    if (!this.ready() || this.busy()) return;
    this.confirmed.emit({ reason: this.reason().trim(), value: this.valueLabel() ? this.value() : null });
  }
}
