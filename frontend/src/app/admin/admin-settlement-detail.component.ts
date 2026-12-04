import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';

import { AdminSettlementService } from '../services/admin-settlement.service';
import { HandSettlement } from '../model/hand-settlement';
import { SettlementViewComponent } from '../shared/settlement-view/settlement-view.component';
import { ADMIN_PAGE_STYLES } from './admin-page.styles';

/** One hand's settlement record in full, every seat's cards included: for administrators. */
@Component({
  selector: 'app-admin-settlement-detail',
  standalone: true,
  imports: [DatePipe, RouterLink, SettlementViewComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-settlement-detail-page">
      <a routerLink=".." class="back muted small">← All hands</a>
      @if (record(); as r) {
        <header class="page-head">
          <div>
            <h1>{{ r.tableName ?? 'Closed table' }} · hand #{{ r.handNumber }}</h1>
            <p class="muted small">
              Settled {{ r.settledAt | date: 'd MMM y, HH:mm:ss' }} · blinds {{ r.smallBlind }}/{{ r.bigBlind }}
              @if (r.ante > 0) { · ante {{ r.ante }} } · table {{ r.gameId }}
            </p>
          </div>
        </header>
        <section class="panel">
          <app-settlement-view [settlement]="r" />
        </section>
        @if (r.summary) {
          <section class="panel">
            <h2>As recorded</h2>
            <p class="small summary" data-cy="admin-settlement-summary">{{ r.summary }}</p>
          </section>
        }
      } @else if (error()) {
        <div class="banner danger" role="alert">{{ error() }}</div>
      } @else {
        <p class="muted small">Loading…</p>
      }
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .back { display: inline-block; margin-bottom: var(--space-3); text-decoration: none; }
    .summary { margin: 0; color: var(--text-secondary); line-height: 1.6; }
  `],
})
export class AdminSettlementDetailComponent implements OnInit {
  private readonly api = inject(AdminSettlementService);

  /** The record's id, from the route. */
  readonly id = input.required<string>();

  readonly record = signal<HandSettlement | null>(null);
  readonly error = signal<string | null>(null);

  ngOnInit(): void {
    this.api.get(this.id()).subscribe({
      next: record => this.record.set(record),
      error: (err: HttpErrorResponse) => this.error.set(err.status === 404
        ? 'There is no settlement record with that id.'
        : err.error?.message ?? 'The settlement record could not be loaded.'),
    });
  }
}
