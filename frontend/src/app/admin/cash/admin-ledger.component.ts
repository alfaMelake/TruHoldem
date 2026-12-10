import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';

import { AdminPage, LEDGER_KINDS, LedgerRow, LedgerSearch } from '../../model/admin-wallet';
import { AdminWalletService } from '../../services/admin-wallet.service';
import { birr, messageOf } from '../admin-format';
import { ADMIN_PAGE_STYLES } from '../admin-page.styles';

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** What each kind of transaction is, in words. */
export const KIND_NAMES: Record<string, string> = {
  DEPOSIT: 'Deposit', DEPOSIT_REVERSAL: 'Deposit reversed', WITHDRAWAL_HOLD: 'Withdrawal held',
  WITHDRAWAL_RELEASE: 'Withdrawal given back', WITHDRAWAL_PAYOUT: 'Withdrawal paid', BUY_IN: 'Buy-in', REBUY: 'Refill',
  TOP_UP: 'Top-up', CASH_OUT: 'Cash-out', RAKE: 'Rake', ADMIN_CREDIT: 'Credit by an administrator',
  ADMIN_DEBIT: 'Debit by an administrator', REVERSAL: 'Reversal',
};

/**
 * Every movement of money, as the ledger holds it: each transaction with its legs, which always
 * add up to nothing. Searchable by transaction, player, table, hand, kind and day.
 */
