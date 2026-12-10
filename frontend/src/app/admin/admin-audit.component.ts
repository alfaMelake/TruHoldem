import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';

import { AdminTournamentService } from '../services/admin-tournament.service';
import { AdminAudit } from '../model/tournament';
import { ADMIN_PAGE_STYLES } from './admin-page.styles';

/**
 * The audit log of every administrative action -- tournaments, cash tables, the wallet and the
 * settings: who did what, to what, when, and why. Written by
 * the server for every administrative change; read-only here.
 */
@Component({
  selector: 'app-admin-audit',
  standalone: true,
  imports: [DatePipe, FormsModule, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-audit-page">
      <header class="page-head">
        <div>
          <h1>Audit log</h1>
          <p class="muted">Every administrative action, newest first.</p>
        </div>
        <label class="filter">
          <span class="muted small">Filter</span>
          <input class="form-control" name="filter" placeholder="Name, action or reason" [ngModel]="filter()"
            (ngModelChange)="filter.set($event)" data-cy="admin-audit-filter" />
        </label>
      </header>

      @if (error()) {
        <div class="banner danger" role="alert">{{ error() }}
          <button type="button" class="btn-link" (click)="load()">Try again</button></div>
      }

      <section class="panel">
        <div class="rows" role="table" aria-label="Audit log">
          <div class="row head" role="row">
            <span>When</span><span>Who</span><span>Action</span><span>Reason and details</span><span>Subject</span>
          </div>
          @for (a of shown(); track a.id) {
            <div class="row" role="row" data-cy="admin-audit-row">
              <span class="muted small">{{ a.createdAt | date: 'd MMM y, HH:mm:ss' }}</span>
              <span>{{ a.actorName }}</span>
              <span class="type">{{ a.action }}</span>
              <span class="small">{{ a.reason ?? '' }}<span class="muted"> {{ a.details ?? '' }}</span></span>
              <span>
                @if (linkFor(a); as link) { <a [routerLink]="link" data-cy="admin-audit-open">Open</a> }
              </span>
            </div>
          } @empty {
            <p class="muted small">{{ loading() ? 'Loading…' : 'Nothing recorded.' }}</p>
          }
        </div>
      </section>
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .filter { display: flex; flex-direction: column; gap: var(--space-1); min-width: 220px; }
    .row { grid-template-columns: 10rem 8rem 12rem minmax(0, 1fr) 5rem; }
    .type { font-family: var(--font-mono, ui-monospace, monospace); font-size: var(--text-xs); }
    @media (width <= 900px) { .row { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } }
  `],
})
export class AdminAuditComponent implements OnInit {
  private readonly api = inject(AdminTournamentService);

  readonly records = signal<AdminAudit[]>([]);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly filter = signal('');

  readonly shown = computed(() => {
    const q = this.filter().trim().toLowerCase();
    if (!q) return this.records();
    return this.records().filter(a =>
      [a.actorName, a.action, a.reason, a.details, a.targetType].some(v => (v ?? '').toLowerCase().includes(q)));
  });

  ngOnInit(): void {
    this.load();
  }

  /** Where the thing a record is about can be seen, if anywhere. */
  linkFor(a: AdminAudit): string[] | null {
    if (a.tournamentId) return ['/admin/tournaments', a.tournamentId];
    const id = a.targetId;
    switch (a.targetType) {
      case 'DEPOSIT': return id ? ['/admin/wallet/deposits', id] : null;
      case 'WITHDRAWAL': return id ? ['/admin/wallet/withdrawals', id] : null;
      case 'PLAYER': return id ? ['/admin/cash/players', id] : null;
      case 'WALLET': return id ? ['/admin/wallet/players', id] : null;
      case 'TABLE': return ['/admin/cash/tables'];
      case 'RAKE_RULE': return ['/admin/cash/revenue'];
      case 'SETTING': return ['/admin/settings'];
      default: return null;
    }
  }

  load(): void {
    this.loading.set(true);
    this.api.audit(500).subscribe({
      next: records => {
        this.records.set(records);
        this.loading.set(false);
        this.error.set(null);
      },
      error: (err: HttpErrorResponse) => {
        this.loading.set(false);
        this.error.set(err.error?.message ?? 'The audit log could not be loaded.');
      },
    });
  }
}
