import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { AdminPlayerWallet, PlatformTotals } from '../../model/admin-wallet';
import { AdminWalletService } from '../../services/admin-wallet.service';
import { birr, messageOf } from '../admin-format';
import { ADMIN_PAGE_STYLES } from '../admin-page.styles';

/** Players' wallets: find one by name or user id; and what everyone's wallets and the house hold. */
@Component({
  selector: 'app-admin-player-wallets',
  standalone: true,
  imports: [FormsModule, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-player-wallets">
      <header class="page-head">
        <div>
          <h1>Player wallets</h1>
          <p class="muted small">Balances in birr, as the ledger holds them.</p>
        </div>
      </header>

      @if (totals(); as t) {
        <div class="tiles">
          <div class="panel tile"><span class="tile-label">Players' available</span><span class="tile-value">{{ birr(t.playersAvailable) }}</span></div>
          <div class="panel tile"><span class="tile-label">Held for withdrawals</span><span class="tile-value">{{ birr(t.playersHeld) }}</span></div>
          <div class="panel tile"><span class="tile-label">At tables</span><span class="tile-value">{{ birr(t.tablesEscrow) }}</span></div>
          <div class="panel tile"><span class="tile-label">Deposits received</span><span class="tile-value">{{ birr(t.depositsReceived) }}</span></div>
          <div class="panel tile"><span class="tile-label">Withdrawals paid</span><span class="tile-value">{{ birr(t.withdrawalsPaid) }}</span></div>
          <div class="panel tile"><span class="tile-label">Rake earned</span><span class="tile-value">{{ birr(t.rake) }}</span></div>
          <div class="panel tile"><span class="tile-label">Adjustments, net</span><span class="tile-value">{{ birr(t.adjustments) }}</span>
            <span class="tile-sub">debits less credits, to the house</span></div>
        </div>
      }

      <form class="toolbar" (ngSubmit)="search()">
        <label class="field"><span class="field-label">Name or user id</span>
          <input class="form-control" name="q" required [ngModel]="q()" (ngModelChange)="q.set($event)" data-cy="admin-wallets-search" /></label>
        <button type="submit" class="btn btn-secondary" [disabled]="!q().trim()">Find</button>
      </form>
      @if (error()) {
        <div class="banner danger" role="alert">{{ error() }}</div>
      }

      @if (searched()) {
        <section class="panel">
          <div class="rows">
            <div class="row head"><span>Player</span><span class="num">Available</span><span class="num">Held</span>
              <span class="num">At tables</span><span class="num">Deposits waiting</span></div>
            @for (w of found(); track w.userId) {
              <a class="row" [routerLink]="['/admin/wallet/players', w.userId]" data-cy="admin-wallet-row">
                <span class="name">{{ w.username }} @if (!w.active) { <span class="status">Account off</span> }</span>
                <span class="num numeric">{{ birr(w.available) }}</span><span class="num numeric">{{ birr(w.held) }}</span>
                <span class="num numeric">{{ birr(w.atTables) }}</span><span class="num numeric">{{ birr(w.pendingDeposits) }}</span>
              </a>
            } @empty { <p class="muted small">{{ loading() ? 'Looking…' : 'Nobody by that name.' }}</p> }
          </div>
        </section>
      }
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .row { grid-template-columns: minmax(0, 1.4fr) repeat(4, minmax(0, 1fr)); }
  `],
})
export class AdminPlayerWalletsComponent implements OnInit {
  private readonly api = inject(AdminWalletService);

  readonly q = signal('');
  readonly found = signal<AdminPlayerWallet[]>([]);
  readonly totals = signal<PlatformTotals | null>(null);
  readonly loading = signal(false);
  readonly searched = signal(false);
  readonly error = signal<string | null>(null);
  readonly birr = birr;

  ngOnInit(): void {
    this.api.totals().subscribe({
      next: totals => this.totals.set(totals),
      error: err => this.error.set(messageOf(err, 'The totals could not be loaded.')),
    });
  }

  search(): void {
    const q = this.q().trim();
    if (!q) return;
    this.loading.set(true);
    this.searched.set(true);
    this.error.set(null);
    this.api.players(q).subscribe({
      next: found => {
        this.found.set(found);
        this.loading.set(false);
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The search failed.'));
      },
    });
  }
}
