import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';

import { AdminTournamentService } from '../services/admin-tournament.service';
import { ADMIN_PAGE_STYLES } from './admin-page.styles';
import { AdminOverview, TournamentStatus, TournamentSummary, statusLabel, typeLabel } from '../model/tournament';

const REFRESH_MS = 10_000;

/** The order the status counts are shown in. */
const STATUS_ORDER: TournamentStatus[] = [
  'REGISTERING', 'LATE_REGISTRATION', 'RUNNING', 'ON_BREAK', 'PAUSED', 'FINAL_TABLE', 'HEADS_UP', 'COMPLETED', 'CANCELLED',
];

/**
 * Every tournament at a glance, for administrators: how many are in each state, and the
 * scheduled, running, finished and cancelled ones, each a link to its full detail.
 */
@Component({
  selector: 'app-admin-tournaments',
  standalone: true,
  imports: [DatePipe, DecimalPipe, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="overview" data-cy="admin-overview">
      <header class="page-head">
        <div>
          <h1>Tournaments</h1>
          <p class="muted">Create, schedule and run tournaments; step in when something goes wrong. Play chips only.</p>
        </div>
        <a class="btn btn-primary" routerLink="new" data-cy="admin-new-tournament">New tournament</a>
      </header>

      @if (error()) {
        <div class="banner danger" role="alert" data-cy="admin-error">{{ error() }}
          <button type="button" class="btn-link" (click)="load()">Try again</button></div>
      }

      @if (overview(); as o) {
        <dl class="counts" data-cy="admin-counts">
          @for (status of statuses; track status) {
            <div [class.is-zero]="!(o.counts[status] ?? 0)" [attr.data-cy]="'count-' + status">
              <dt>{{ statusLabel(status) }}</dt>
              <dd class="numeric">{{ o.counts[status] ?? 0 }}</dd>
            </div>
          }
        </dl>

        @for (section of sections(); track section.key) {
          <section class="panel" [attr.data-cy]="'admin-section-' + section.key">
            <h2>{{ section.title }} <span class="muted small">{{ section.rows.length }}</span></h2>
            @if (section.rows.length === 0) {
              <p class="muted small">None.</p>
            } @else {
              <div class="rows" role="table" [attr.aria-label]="section.title">
                <div class="row head" role="row">
                  <span role="columnheader">Name</span><span role="columnheader">Format</span>
                  <span role="columnheader">Status</span><span role="columnheader" class="num">Entries</span>
                  <span role="columnheader" class="num">Pool</span><span role="columnheader" class="when">When</span>
                </div>
                @for (t of section.rows; track t.id) {
                  <a class="row" role="row" [routerLink]="t.id" data-cy="admin-tournament-row">
                    <span role="cell" class="name">{{ t.name }}<span class="muted small">by {{ t.createdByName ?? '—' }}</span></span>
                    <span role="cell">{{ typeLabel(t.type) }}</span>
                    <span role="cell"><span class="status" [attr.data-status]="t.status">{{ statusLabel(t.status) }}</span></span>
                    <span role="cell" class="num numeric">{{ t.registeredPlayers }}/{{ t.maxPlayers }}</span>
                    <span role="cell" class="num numeric">{{ t.prizePool | number }}</span>
                    <span role="cell" class="when muted">{{ when(t) ? (when(t) | date: 'd MMM, HH:mm') : 'Manual start' }}</span>
                  </a>
                }
              </div>
            }
          </section>
        }
      } @else if (!error()) {
        <div class="state"><div class="spinner"></div></div>
      }
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .counts { display: grid; grid-template-columns: repeat(auto-fit, minmax(110px, 1fr)); gap: var(--space-2); margin: 0 0 var(--space-5); }
    .counts div { padding: var(--space-3); background: var(--bg-secondary); border: 1px solid var(--border-subtle); border-radius: var(--radius-md); }
    .counts div.is-zero { opacity: 0.6; }
    .counts dd { margin: var(--space-1) 0 0; font-size: var(--text-lg); font-weight: var(--weight-semibold); color: var(--text-primary); }
    .row { grid-template-columns: minmax(0, 2fr) 6rem 8rem 5rem 6rem 8rem; }
    @media (width <= 900px) { .row { grid-template-columns: minmax(0, 1fr) 7rem 4.5rem; } .row > :nth-child(2), .row > :nth-child(5), .row > :nth-child(6) { display: none; } }
  `],
})
export class AdminTournamentsComponent implements OnInit, OnDestroy {
  private readonly api = inject(AdminTournamentService);
  private timer: ReturnType<typeof setInterval> | null = null;

  readonly overview = signal<AdminOverview | null>(null);
  readonly error = signal<string | null>(null);

  readonly statuses = STATUS_ORDER;
  readonly statusLabel = statusLabel;
  readonly typeLabel = typeLabel;

  readonly sections = computed(() => {
    const o = this.overview();
    if (!o) return [];
    return [
      { key: 'in-progress', title: 'In progress', rows: o.inProgress },
      { key: 'scheduled', title: 'Registering and scheduled', rows: o.scheduled },
      { key: 'completed', title: 'Finished', rows: o.completed },
      { key: 'cancelled', title: 'Cancelled', rows: o.cancelled },
    ];
  });

  ngOnInit(): void {
    this.load();
    this.timer = setInterval(() => this.load(), REFRESH_MS);
  }

  ngOnDestroy(): void {
    if (this.timer) clearInterval(this.timer);
  }

  load(): void {
    this.api.overview().subscribe({
      next: overview => {
        this.overview.set(overview);
        this.error.set(null);
      },
      error: (err: HttpErrorResponse) => this.error.set(err.error?.message ?? 'The tournaments could not be loaded.'),
    });
  }

  when(t: TournamentSummary): string | null {
    return t.startTime ?? t.scheduledStartTime ?? null;
  }
}
