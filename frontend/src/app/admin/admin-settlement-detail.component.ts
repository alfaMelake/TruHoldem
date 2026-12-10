import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';

import { AdminSettlementService } from '../services/admin-settlement.service';
import { AdminCashService } from '../services/admin-cash.service';
import { HandAction } from '../model/admin-cash';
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
        <section class="panel" data-cy="admin-settlement-actions">
          <h2>Actions, in order</h2>
          @for (a of actions(); track $index) {
            <div class="row action"><span class="muted small">{{ street(a.street) }}</span><span>{{ a.player }}</span>
              <span>{{ actionName(a.action) }}</span><span class="num numeric">{{ a.amount ? a.amount : '' }}</span>
              <span class="muted small">{{ a.at | date: 'HH:mm:ss' }}</span></div>
          } @empty {
            <p class="muted small">{{ actionsLoaded() ? 'No readable history was kept for this hand.' : 'Loading…' }}</p>
          }
        </section>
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
    .row.action { grid-template-columns: 5rem minmax(0, 1fr) minmax(0, 1fr) 5rem 5rem; margin-bottom: 2px; }
  `],
})
export class AdminSettlementDetailComponent implements OnInit {
  private readonly api = inject(AdminSettlementService);
  private readonly cash = inject(AdminCashService);

  /** The record's id, from the route. */
  readonly id = input.required<string>();

  readonly record = signal<HandSettlement | null>(null);
  readonly error = signal<string | null>(null);
  readonly actions = signal<HandAction[]>([]);
  readonly actionsLoaded = signal(false);

  ngOnInit(): void {
    this.api.get(this.id()).subscribe({
      next: record => {
        this.record.set(record);
        this.cash.handActions(record.gameId, record.handNumber).subscribe({
          next: actions => {
            this.actions.set(actions);
            this.actionsLoaded.set(true);
          },
          error: () => this.actionsLoaded.set(true),
        });
      },
      error: (err: HttpErrorResponse) => this.error.set(err.status === 404
        ? 'There is no settlement record with that id.'
        : err.error?.message ?? 'The settlement record could not be loaded.'),
    });
  }

  street(phase: string): string {
    const names: Record<string, string> = { PRE_FLOP: 'Preflop', FLOP: 'Flop', TURN: 'Turn', RIVER: 'River', SHOWDOWN: 'Showdown' };
    return names[phase] ?? phase;
  }

  actionName(action: string): string {
    const names: Record<string, string> = {
      FOLD: 'folds', CHECK: 'checks', CALL: 'calls', BET: 'bets', RAISE: 'raises to', ALL_IN: 'goes all in',
      BLIND: 'posts a blind', STRADDLE: 'straddles', ANTE: 'posts an ante or a missed blind', UNCALLED: 'takes back an uncalled bet of',
    };
    return names[action] ?? action.toLowerCase();
  }
}
