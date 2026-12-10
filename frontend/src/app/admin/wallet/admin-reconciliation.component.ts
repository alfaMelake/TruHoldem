import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';

import { ReconciliationRun } from '../../model/admin-wallet';
import { AdminWalletService } from '../../services/admin-wallet.service';
import { birr, chips, messageOf } from '../admin-format';
import { ADMIN_PAGE_STYLES } from '../admin-page.styles';

/** What each check found, in words, and what its expected and found figures count. */
const CHECKS: Record<string, { name: string; unit: 'birr' | 'chips' | 'legs' | 'none' }> = {
  LEDGER_UNBALANCED: { name: 'A transaction whose legs do not add up to nothing', unit: 'birr' },
  LEDGER_TOO_FEW_LEGS: { name: 'A transaction with fewer than two legs', unit: 'legs' },
  KEPT_BALANCE_MISMATCH: { name: 'An account whose kept balance differs from its entries', unit: 'birr' },
  NEGATIVE_BALANCE: { name: 'An account below zero that may not be', unit: 'birr' },
  WITHDRAWAL_HOLD_MISMATCH: { name: 'Held money that differs from the open withdrawals', unit: 'birr' },
  DEPOSIT_CREDIT_MISMATCH: { name: 'A deposit credited differently from its request', unit: 'birr' },
  DEPOSIT_REVERSAL_MISMATCH: { name: 'A deposit reversed differently from its request', unit: 'birr' },
  DEPOSIT_WITHOUT_REQUEST: { name: 'Deposit money with no request behind it', unit: 'birr' },
  WITHDRAWAL_HOLD_AMOUNT: { name: 'A withdrawal held for a different amount', unit: 'birr' },
  WITHDRAWAL_RELEASE_MISMATCH: { name: 'A withdrawal given back differently from its request', unit: 'birr' },
  WITHDRAWAL_PAYOUT_MISMATCH: { name: 'A withdrawal paid differently from its request', unit: 'birr' },
  WITHDRAWAL_WITHOUT_REQUEST: { name: 'Withdrawal money with no request behind it', unit: 'birr' },
  RAKE_MISMATCH: { name: 'A hand whose rake differs between its record and the ledger', unit: 'birr' },
  RAKE_WITHOUT_HAND: { name: 'Rake taken with no hand record', unit: 'birr' },
  TABLE_ESCROW_MISMATCH: { name: 'A table whose money differs from its chips', unit: 'birr' },
  TABLE_ESCROW_LEFT_BEHIND: { name: 'Money left with a table that no longer exists', unit: 'birr' },
  SESSION_WITHOUT_SEAT: { name: 'An open stay at a table with no seat', unit: 'none' },
  SESSION_MISMATCH: { name: 'A finished stay whose chips do not add up', unit: 'chips' },
};

/**
 * Whether the books balance. The checks run every hour and on demand; they find, never fix:
 * an issue is for an administrator to look into, and each one says what was expected and found.
 */
