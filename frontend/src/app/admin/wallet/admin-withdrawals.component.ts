import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { AdminPage, AdminWithdrawalRow, WalletQueues } from '../../model/admin-wallet';
import { PaymentMethod, WithdrawalStatus } from '../../model/wallet';
import { AdminWalletService } from '../../services/admin-wallet.service';
import { birr, messageOf } from '../admin-format';
import { ADMIN_PAGE_STYLES } from '../admin-page.styles';

const TABS: { label: string; statuses: WithdrawalStatus[] }[] = [
  { label: 'Waiting', statuses: ['PENDING'] },
  { label: 'Approved', statuses: ['APPROVED'] },
  { label: 'Being paid', statuses: ['PROCESSING'] },
  { label: 'Paid', statuses: ['COMPLETED'] },
  { label: 'Rejected or failed', statuses: ['REJECTED', 'FAILED'] },
  { label: 'Cancelled', statuses: ['CANCELLED'] },
  { label: 'All', statuses: [] },
];

/**
 * Withdrawal requests, each holding its amount out of the player's balance until it is paid or
 * given back: waiting, approved, being paid, then paid -- or rejected, failed or cancelled.
 */
@Component({
  selector: 'app-admin-withdrawals',
  standalone: true,
  imports: [DatePipe, FormsModule, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-withdrawals">
      <header class="page-head">
        <div>
          <h1>Withdrawals</h1>
          <p class="muted small">Amounts in birr. The amount is held from the player's balance until paid or given back.</p>
        </div>
        @if (queues(); as q) {
          <span class="status" data-status="PENDING">{{ q.withdrawals['PENDING']?.count ?? 0 }} waiting ·
            {{ q.withdrawals['APPROVED']?.count ?? 0 }} approved · {{ q.withdrawals['PROCESSING']?.count ?? 0 }} being paid</span>
        }
      </header>

      <div class="tabs" role="tablist">
        @for (t of tabs; track t.label; let i = $index) {
          <button type="button" role="tab" class="btn btn-sm" [class.btn-primary]="tab() === i" [class.btn-ghost]="tab() !== i"
            [attr.aria-selected]="tab() === i" (click)="pickTab(i)" [attr.data-cy]="'admin-withdrawals-tab-' + i">{{ t.label }}</button>
        }
      </div>

      <form class="toolbar" (ngSubmit)="search(0)">
        <label class="field"><span class="field-label">Player or reference</span>
          <input class="form-control" name="q" [ngModel]="q()" (ngModelChange)="q.set($event)" /></label>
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
        <div class="rows" role="table" aria-label="Withdrawal requests">
          <div class="row head" role="row"><span>Reference</span><span>Player</span><span>Pay to</span><span class="num">Amount</span>
            <span>Asked</span><span>Status</span></div>
          @for (w of page()?.items ?? []; track w.id) {
            <a class="row" role="row" [routerLink]="['/admin/wallet/withdrawals', w.id]" data-cy="admin-withdrawal-row">
              <span class="mono">{{ w.reference }}</span>
              <span>{{ w.username }}</span>
              <span class="small">{{ w.method === 'TELEBIRR' ? 'Telebirr' : 'CBE' }} {{ w.payeeAccount }}<span class="muted"> · {{ w.payeeName }}</span></span>
              <span class="num numeric">{{ birr(w.amount) }}</span>
              <span class="small muted">{{ w.createdAt | date: 'd MMM, HH:mm' }}</span>
              <span><span class="status" [attr.data-status]="w.status">{{ w.status }}</span></span>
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
    .row { grid-template-columns: 8rem minmax(0, 0.9fr) minmax(0, 1.6fr) 7rem 8rem 7rem; }
    select.form-control { padding-block: 6px; }
    @media (width <= 1000px) { .row { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } .row.head { display: none; } }
  `],
})
export class AdminWithdrawalsComponent implements OnInit {
  private readonly api = inject(AdminWalletService);

  readonly tabs = TABS;
  readonly tab = signal(0);
  readonly q = signal('');
  readonly method = signal<PaymentMethod | null>(null);
  readonly from = signal('');
  readonly to = signal('');
  readonly page = signal<AdminPage<AdminWithdrawalRow> | null>(null);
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
    this.api.withdrawals({
      status: TABS[this.tab()].statuses, method: this.method(), q: this.q().trim() || null,
      from: this.from() || null, to: this.to() || null, page, size: 50,
    }).subscribe({
      next: result => {
        this.page.set(result);
        this.loading.set(false);
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The withdrawals could not be loaded.'));
      },
    });
  }
}
