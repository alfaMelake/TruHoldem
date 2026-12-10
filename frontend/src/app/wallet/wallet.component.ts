import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, signal, untracked } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';

import { IconComponent } from '../shared/icon/icon.component';
import { WalletService, newRequestKey } from '../services/wallet.service';
import {
  DepositMethod,
  DepositRequest,
  PaymentMethod,
  WalletMethods,
  WalletTransaction,
  WithdrawalMethod,
  WithdrawalRequest,
  formatBirr,
} from '../model/wallet';

type Tab = 'deposit' | 'withdraw' | 'history';

/** What each kind of movement is called on the player's history. */
const KIND_LABELS: Record<string, string> = {
  DEPOSIT: 'Deposit',
  DEPOSIT_REVERSAL: 'Deposit reversed',
  WITHDRAWAL_HOLD: 'Withdrawal requested',
  WITHDRAWAL_RELEASE: 'Withdrawal returned',
  WITHDRAWAL_PAYOUT: 'Withdrawal paid',
  BUY_IN: 'Buy-in',
  REBUY: 'Refill',
  TOP_UP: 'Top-up',
  CASH_OUT: 'Cash-out',
  ADMIN_CREDIT: 'Credit',
  ADMIN_DEBIT: 'Debit',
  REVERSAL: 'Reversal',
};

/** How a request's status reads to the player. */
const STATUS_LABELS: Record<string, string> = {
  PENDING: 'Waiting for review',
  APPROVED: 'Approved',
  PROCESSING: 'Being paid',
  COMPLETED: 'Paid',
  REJECTED: 'Rejected',
  CANCELLED: 'Cancelled',
  FAILED: 'Failed',
  REVERSED: 'Reversed',
};

/**
 * The player's wallet: their money, asking for a deposit to be credited, asking to be paid out,
 * and every movement of their money.
 *
 * <p>Every figure is the server's. A deposit request changes nothing until the platform has
 * checked the payment; a withdrawal sets its amount aside at once and is paid after approval.
 * The lists reload whenever the server says the wallet changed.
 */