@Component({
  selector: 'app-admin-reconciliation',
  standalone: true,
  imports: [DatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-reconciliation">
      <header class="page-head">
        <div>
          <h1>Reconciliation</h1>
          <p class="muted small">Every hour, and when asked. Finds problems; corrects nothing.</p>
        </div>
        <button type="button" class="btn btn-primary" (click)="runNow()" [disabled]="running()" data-cy="admin-reconcile-run">
          {{ running() ? 'Checking…' : 'Check now' }}</button>
      </header>
      @if (error()) {
        <div class="banner danger" role="alert">{{ error() }}</div>
      }

      @if (selected(); as r) {
        <section class="panel" data-cy="admin-reconcile-run-detail">
          <h2>{{ r.startedAt | date: 'd MMM y, HH:mm:ss' }}
            <span class="status" [attr.data-status]="r.issuesFound ? 'ISSUES' : r.error ? 'ERROR' : 'OK'">
              {{ r.error ? 'Did not finish' : r.issuesFound ? r.issuesFound + ' issue' + (r.issuesFound === 1 ? '' : 's') : 'Balanced' }}</span></h2>
          <p class="muted small">{{ r.checksRun }} checks · {{ r.trigger === 'MANUAL' ? 'asked for by ' + (r.triggeredBy ?? 'an administrator') : 'scheduled' }}</p>
          @if (r.error) { <p class="banner danger">{{ r.error }}</p> }
          @for (i of r.issues; track $index) {
            <div class="row issue" data-cy="admin-reconcile-issue">
              <span class="name">{{ checkName(i.check) }}<span class="muted small mono">{{ i.subjectType }} {{ i.subjectId }}</span></span>
              <span class="small">expected {{ amount(i.check, i.expected) }} · found {{ amount(i.check, i.actual) }}</span>
              <span class="small muted">{{ i.detail }}</span>
            </div>
          } @empty {
            @if (!r.error) { <p class="banner ok">Every check passed.</p> }
          }
        </section>
      }

      <section class="panel">
        <h2>Runs</h2>
        <div class="rows">
          @for (r of runs(); track r.id) {
            <button type="button" class="row run" (click)="select(r.id)" [class.is-on]="selected()?.id === r.id">
              <span class="small">{{ r.startedAt | date: 'd MMM y, HH:mm:ss' }}</span>
              <span class="small muted">{{ r.trigger === 'MANUAL' ? (r.triggeredBy ?? 'asked for') : 'scheduled' }}</span>
              <span><span class="status" [attr.data-status]="r.issuesFound ? 'ISSUES' : r.error ? 'ERROR' : 'OK'">
                {{ r.error ? 'Did not finish' : r.issuesFound ? r.issuesFound + ' issues' : 'Balanced' }}</span></span>
            </button>
          } @empty { <p class="muted small">{{ loading() ? 'Loading…' : 'No runs yet.' }}</p> }
        </div>
      </section>
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .row.issue { grid-template-columns: minmax(0, 1.3fr) minmax(0, 1fr) minmax(0, 1.4fr); margin-bottom: 2px; }
    .row.run { grid-template-columns: 11rem minmax(0, 1fr) auto; width: 100%; border: 0; text-align: left; cursor: pointer; font: inherit; }
    .row.run.is-on { outline: 1px solid var(--border-accent); }
  `],
})
export class AdminReconciliationComponent implements OnInit {
  private readonly api = inject(AdminWalletService);

  readonly runs = signal<ReconciliationRun[]>([]);
  readonly selected = signal<ReconciliationRun | null>(null);
  readonly loading = signal(true);
  readonly running = signal(false);
  readonly error = signal<string | null>(null);

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.api.reconciliationRuns(30).subscribe({
      next: runs => {
        this.runs.set(runs);
        this.loading.set(false);
        if (!this.selected() && runs.length) this.select(runs[0].id);
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The runs could not be loaded.'));
      },
    });
  }

  /** The list may carry runs without their issues: a run is read in full when chosen. */
  select(id: string): void {
    this.api.reconciliationRun(id).subscribe({
      next: run => this.selected.set(run),
      error: err => this.error.set(messageOf(err, 'The run could not be loaded.')),
    });
  }

  runNow(): void {
    this.running.set(true);
    this.error.set(null);
    this.api.runReconciliation().subscribe({
      next: run => {
        this.running.set(false);
        this.selected.set(run);
        this.load();
      },
      error: err => {
        this.running.set(false);
        this.error.set(messageOf(err, 'The check could not be run.'));
      },
    });
  }

  checkName(check: string): string {
    return CHECKS[check]?.name ?? check;
  }

  /** A figure in its check's own unit: money as birr, chips as chips, legs as a count. */
  amount(check: string, value: number | null): string {
    if (value === null || value === undefined) return '—';
    switch (CHECKS[check]?.unit) {
      case 'chips': return `${chips(value)} chips`;
      case 'legs': return `${value} legs`;
      case 'none': return '—';
      default: return `${birr(value)} birr`;
    }
  }
}
