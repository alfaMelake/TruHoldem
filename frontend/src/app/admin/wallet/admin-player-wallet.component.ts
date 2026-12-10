import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';

import { AdminPlayerWallet, LedgerRow } from '../../model/admin-wallet';
import { AdminWalletService } from '../../services/admin-wallet.service';
import { newRequestKey } from '../../services/wallet.service';
import { AdminConfirmDialogComponent, AdminConfirmation } from '../admin-confirm-dialog.component';
import { birr, messageOf } from '../admin-format';
import { ADMIN_PAGE_STYLES } from '../admin-page.styles';
import { KIND_NAMES } from '../cash/admin-ledger.component';

/**
 * One player's wallet: balances, recent movements, and an administrator's credit or debit.
 * An adjustment needs a reason and a confirmation, moves money against the house's adjustment
 * account in the ledger, and is made once even if sent twice.
 */
@Component({
  selector: 'app-admin-player-wallet',
  standalone: true,
  imports: [DatePipe, FormsModule, RouterLink, AdminConfirmDialogComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-player-wallet">
      <a routerLink="/admin/wallet/players" class="small">← Player wallets</a>
      @if (error()) { <div class="banner danger section-gap" role="alert">{{ error() }}</div> }
      @if (notice()) { <div class="banner ok section-gap" role="status">{{ notice() }}</div> }

      @if (wallet(); as w) {
        <header class="page-head section-gap">
          <div>
            <h1>{{ w.username }}</h1>
            <p class="muted small mono">{{ w.userId }}</p>
          </div>
          <div class="actions">
            <a class="btn btn-ghost btn-sm" [routerLink]="['/admin/cash/players', w.userId]">Cash games</a>
            <a class="btn btn-ghost btn-sm" routerLink="/admin/cash/activity" [queryParams]="{ userId: w.userId }">All activity</a>
          </div>
        </header>

        <div class="tiles">
          <div class="panel tile" data-cy="admin-wallet-available"><span class="tile-label">Available</span><span class="tile-value">{{ birr(w.available) }}</span></div>
          <div class="panel tile"><span class="tile-label">Held for withdrawals</span><span class="tile-value">{{ birr(w.held) }}</span></div>
          <div class="panel tile"><span class="tile-label">At tables</span><span class="tile-value">{{ birr(w.atTables) }}</span></div>
          <div class="panel tile"><span class="tile-label">Deposits waiting</span><span class="tile-value">{{ birr(w.pendingDeposits) }}</span></div>
          <div class="panel tile"><span class="tile-label">Approved deposits, ever</span><span class="tile-value">{{ birr(w.approvedDeposits) }}</span></div>
          <div class="panel tile"><span class="tile-label">Withdrawals paid, ever</span><span class="tile-value">{{ birr(w.paidWithdrawals) }}</span></div>
        </div>

        <form class="panel" (ngSubmit)="ask()" data-cy="admin-adjust-form">
          <h2>Credit or debit</h2>
          <p class="muted small">For corrections only. The house's adjustment account takes the other side, and the audit log keeps the reason.</p>
          <div class="toolbar">
            <label class="field"><span class="field-label">Direction</span>
              <select class="form-control" name="direction" [ngModel]="direction()" (ngModelChange)="direction.set($event)" data-cy="admin-adjust-direction">
                <option value="CREDIT">Credit (give)</option><option value="DEBIT">Debit (take)</option>
              </select></label>
            <label class="field"><span class="field-label">Amount (birr)</span>
              <input class="form-control" name="amount" inputmode="decimal" [ngModel]="amount()" (ngModelChange)="amount.set($event)"
                data-cy="admin-adjust-amount" /></label>
            <button type="submit" class="btn btn-secondary" [disabled]="!!amountProblem()" data-cy="admin-adjust-submit">Continue…</button>
          </div>
          @if (amount() && amountProblem()) { <p class="field-hint" role="alert">{{ amountProblem() }}</p> }
        </form>

        <section class="panel">
          <h2>Recent movements</h2>
          <div class="rows">
            @for (t of recent(); track t.id) {
              <div class="row move"><span class="small">{{ t.at | date: 'd MMM y, HH:mm' }}</span>
                <span>{{ kindName(t.kind) }}<span class="muted small">{{ t.memo ? ' · ' + t.memo : '' }}</span></span>
                <span class="num numeric" [class.up]="playerChange(t) > 0" [class.down]="playerChange(t) < 0">
                  {{ playerChange(t) > 0 ? '+' : '' }}{{ birr(playerChange(t)) }}</span></div>
            } @empty { <p class="muted small">Nothing yet.</p> }
          </div>
        </section>
      } @else if (loading()) {
        <div class="state"><span class="muted">Loading…</span></div>
      }

      @if (confirming() && wallet(); as w) {
        <app-admin-confirm-dialog [title]="(direction() === 'CREDIT' ? 'Credit ' : 'Debit ') + amount() + ' birr?'"
          [confirmLabel]="direction() === 'CREDIT' ? 'Credit' : 'Debit'" [danger]="true"
          [message]="(direction() === 'CREDIT' ? 'Adds it to ' : 'Takes it from ') + w.username + '’s available balance at once' + (direction() === 'DEBIT' ? ', if they have it.' : '.')"
          [busy]="busy()" [error]="dialogError()" (confirmed)="adjust($event)" (cancelled)="confirming.set(false)" />
      }
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .row.move { grid-template-columns: 9rem minmax(0, 1fr) 8rem; margin-bottom: 2px; }
    select.form-control { padding-block: 6px; }
  `],
})
export class AdminPlayerWalletComponent implements OnInit {
  private readonly api = inject(AdminWalletService);
  private readonly route = inject(ActivatedRoute);

  readonly wallet = signal<AdminPlayerWallet | null>(null);
  readonly recent = signal<LedgerRow[]>([]);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly busy = signal(false);
  readonly dialogError = signal<string | null>(null);
  readonly confirming = signal(false);
  readonly direction = signal<'CREDIT' | 'DEBIT'>('CREDIT');
  readonly amount = signal('');
  readonly birr = birr;

  /** One key per adjustment confirmed: a retry of the same one is made once. */
  private key = newRequestKey();
  private userId = '';

  readonly amountProblem = computed(() => {
    const a = this.amount().trim();
    if (!/^\d+(\.\d{1,2})?$/.test(a)) return 'Write the amount in birr, with at most two decimals.';
    if (Number(a) <= 0) return 'The amount is more than 0.';
    return null;
  });

  ngOnInit(): void {
    this.userId = this.route.snapshot.paramMap.get('id') ?? '';
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.api.player(this.userId).subscribe({
      next: wallet => {
        this.wallet.set(wallet);
        this.loading.set(false);
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The wallet could not be loaded.'));
      },
    });
    this.api.ledger({ userId: this.userId, size: 20 }).subscribe({
      next: page => this.recent.set(page.items),
      error: () => this.recent.set([]),
    });
  }

  kindName(kind: string): string {
    return KIND_NAMES[kind] ?? kind;
  }

  /** What a movement did to the player's own accounts. */
  playerChange(t: LedgerRow): number {
    return t.legs.filter(l => l.userId === this.userId && l.accountType.startsWith('PLAYER_'))
      .reduce((sum, l) => sum + l.amount, 0);
  }

  ask(): void {
    if (this.amountProblem()) return;
    this.dialogError.set(null);
    this.notice.set(null);
    this.confirming.set(true);
  }

  adjust(confirmation: AdminConfirmation): void {
    this.busy.set(true);
    this.api.adjust({
      userId: this.userId, direction: this.direction(), amount: this.amount().trim(), reason: confirmation.reason, clientKey: this.key,
    }).subscribe({
      next: wallet => {
        this.busy.set(false);
        this.confirming.set(false);
        this.notice.set(`${this.direction() === 'CREDIT' ? 'Credited' : 'Debited'} ${this.amount().trim()} birr.`);
        this.wallet.set(wallet);
        this.amount.set('');
        this.key = newRequestKey();
        this.load();
      },
      error: err => {
        this.busy.set(false);
        this.dialogError.set(messageOf(err, 'The adjustment could not be made.'));
      },
    });
  }
}