@Component({
  selector: 'app-wallet',
  standalone: true,
  imports: [DatePipe, FormsModule, RouterLink, IconComponent],
  templateUrl: './wallet.component.html',
  styleUrl: './wallet.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class WalletComponent implements OnInit {
  protected readonly wallet = inject(WalletService);
  private readonly destroyRef = inject(DestroyRef);

  readonly birr = formatBirr;

  readonly tab = signal<Tab>('deposit');
  readonly methods = signal<WalletMethods | null>(null);
  readonly deposits = signal<DepositRequest[]>([]);
  readonly withdrawals = signal<WithdrawalRequest[]>([]);
  readonly history = signal<WalletTransaction[]>([]);
  readonly historyPage = signal(0);
  readonly historyTotal = signal(0);
  readonly loadError = signal<string | null>(null);

  // ----------------------------------------------------------------- deposit form --
  readonly depositMethod = signal<PaymentMethod | null>(null);
  depositAmount = '';
  depositReference = '';
  depositPayerAccount = '';
  depositPayerName = '';
  depositNote = '';
  depositFile: File | null = null;
  readonly depositBusy = signal(false);
  readonly depositError = signal<string | null>(null);
  readonly depositDone = signal<string | null>(null);
  private depositKey = newRequestKey();

  // -------------------------------------------------------------- withdrawal form --
  readonly withdrawalMethod = signal<PaymentMethod | null>(null);
  withdrawalAmount = '';
  withdrawalPayeeName = '';
  withdrawalPayeeAccount = '';
  withdrawalNote = '';
  readonly withdrawalBusy = signal(false);
  readonly withdrawalError = signal<string | null>(null);
  readonly withdrawalDone = signal<string | null>(null);
  private withdrawalKey = newRequestKey();

  readonly summary = this.wallet.summary;

  /** The deposit method chosen, with where to pay. */
  readonly chosenDeposit = computed<DepositMethod | null>(() =>
    this.methods()?.deposit.find(m => m.method === this.depositMethod()) ?? null);

  readonly chosenWithdrawal = computed<WithdrawalMethod | null>(() =>
    this.methods()?.withdrawal.find(m => m.method === this.withdrawalMethod()) ?? null);

  readonly pendingDeposits = computed(() => this.deposits().filter(d => d.status === 'PENDING').length);

  /** Reload the lists whenever the server says the wallet changed. */
  private readonly onChange = effect(() => {
    this.wallet.changes();
    untracked(() => this.loadLists());
  });

  ngOnInit(): void {
    this.wallet.refresh();
    this.wallet.methods().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: methods => {
        this.methods.set(methods);
        if (!this.depositMethod() && methods.deposit.length) this.depositMethod.set(methods.deposit[0].method);
        if (!this.withdrawalMethod() && methods.withdrawal.length) this.withdrawalMethod.set(methods.withdrawal[0].method);
      },
      error: err => this.loadError.set(this.message(err, 'The wallet could not be loaded.')),
    });
    this.loadHistory(0);
  }

  select(tab: Tab): void {
    this.tab.set(tab);
    if (tab === 'history') this.loadHistory(this.historyPage());
  }

  private loadLists(): void {
    this.wallet.deposits(20).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: list => this.deposits.set(list),
      error: err => this.loadError.set(this.message(err, 'Your deposit requests could not be loaded.')),
    });
    this.wallet.withdrawals(20).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: list => this.withdrawals.set(list),
      error: err => this.loadError.set(this.message(err, 'Your withdrawal requests could not be loaded.')),
    });
    if (this.tab() === 'history') this.loadHistory(this.historyPage());
  }

  loadHistory(page: number): void {
    this.wallet.history(Math.max(0, page), 20).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: result => {
        this.history.set(result.items);
        this.historyPage.set(result.page);
        this.historyTotal.set(result.total);
      },
      error: err => this.loadError.set(this.message(err, 'Your history could not be loaded.')),
    });
  }

  readonly historyPages = computed(() => Math.max(1, Math.ceil(this.historyTotal() / 20)));

  // --------------------------------------------------------------------- deposits --

  onFile(event: Event): void {
    const input = event.target as HTMLInputElement;
    this.depositFile = input.files?.[0] ?? null;
  }

  submitDeposit(): void {
    const method = this.depositMethod();
    if (!method || this.depositBusy()) return;
    this.depositBusy.set(true);
    this.depositError.set(null);
    this.depositDone.set(null);
    this.wallet.createDeposit({
      method,
      amount: this.depositAmount.trim(),
      providerReference: this.depositReference.trim(),
      payerAccount: this.depositPayerAccount.trim(),
      payerName: this.depositPayerName.trim() || null,
      note: this.depositNote.trim() || null,
    }, this.depositKey).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: deposit => {
        const file = this.depositFile;
        const done = () => {
          this.depositBusy.set(false);
          this.depositDone.set(`Request ${deposit.reference} sent. Your balance changes once we have checked the payment.`);
          this.resetDepositForm();
          this.loadLists();
        };
        if (!file) {
          done();
          return;
        }
        this.wallet.attachEvidence(deposit.id, file).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
          next: done,
          error: err => {
            done();
            this.depositError.set(`The request was sent, but the receipt was not attached: ${this.message(err, 'try again from the list below')}`);
          },
        });
      },
      error: err => {
        this.depositBusy.set(false);
        this.depositError.set(this.message(err, 'The request could not be sent.'));
      },
    });
  }

  attachLater(deposit: DepositRequest, event: Event): void {
    const file = (event.target as HTMLInputElement).files?.[0];
    if (!file) return;
    this.wallet.attachEvidence(deposit.id, file).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => this.loadLists(),
      error: err => this.depositError.set(this.message(err, 'The receipt could not be attached.')),
    });
  }

  cancelDeposit(deposit: DepositRequest): void {
    if (!confirm(`Cancel deposit request ${deposit.reference}?`)) return;
    this.wallet.cancelDeposit(deposit.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => this.loadLists(),
      error: err => this.depositError.set(this.message(err, 'The request could not be cancelled.')),
    });
  }

  private resetDepositForm(): void {
    this.depositAmount = '';
    this.depositReference = '';
    this.depositNote = '';
    this.depositFile = null;
    this.depositKey = newRequestKey();
  }

  // ------------------------------------------------------------------ withdrawals --

  submitWithdrawal(): void {
    const method = this.withdrawalMethod();
    if (!method || this.withdrawalBusy()) return;
    if (!confirm(`Ask to be paid ${this.withdrawalAmount.trim()} birr? The amount is set aside from your balance now.`)) {
      return;
    }
    this.withdrawalBusy.set(true);
    this.withdrawalError.set(null);
    this.withdrawalDone.set(null);
    this.wallet.createWithdrawal({
      method,
      amount: this.withdrawalAmount.trim(),
      payeeName: this.withdrawalPayeeName.trim(),
      payeeAccount: this.withdrawalPayeeAccount.trim(),
      note: this.withdrawalNote.trim() || null,
    }, this.withdrawalKey).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: withdrawal => {
        this.withdrawalBusy.set(false);
        this.withdrawalDone.set(`Request ${withdrawal.reference} sent: ${formatBirr(withdrawal.amount)} birr is set aside until it is paid.`);
        this.withdrawalAmount = '';
        this.withdrawalNote = '';
        this.withdrawalKey = newRequestKey();
        this.loadLists();
      },
      error: err => {
        this.withdrawalBusy.set(false);
        this.withdrawalError.set(this.message(err, 'The request could not be sent.'));
      },
    });
  }

  cancelWithdrawal(withdrawal: WithdrawalRequest): void {
    if (!confirm(`Cancel withdrawal ${withdrawal.reference}? The amount goes back to your available balance.`)) return;
    this.wallet.cancelWithdrawal(withdrawal.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => this.loadLists(),
      error: err => this.withdrawalError.set(this.message(err, 'The request could not be cancelled.')),
    });
  }

  // ---------------------------------------------------------------------- helpers --

  kindLabel(kind: string): string {
    return KIND_LABELS[kind] ?? kind;
  }

  statusLabel(status: string): string {
    return STATUS_LABELS[status] ?? status;
  }

  methodLabel(method: string): string {
    return method === 'TELEBIRR' ? 'Telebirr' : method === 'CBE' ? 'CBE' : method;
  }

  private message(err: unknown, fallback: string): string {
    if (err instanceof HttpErrorResponse) {
      const body = err.error as { message?: string } | null;
      if (body?.message) return body.message;
      if (err.status === 0) return 'The server could not be reached. Check your connection and try again.';
    }
    return fallback;
  }
}
