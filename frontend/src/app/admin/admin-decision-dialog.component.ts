import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

/** One field the decision asks for: its label, and whether it must be filled. */
export interface DecisionField {
  label: string;
  required: boolean;
  hint?: string;
}

/** What the administrator wrote. Empty fields are null. */
export interface DecisionAnswer {
  note: string | null;
  internalNote: string | null;
  reference: string | null;
}

/**
 * Confirms a decision on a deposit or withdrawal, with what it needs: a note the player sees,
 * a note for administrators only (for an approval, what was checked: it is the audit log's
 * reason), and for a completed payout the payment's own reference.
 */
@Component({
  selector: 'app-admin-decision-dialog',
  standalone: true,
  imports: [FormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="admin-decision-title"
      (keydown.escape)="cancelled.emit()" data-cy="admin-decision">
      <form class="modal-panel decision-panel" (ngSubmit)="confirm()">
        <div class="modal-header"><h2 class="modal-title" id="admin-decision-title">{{ title() }}</h2></div>
        <div class="modal-body">
          @if (message()) { <p class="message">{{ message() }}</p> }
          @if (reference(); as f) {
            <label class="field-group"><span class="field-label">{{ f.label }}</span>
              <input class="form-control" name="reference" maxlength="80" [ngModel]="referenceText()"
                (ngModelChange)="referenceText.set($event)" data-cy="admin-decision-reference" />
              @if (f.hint) { <span class="field-hint">{{ f.hint }}</span> }</label>
          }
          @if (internal(); as f) {
            <label class="field-group"><span class="field-label">{{ f.label }}{{ f.required ? '' : ' (optional)' }}</span>
              <textarea class="form-control" name="internal" rows="3" maxlength="1000" [ngModel]="internalText()"
                (ngModelChange)="internalText.set($event)" data-cy="admin-decision-internal"></textarea>
              <span class="field-hint">{{ f.hint ?? 'Administrators only. Recorded with your name.' }}</span></label>
          }
          @if (player(); as f) {
            <label class="field-group"><span class="field-label">{{ f.label }}{{ f.required ? '' : ' (optional)' }}</span>
              <textarea class="form-control" name="note" rows="2" maxlength="500" [ngModel]="noteText()"
                (ngModelChange)="noteText.set($event)" data-cy="admin-decision-note"></textarea>
              <span class="field-hint">{{ f.hint ?? 'The player sees this.' }}</span></label>
          }
          @if (error()) { <p class="error" role="alert" data-cy="admin-decision-error">{{ error() }}</p> }
        </div>
        <div class="modal-footer">
          <button type="button" class="btn btn-secondary" (click)="cancelled.emit()" [disabled]="busy()">Back</button>
          <button type="submit" class="btn" [class.btn-danger]="danger()" [class.btn-primary]="!danger()"
            [disabled]="busy() || !ready()" data-cy="admin-decision-confirm">{{ busy() ? 'Working…' : confirmLabel() }}</button>
        </div>
      </form>
    </div>
  `,
  styles: [`
    .decision-panel { width: min(520px, calc(100vw - 32px)); }
    .message { margin: 0 0 var(--space-3); color: var(--text-secondary); }
    .field-group { display: flex; flex-direction: column; gap: var(--space-1); margin-bottom: var(--space-3); }
    .field-hint { color: var(--text-muted); font-size: var(--text-xs); }
    .error { margin: 0; padding: var(--space-2) var(--space-3); border-radius: var(--radius-md); background: var(--danger-dim); color: var(--danger); }
  `],
})
export class AdminDecisionDialogComponent {
  readonly title = input.required<string>();
  readonly message = input('');
  readonly confirmLabel = input('Confirm');
  readonly danger = input(false);
  readonly player = input<DecisionField | null>(null);
  readonly internal = input<DecisionField | null>(null);
  readonly reference = input<DecisionField | null>(null);
  readonly busy = input(false);
  readonly error = input<string | null>(null);

  readonly confirmed = output<DecisionAnswer>();
  readonly cancelled = output<void>();

  readonly noteText = signal('');
  readonly internalText = signal('');
  readonly referenceText = signal('');

  readonly ready = computed(() => {
    if (this.player()?.required && !this.noteText().trim()) return false;
    if (this.internal()?.required && !this.internalText().trim()) return false;
    if (this.reference() && !this.referenceText().trim()) return false;
    return true;
  });

  confirm(): void {
    if (!this.ready() || this.busy()) return;
    const text = (s: string) => (s.trim() ? s.trim() : null);
    this.confirmed.emit({
      note: this.player() ? text(this.noteText()) : null,
      internalNote: this.internal() ? text(this.internalText()) : null,
      reference: this.reference() ? text(this.referenceText()) : null,
    });
  }
}
