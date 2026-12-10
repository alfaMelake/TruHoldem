import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { AdminDepositRow, AdminPage, WalletQueues } from '../../model/admin-wallet';
import { DepositStatus, PaymentMethod } from '../../model/wallet';
import { AdminWalletService } from '../../services/admin-wallet.service';
import { birr, messageOf } from '../admin-format';
import { ADMIN_PAGE_STYLES } from '../admin-page.styles';

const TABS: { label: string; statuses: DepositStatus[] }[] = [
  { label: 'Waiting', statuses: ['PENDING'] },
  { label: 'Approved', statuses: ['APPROVED'] },
  { label: 'Rejected', statuses: ['REJECTED'] },
  { label: 'Reversed', statuses: ['REVERSED'] },
  { label: 'Cancelled', statuses: ['CANCELLED'] },
  { label: 'All', statuses: [] },
];

/**
 * Deposit requests: the waiting queue first. A request is a player's word that they paid; it
 * becomes money only when an administrator has found the payment on the provider's own
 * statement and approves it.
 */
@Component({
  selector: 'app-admin-deposits',
  standalone: true,
  imports: [DatePipe, FormsModule, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-deposits">
      <header class="page-head">
        <div>
          <h1>Deposits</h1>
          <p class="muted small">Amounts in birr. Approve only what the provider's statement shows arrived.</p>
        </div>
        @if (queues(); as q) {
          <span class="status" data-status="PENDING" data-cy="admin-deposits-waiting">
            {{ q.deposits['PENDING']?.count ?? 0 }} waiting · {{ birr(q.deposits['PENDING']?.amount ?? 0) }}</span>
        }
      </header>

      <div class="tabs" role="tablist">
        @for (t of tabs; track t.label; let i = $index) {
          <button type="button" role="tab" class="btn btn-sm" [class.btn-primary]="tab() === i" [class.btn-ghost]="tab() !== i"
            [attr.aria-selected]="tab() === i" (click)="pickTab(i)" [attr.data-cy]="'admin-deposits-tab-' + i">{{ t.label }}</button>
        }
      </div>

      <form class="toolbar" (ngSubmit)="search(0)">
        <label class="field"><span class="field-label">Player, reference or payment reference</span>
          <input class="form-control" name="q" [ngModel]="q()" (ngModelChange)="q.set($event)" data-cy="admin-deposits-q" /></label>
        <label class="field"><span class="field-label">Method</span>
          <select class="form-control" name="method" [ngModel]="method()" (ngModelChange)="method.set($event || null)">
            <option [ngValue]="null">Any</option><option value="TELEBIRR">Telebirr</option><option value="CBE">CBE</option>
          </select></label>
        <label class="field"><span class="field-label">From</span>
          <input class="form-control" type="date" name="from" [ngModel]="from()" (ngModelChange)="from.set($event)" /></label>
        <label class="field"><span class="field-label">To</span>
          <input class="form-control" type="date" name="to" [ngModel]="to()" (ngModelChange)="to.set($event)" /></label>
        <button type="submit" class="btn btn-secondary">Search</button>
      </form>

      @if (error()) {
        <div class="banner danger" role="alert">{{ error() }}</div>
      }

      <section class="panel">
        <div class="rows" role="table" aria-label="Deposit requests">
          <div class="row head" role="row"><span>Reference</span><span>Player</span><span>Method</span><span class="num">Amount</span>
            <span>Payment reference</span><span>Asked</span><span>Status</span></div>
          @for (d of page()?.items ?? []; track d.id) {
            <a class="row" role="row" [routerLink]="['/admin/wallet/deposits', d.id]" data-cy="admin-deposit-row">
              <span class="mono">{{ d.reference }}</span>
              <span>{{ d.username }}</span>
              <span>{{ d.method === 'TELEBIRR' ? 'Telebirr' : 'CBE' }}</span>
              <span class="num numeric">{{ birr(d.amount) }}</span>
              <span class="mono">{{ d.providerReference }}
                @if (d.referenceSeenElsewhere) { <span class="status" data-status="REJECTED" title="Another request names this payment">Seen twice</span> }</span>
              <span class="small muted">{{ d.createdAt | date: 'd MMM, HH:mm' }}{{ d.evidenceCount ? ' · ' + d.evidenceCount + ' file' + (d.evidenceCount === 1 ? '' : 's') : '' }}</span>
              <span><span class="status" [attr.data-status]="d.status">{{ d.status }}</span></span>
            </a>
          } @empty {
            <p class="muted small">{{ loading() ? 'Loading…' : 'No requests here.' }}</p>
          }
        </div>
        @if (page(); as p) {
          <div class="pager">
            <span class="muted">{{ p.total }} in all</span>
            <button type="button" class="btn btn-ghost btn-sm" [disabled]="p.page === 0" (click)="search(p.page - 1)">Previous</button>
            <span class="muted">page {{ p.page + 1 }}</span>
            <button type="button" class="btn btn-ghost btn-sm" [disabled]="(p.page + 1) * p.size >= p.total" (click)="search(p.page + 1)">Next</button>
          </div>
        }
      </section>
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .tabs { display: flex; gap: var(--space-1); flex-wrap: wrap; margin-bottom: var(--space-3); }
    .row { grid-template-columns: 8rem minmax(0, 1fr) 5.5rem 7rem minmax(0, 1.2fr) 9rem 7rem; }
    select.form-control { padding-block: 6px; }
    @media (width <= 1000px) { .row { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } .row.head { display: none; } }
  `],
})
export class AdminDepositsComponent implements OnInit {
  private readonly api = inject(AdminWalletService);

  readonly tabs = TABS;
  readonly tab = signal(0);
  readonly q = signal('');
  readonly method = signal<PaymentMethod | null>(null);
  readonly from = signal('');
  readonly to = signal('');
  readonly page = signal<AdminPage<AdminDepositRow> | null>(null);
  readonly queues = signal<WalletQueues | null>(null);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly birr = birr;

  ngOnInit(): void {
    this.search(0);
  }

  pickTab(index: number): void {
    this.tab.set(index);
    this.search(0);
  }

  search(page: number): void {
    this.loading.set(true);
    this.error.set(null);
    this.api.queues().subscribe({ next: q => this.queues.set(q), error: () => this.queues.set(null) });
    this.api.deposits({
      status: TABS[this.tab()].statuses, method: this.method(), q: this.q().trim() || null,
      from: this.from() || null, to: this.to() || null, page, size: 50,
    }).subscribe({
      next: result => {
        this.page.set(result);
        this.loading.set(false);
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The deposits could not be loaded.'));
      },
    });
  }
}
