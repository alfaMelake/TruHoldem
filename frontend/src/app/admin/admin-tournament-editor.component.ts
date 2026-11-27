import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';

import { AdminTournamentService } from '../services/admin-tournament.service';
import { CreateTournamentRequest, TournamentDetail } from '../model/tournament';
import { TournamentFormComponent } from '../tournament/tournament-form/tournament-form.component';
import { describeRefusal } from '../tournament/tournament-create/tournament-create.component';
import { ADMIN_PAGE_STYLES } from './admin-page.styles';

/**
 * Creating a tournament, or changing one before it starts, as an administrator: every
 * setting, through the same form the organisers use, sent to the administration API so the
 * change is recorded in the audit log with the reason given.
 */
@Component({
  selector: 'app-admin-tournament-editor',
  standalone: true,
  imports: [FormsModule, RouterLink, TournamentFormComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-editor">
      <header class="page-head">
        <div>
          <a class="muted small" [routerLink]="tournamentId ? ['/admin/tournaments', tournamentId] : ['/admin/tournaments']">← Back</a>
          <h1>{{ tournamentId ? 'Edit ' + (existing()?.name ?? 'tournament') : 'New tournament' }}</h1>
          @if (tournamentId) {
            <p class="muted">Settings can be changed until the tournament starts.</p>
          }
        </div>
      </header>

      @if (loadError()) {
        <div class="banner danger" role="alert">{{ loadError() }}</div>
      } @else if (!tournamentId || existing()) {
        <section class="panel editor">
          @if (tournamentId) {
            <label class="field-group reason">
              <span class="field-label">Reason for the change (optional)</span>
              <input class="form-control" name="reason" maxlength="500" [ngModel]="reason()" (ngModelChange)="reason.set($event)"
                data-cy="admin-edit-reason" />
            </label>
          }
          <app-tournament-form
            [initial]="existing()"
            [submitLabel]="tournamentId ? 'Save changes' : 'Create tournament'"
            [busy]="saving()"
            [error]="error()"
            (submitted)="save($event)"
            (cancelled)="back()" />
        </section>
      } @else {
        <div class="state"><div class="spinner"></div></div>
      }
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .editor { max-width: 760px; }
    .field-group { display: flex; flex-direction: column; gap: var(--space-1); }
    .reason { margin-bottom: var(--space-4); }
  `],
})
export class AdminTournamentEditorComponent implements OnInit {
  private readonly api = inject(AdminTournamentService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  tournamentId: string | null = null;

  readonly existing = signal<TournamentDetail | null>(null);
  readonly saving = signal(false);
  readonly error = signal<string | null>(null);
  readonly loadError = signal<string | null>(null);
  readonly reason = signal('');

  ngOnInit(): void {
    this.tournamentId = this.route.snapshot.paramMap.get('id');
    if (this.tournamentId) {
      this.api.detail(this.tournamentId).subscribe({
        next: detail => {
          if (detail.tournament.status !== 'REGISTERING') {
            this.loadError.set('This tournament has started: its settings can no longer be changed.');
            return;
          }
          this.existing.set(detail.tournament);
        },
        error: (err: HttpErrorResponse) => this.loadError.set(err.error?.message ?? 'The tournament could not be loaded.'),
      });
    }
  }

  save(request: CreateTournamentRequest): void {
    if (this.saving()) return;
    this.saving.set(true);
    this.error.set(null);
    const id = this.tournamentId;
    const done = (target: string) => {
      this.saving.set(false);
      this.router.navigate(['/admin/tournaments', target]);
    };
    const failed = (err: HttpErrorResponse) => {
      this.saving.set(false);
      this.error.set(describeRefusal(err, id ? 'The changes could not be saved.' : 'The tournament could not be created.'));
    };
    if (id) {
      this.api.update(id, request, this.reason().trim() || null).subscribe({ next: () => done(id), error: failed });
    } else {
      this.api.create(request).subscribe({ next: created => done(created.id), error: failed });
    }
  }

  back(): void {
    this.router.navigate(this.tournamentId ? ['/admin/tournaments', this.tournamentId] : ['/admin/tournaments']);
  }
}
