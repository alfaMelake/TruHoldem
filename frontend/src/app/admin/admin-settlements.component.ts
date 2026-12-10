import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';

import { AdminSettlementService } from '../services/admin-settlement.service';
import { HandSettlementSummary } from '../model/hand-settlement';
import { ADMIN_PAGE_STYLES } from './admin-page.styles';

/**
 * The hands' settlement records: how every pot of every hand was paid, newest first. Found by
 * table and hand number, to look into a payout or a dispute; each opens in full.
 */
@Component({
  selector: 'app-admin-settlements',
  standalone: true,
  imports: [DatePipe, DecimalPipe, FormsModule, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-settlements-page">
      <header class="page-head">
        <div>
          <h1>Hands</h1>
          <p class="muted">How each hand's pots were paid, newest first. Every seat's cards are shown here.</p>
        </div>
        <form class="search" (ngSubmit)="search()" data-cy="admin-settlements-search">
          <label>
            <span class="muted small">Table id</span>
            <input class="form-control" name="gameId" placeholder="All tables" [ngModel]="gameId()"
              (ngModelChange)="gameId.set($event)" data-cy="admin-settlements-table" />
          </label>
          <label class="hand">
            <span class="muted small">Hand</span>
            <input class="form-control" name="handNumber" type="number" min="1" placeholder="Any"
              [ngModel]="handNumber()" (ngModelChange)="handNumber.set($event)" [disabled]="!gameId().trim()"
              data-cy="admin-settlements-hand" />
          </label>
          <button type="submit" class="btn btn-primary btn-sm" data-cy="admin-settlements-find">Find</button>
          @if (gameId() || handNumber()) {
            <button type="button" class="btn btn-ghost btn-sm" (click)="clear()">Clear</button>
          }
        </form>
      </header>

      @if (error()) {
        <div class="banner danger" role="alert">{{ error() }}
          <button type="button" class="btn-link" (click)="load()">Try again</button></div>
      }

      <section class="panel">
        <div class="rows" role="table" aria-label="Settled hands">
          <div class="row head" role="row">
            <span>Settled</span><span>Table · hand</span><span>Players</span><span>Won by</span>
            <span class="num">Paid</span><span>Boards</span>
          </div>
          @for (s of records(); track s.id) {
            <a class="row" role="row" [routerLink]="[s.id]" data-cy="admin-settlement-row">
              <span class="muted small">{{ s.settledAt | date: 'd MMM y, HH:mm:ss' }}</span>
              <span class="name">
                <span>{{ s.tableName ?? 'Closed table' }} · #{{ s.handNumber }}</span>
                <span class="muted small">{{ s.gameId }}</span>
              </span>
              <span class="small">{{ s.players.join(', ') }}</span>
              <span class="small">{{ s.winners.join(', ') || '—' }}</span>
              <span class="num numeric">{{ s.totalPaid | number }}@if (s.totalRake > 0) {<span class="muted small"> + {{ s.totalRake | number }} rake</span>}</span>
              <span>
                @if (s.runCount === 2) {
                  <span class="status run-twice" data-cy="admin-settlement-run-twice">Run twice</span>
                } @else {
                  <span class="muted small">Once</span>
                }
              </span>
            </a>
          } @empty {
            <p class="muted small" data-cy="admin-settlements-empty">{{ loading() ? 'Loading…' : 'No settled hands found.' }}</p>
          }
        </div>
      </section>
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .search { display: flex; align-items: flex-end; gap: var(--space-2); flex-wrap: wrap; }
    .search label { display: flex; flex-direction: column; gap: var(--space-1); min-width: 16rem; }
    .search label.hand { min-width: 6rem; width: 6rem; }
    .row { grid-template-columns: 10rem minmax(10rem, 1.2fr) minmax(0, 1fr) minmax(0, 0.8fr) 7rem 6rem; }
    .run-twice { background: var(--accent-dim); color: var(--text-primary); }
    @media (width <= 900px) { .row { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } .row.head { display: none; } }
  `],
})
export class AdminSettlementsComponent implements OnInit {
  private readonly api = inject(AdminSettlementService);
  private readonly route = inject(ActivatedRoute, { optional: true });

  readonly records = signal<HandSettlementSummary[]>([]);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly gameId = signal('');
  readonly handNumber = signal<number | null>(null);

  ngOnInit(): void {
    // Opened from a table or a player's hand: that table's hands, or that one hand.
    const query = this.route?.snapshot.queryParamMap;
    const hand = query?.get('handNumber');
    this.gameId.set(query?.get('gameId') ?? '');
    this.handNumber.set(hand && /^\d+$/.test(hand) ? Number(hand) : null);
    this.load();
  }

  search(): void {
    this.load();
  }

  clear(): void {
    this.gameId.set('');
    this.handNumber.set(null);
    this.load();
  }

  load(): void {
    const gameId = this.gameId().trim();
    if (gameId && !/^[0-9a-f-]{8,}$/i.test(gameId)) {
      this.error.set('A table id looks like 5e683d40-c5e9-4bee-ac50-6d7e7f6971f2.');
      return;
    }
    this.loading.set(true);
    this.error.set(null);
    this.api.list({ gameId: gameId || null, handNumber: this.handNumber() || null, limit: 100 }).subscribe({
      next: records => {
        this.records.set(records);
        this.loading.set(false);
      },
      error: (err: HttpErrorResponse) => {
        this.loading.set(false);
        this.error.set(err.error?.message ?? 'The settled hands could not be loaded.');
      },
    });
  }
}