@Component({
  selector: 'app-admin-ledger',
  standalone: true,
  imports: [DatePipe, FormsModule, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-ledger">
      <header class="page-head">
        <div>
          <h1>Activity</h1>
          <p class="muted small">The ledger, newest first: buy-ins, cash-outs, top-ups, rake, deposits, withdrawals,
            adjustments and reversals. Amounts in birr.</p>
        </div>
      </header>

      <form class="panel" (ngSubmit)="search(0)" data-cy="admin-ledger-filters">
        <div class="kv">
          <label class="field"><span class="field-label">Transaction id</span>
            <input class="form-control" name="tx" [ngModel]="filters().transactionId" (ngModelChange)="patch({ transactionId: $event })" /></label>
          <label class="field"><span class="field-label">Player (user id)</span>
            <input class="form-control" name="user" [ngModel]="filters().userId" (ngModelChange)="patch({ userId: $event })"
              data-cy="admin-ledger-user" /></label>
          <label class="field"><span class="field-label">Table id</span>
            <input class="form-control" name="table" [ngModel]="filters().tableId" (ngModelChange)="patch({ tableId: $event })" /></label>
          <label class="field"><span class="field-label">Hand</span>
            <input class="form-control" type="number" name="hand" min="1" [ngModel]="filters().hand"
              (ngModelChange)="patch({ hand: $event === '' || $event === null ? null : +$event })" /></label>
          <label class="field"><span class="field-label">From</span>
            <input class="form-control" type="date" name="from" [ngModel]="filters().from" (ngModelChange)="patch({ from: $event })" /></label>
          <label class="field"><span class="field-label">To</span>
            <input class="form-control" type="date" name="to" [ngModel]="filters().to" (ngModelChange)="patch({ to: $event })" /></label>
        </div>
        <fieldset class="kinds section-gap">
          <legend class="field-label">Kinds (none chosen: every kind)</legend>
          @for (k of kinds; track k) {
            <label class="check"><input type="checkbox" [checked]="(filters().kind ?? []).includes(k)" (change)="toggleKind(k)" />
              {{ kindName(k) }}</label>
          }
        </fieldset>
        <div class="actions section-gap">
          <button type="submit" class="btn btn-primary" data-cy="admin-ledger-search">Search</button>
          <button type="button" class="btn btn-secondary" (click)="clear()">Clear</button>
        </div>
      </form>

      @if (error()) {
        <div class="banner danger" role="alert">{{ error() }}</div>
      }

      <section class="panel">
        <div class="rows" role="table" aria-label="Ledger">
          <div class="row head" role="row"><span>When</span><span>What</span><span>Player</span><span>Table · hand</span>
            <span>Legs</span></div>
          @for (t of page()?.items ?? []; track t.id) {
            <div class="row" role="row" data-cy="admin-ledger-row">
              <span class="small">{{ t.at | date: 'd MMM y, HH:mm:ss' }}<span class="muted mono block">{{ t.id.slice(0, 8) }}</span></span>
              <span class="name">{{ kindName(t.kind) }}<span class="muted small">{{ t.memo ?? '' }}{{ t.adminName ? ' · by ' + t.adminName : '' }}</span></span>
              <span class="small">@if (t.userId) { <a [routerLink]="['/admin/wallet/players', t.userId]">{{ t.username ?? t.userId.slice(0, 8) }}</a> }</span>
              <span class="small mono">{{ t.tableId ? t.tableId.slice(0, 8) : '' }}{{ t.handNumber !== null ? ' #' + t.handNumber : '' }}</span>
              <span class="legs">
                @for (l of t.legs; track $index) {
                  <span class="leg"><span class="muted">{{ accountName(l.accountType) }}</span>
                    <span class="numeric" [class.up]="l.amount > 0" [class.down]="l.amount < 0">{{ l.amount > 0 ? '+' : '' }}{{ birr(l.amount) }}</span></span>
                }
              </span>
            </div>
          } @empty {
            <p class="muted small">{{ loading() ? 'Loading…' : 'Nothing matches.' }}</p>
          }
        </div>
        @if (page(); as p) {
          <div class="pager">
            <span class="muted">{{ p.total }} in all</span>
            <button type="button" class="btn btn-ghost btn-sm" [disabled]="p.page === 0" (click)="search(p.page - 1)">Newer</button>
            <span class="muted">page {{ p.page + 1 }}</span>
            <button type="button" class="btn btn-ghost btn-sm" [disabled]="(p.page + 1) * p.size >= p.total" (click)="search(p.page + 1)">Older</button>
          </div>
        }
      </section>
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .row { grid-template-columns: 9.5rem minmax(0, 1.2fr) 8rem 7rem minmax(0, 1.6fr); align-items: start; }
    .legs { display: flex; flex-direction: column; gap: 2px; font-size: var(--text-xs); }
    .leg { display: flex; justify-content: space-between; gap: var(--space-2); }
    .block { display: block; }
    .kinds { display: flex; flex-wrap: wrap; gap: var(--space-2) var(--space-4); border: 0; padding: 0; margin-inline: 0; }
    .check { display: inline-flex; align-items: center; gap: var(--space-1); font-size: var(--text-sm); color: var(--text-secondary); }
    @media (width <= 1000px) { .row { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } .row.head { display: none; } }
  `],
})
export class AdminLedgerComponent implements OnInit {
  private readonly api = inject(AdminWalletService);
  private readonly route = inject(ActivatedRoute, { optional: true });

  readonly page = signal<AdminPage<LedgerRow> | null>(null);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly filters = signal<LedgerSearch>({ kind: [] });

  readonly kinds = LEDGER_KINDS;
  readonly birr = birr;

  ngOnInit(): void {
    const query = this.route?.snapshot.queryParamMap;
    const hand = query?.get('hand');
    this.filters.set({
      userId: query?.get('userId') ?? null,
      tableId: query?.get('tableId') ?? null,
      hand: hand ? Number(hand) : null,
      kind: query?.getAll('kind') ?? [],
    });
    this.search(0);
  }

  patch(change: Partial<LedgerSearch>): void {
    this.filters.update(f => ({ ...f, ...change }));
  }

  toggleKind(kind: string): void {
    this.filters.update(f => {
      const kinds = f.kind ?? [];
      return { ...f, kind: kinds.includes(kind) ? kinds.filter(k => k !== kind) : [...kinds, kind] };
    });
  }

  clear(): void {
    this.filters.set({ kind: [] });
    this.search(0);
  }

  kindName(kind: string): string {
    return KIND_NAMES[kind] ?? kind;
  }

  accountName(type: string): string {
    const names: Record<string, string> = {
      PLAYER_AVAILABLE: 'Player, available', PLAYER_WITHDRAWAL_HOLD: 'Player, held', TABLE_ESCROW: 'Table',
      HOUSE_RAKE: 'House rake', HOUSE_ADJUSTMENTS: 'House adjustments', DEPOSIT_CLEARING: 'Deposits received',
      WITHDRAWAL_CLEARING: 'Withdrawals paid',
    };
    return names[type] ?? type;
  }

  search(page: number): void {
    const f = this.filters();
    for (const [label, id] of [['transaction', f.transactionId], ['player', f.userId], ['table', f.tableId]] as const) {
      if (id && !UUID_PATTERN.test(id.trim())) {
        this.error.set(`That ${label} id is not one: ids look like 5e683d40-c5e9-4bee-ac50-6d7e7f6971f2.`);
        return;
      }
    }
    this.loading.set(true);
    this.error.set(null);
    this.api.ledger({
      transactionId: f.transactionId?.trim() || null, userId: f.userId?.trim() || null, tableId: f.tableId?.trim() || null,
      hand: f.hand ?? null, kind: f.kind ?? [], from: f.from || null, to: f.to || null, page, size: 50,
    }).subscribe({
      next: result => {
        this.page.set(result);
        this.loading.set(false);
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The ledger could not be searched.'));
      },
    });
  }
}
