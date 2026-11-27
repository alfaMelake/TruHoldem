import { Component, ChangeDetectionStrategy, computed, inject, input, output, signal } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';

import { CreateTournamentRequest, TournamentDetail } from '../../model/tournament';
import { TournamentService } from '../../services/tournament.service';
import { TournamentFormComponent } from '../tournament-form/tournament-form.component';

/**
 * Sets up a tournament, or changes one before it starts. Whoever creates it is its
 * organiser: until it starts they can change its settings, start it early or call it off;
 * after that only an administrator can step in. Play chips only: the buy-in and the prizes
 * are chips, never money.
 */
@Component({
  selector: 'app-tournament-create',
  standalone: true,
  imports: [TournamentFormComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="create-title" data-cy="create-tournament">
      <div class="modal-panel create-panel">
        <div class="modal-header">
          <h2 class="modal-title" id="create-title">{{ editing() ? 'Edit tournament' : 'New tournament' }}</h2>
          <button type="button" class="btn-icon" (click)="closed.emit()" aria-label="Close">×</button>
        </div>
        <div class="modal-body">
          <app-tournament-form
            [initial]="editing()"
            [submitLabel]="editing() ? 'Save changes' : 'Create tournament'"
            [busy]="saving()"
            [error]="error()"
            (submitted)="save($event)"
            (cancelled)="closed.emit()" />
        </div>
      </div>
    </div>
  `,
  styles: [`
    .create-panel { width: min(680px, calc(100vw - 32px)); max-height: calc(100vh - 48px); display: flex; flex-direction: column; }
    .modal-body { overflow-y: auto; }
  `]
})
export class TournamentCreateComponent {
  private readonly api = inject(TournamentService);

  /** The tournament to change, before it starts; null to create one. */
  readonly editing = input<TournamentDetail | null>(null);

  readonly created = output<TournamentDetail>();
  readonly saved = output<TournamentDetail>();
  readonly closed = output<void>();

  readonly saving = signal(false);
  readonly error = signal<string | null>(null);
  readonly isEdit = computed(() => this.editing() !== null);

  save(request: CreateTournamentRequest): void {
    if (this.saving()) return;
    this.saving.set(true);
    this.error.set(null);
    const editing = this.editing();
    const call = editing ? this.api.update(editing.id, request) : this.api.create(request);
    call.subscribe({
      next: detail => {
        this.saving.set(false);
        if (editing) this.saved.emit(detail);
        else this.created.emit(detail);
      },
      error: (err: HttpErrorResponse) => {
        this.saving.set(false);
        this.error.set(describeRefusal(err, editing ? 'The changes could not be saved.' : 'The tournament could not be created.'));
      },
    });
  }
}

/** The server's reason for refusing settings, as one line. */
export function describeRefusal(err: HttpErrorResponse, fallback: string): string {
  const fieldErrors = err.error?.fieldErrors ?? err.error?.errors;
  if (err.error?.message) return err.error.message;
  if (fieldErrors && typeof fieldErrors === 'object') {
    return Object.values(fieldErrors as Record<string, string>).join(' ');
  }
  return fallback;
}
