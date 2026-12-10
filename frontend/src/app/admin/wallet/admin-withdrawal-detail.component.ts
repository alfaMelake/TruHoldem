import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Observable } from 'rxjs';

import { AdminWithdrawalDetail } from '../../model/admin-wallet';
import { AdminWalletService } from '../../services/admin-wallet.service';
import { AdminDecisionDialogComponent, DecisionAnswer } from '../admin-decision-dialog.component';
import { birr, messageOf } from '../admin-format';
import { ADMIN_PAGE_STYLES } from '../admin-page.styles';

type Step = 'approve' | 'processing' | 'complete' | 'reject' | 'fail';

/**
 * One withdrawal request and its steps: approve, mark as being paid, then record it paid with
 * the payment's own reference -- or reject it, or record that paying it failed, which gives the
 * held amount back. Each step is confirmed, and refused if the request changed meanwhile.
 */
@Component({
  selector: 'app-admin-withdrawal-detail',
  standalone: true,
  imports: [DatePipe, FormsModule, RouterLink, AdminDecisionDialogComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-withdrawal-detail">
      <a routerLink="/admin/wallet/withdrawals" class="small">← Withdrawals</a>
      @if (error()) { <div class="banner danger section-gap" role="alert">{{ error() }}</div> }

      @if (detail(); as d) {
        <header class="page-head section-gap">
          <div>
            <h1>{{ birr(d.withdrawal.amount) }} birr <span class="muted small mono">{{ d.withdrawal.reference }}</span></h1>
            <p class="muted small">Asked {{ d.withdrawal.createdAt | date: 'd MMM y, HH:mm' }} by
              <a [routerLink]="['/admin/wallet/players', d.withdrawal.userId]">{{ d.withdrawal.username }}</a></p>
          </div>
          <span class="status" [attr.data-status]="d.withdrawal.status" data-cy="admin-withdrawal-status">{{ d.withdrawal.status }}</span>
        </header>

        <div class="charts">
          <section class="panel">
            <h2>Pay to</h2>
            <dl class="kv">
              <div><dt>Method</dt><dd>{{ d.withdrawal.method === 'TELEBIRR' ? 'Telebirr' : 'CBE' }}</dd></div>
              <div><dt>Account</dt><dd class="mono">{{ d.withdrawal.payeeAccount }}</dd></div>
              <div><dt>Name</dt><dd>{{ d.withdrawal.payeeName }}</dd></div>
              <div><dt>Amount</dt><dd class="numeric">{{ birr(d.withdrawal.amount) }}</dd></div>
              <div><dt>Player's note</dt><dd>{{ d.playerNote ?? '—' }}</dd></div>
              <div><dt>Payment reference</dt><dd class="mono">{{ d.withdrawal.paymentReference ?? '—' }}</dd></div>
            </dl>
            <h2 class="section-gap">Steps</h2>
            <dl class="kv">
              <div><dt>Approved</dt><dd>{{ d.approvedBy ? d.approvedBy + ', ' + (d.approvedAt | date: 'd MMM, HH:mm') : '—' }}</dd></div>
              <div><dt>Being paid</dt><dd>{{ d.processingBy ? d.processingBy + ', ' + (d.processingAt | date: 'd MMM, HH:mm') : '—' }}</dd></div>
              <div><dt>Paid</dt><dd>{{ d.completedBy ? d.completedBy + ', ' + (d.completedAt | date: 'd MMM, HH:mm') : '—' }}</dd></div>
              <div><dt>Closed</dt><dd>{{ d.closedBy ? d.closedBy + ', ' + (d.closedAt | date: 'd MMM, HH:mm') : '—' }}</dd></div>
              <div><dt>Told the player</dt><dd>{{ d.decisionNote ?? '—' }}</dd></div>
            </dl>
          </section>
          <section class="panel">
            <h2>The player's wallet <span class="muted small">birr</span></h2>
            @if (d.wallet; as w) {
              <dl class="kv">
                <div><dt>Available</dt><dd class="numeric">{{ birr(w.available) }}</dd></div>
                <div><dt>Held</dt><dd class="numeric">{{ birr(w.held) }}</dd></div>
                <div><dt>At tables</dt><dd class="numeric">{{ birr(w.atTables) }}</dd></div>
                <div><dt>Approved deposits, ever</dt><dd class="numeric">{{ birr(w.approvedDeposits) }}</dd></div>
                <div><dt>Withdrawals paid, ever</dt><dd class="numeric">{{ birr(w.paidWithdrawals) }}</dd></div>
              </dl>
            }
            <div class="actions section-gap">
              @switch (d.withdrawal.status) {
                @case ('PENDING') {
                  <button type="button" class="btn btn-primary" (click)="ask('approve')" data-cy="admin-withdrawal-approve">Approve…</button>
                  <button type="button" class="btn btn-secondary" (click)="ask('reject')" data-cy="admin-withdrawal-reject">Reject…</button>
                }
                @case ('APPROVED') {
                  <button type="button" class="btn btn-primary" (click)="ask('processing')" data-cy="admin-withdrawal-processing">Paying it now…</button>
                  <button type="button" class="btn btn-secondary" (click)="ask('reject')">Reject…</button>
                  <button type="button" class="btn btn-secondary" (click)="ask('fail')">Payment failed…</button>
                }
                @case ('PROCESSING') {
                  <button type="button" class="btn btn-primary" (click)="ask('complete')" data-cy="admin-withdrawal-complete">Paid…</button>
                  <button type="button" class="btn btn-secondary" (click)="ask('fail')" data-cy="admin-withdrawal-fail">Payment failed…</button>
                }
              }
            </div>
          </section>
        </div>

        <section class="panel">
          <h2>Internal notes</h2>
          <pre class="notes">{{ d.internalNote ?? 'None yet.' }}</pre>
          <form class="actions" (ngSubmit)="addNote(d.withdrawal.id)">
            <input class="form-control note-input" name="note" maxlength="1000" placeholder="Add a note for administrators"
              [ngModel]="note()" (ngModelChange)="note.set($event)" />
            <button type="submit" class="btn btn-secondary btn-sm" [disabled]="!note().trim() || busy()">Add</button>
          </form>
        </section>

        <section class="panel">
          <h2>History</h2>
          @for (e of d.events; track $index) {
            <div class="row event"><span class="small">{{ e.at | date: 'd MMM y, HH:mm:ss' }}</span>
              <span>{{ e.from ? e.from + ' → ' : '' }}{{ e.to }}</span>
              <span class="small muted">{{ e.actorName ?? e.actorRole }}{{ e.note ? ': ' + e.note : '' }}</span></div>
          }
        </section>

        @switch (pending()) {
          @case ('approve') {
            <app-admin-decision-dialog title="Approve this withdrawal?" confirmLabel="Approve"
              message="Nothing is paid yet: the amount stays held until you record it paid."
              [internal]="{ label: 'What you checked', required: true, hint: 'For example: account name matches the player; play history reviewed. Recorded in the audit log.' }"
              [player]="{ label: 'Note to the player', required: false }"
              [busy]="busy()" [error]="dialogError()" (confirmed)="take('approve', $event)" (cancelled)="pending.set(null)" />
          }
          @case ('processing') {
            <app-admin-decision-dialog title="Mark as being paid?" confirmLabel="Mark as being paid"
              [message]="'Pay ' + birr(d.withdrawal.amount) + ' birr to ' + d.withdrawal.payeeAccount + ' (' + d.withdrawal.payeeName + '), then record it paid with the payment’s reference.'"
              [internal]="{ label: 'Internal note', required: false }"
              [busy]="busy()" [error]="dialogError()" (confirmed)="take('processing', $event)" (cancelled)="pending.set(null)" />
          }
          @case ('complete') {
            <app-admin-decision-dialog title="Record this withdrawal as paid?" confirmLabel="Record as paid"
              message="The held amount leaves the player's wallet for good."
              [reference]="{ label: 'Payment reference', required: true, hint: 'The provider’s own reference for the transfer you made.' }"
              [internal]="{ label: 'Internal note', required: false }" [player]="{ label: 'Note to the player', required: false }"
              [busy]="busy()" [error]="dialogError()" (confirmed)="take('complete', $event)" (cancelled)="pending.set(null)" />
          }
          @case ('reject') {
            <app-admin-decision-dialog title="Reject this withdrawal?" confirmLabel="Reject" [danger]="true"
              message="The held amount goes back to the player's available balance."
              [player]="{ label: 'Why, for the player', required: true }" [internal]="{ label: 'Internal note', required: false }"
              [busy]="busy()" [error]="dialogError()" (confirmed)="take('reject', $event)" (cancelled)="pending.set(null)" />
          }
          @case ('fail') {
            <app-admin-decision-dialog title="Record that paying it failed?" confirmLabel="Record failure" [danger]="true"
              message="The held amount goes back to the player's available balance."
              [player]="{ label: 'What happened, for the player', required: true }" [internal]="{ label: 'Internal note', required: false }"
              [busy]="busy()" [error]="dialogError()" (confirmed)="take('fail', $event)" (cancelled)="pending.set(null)" />
          }
        }
      } @else if (loading()) {
        <div class="state"><span class="muted">Loading…</span></div>
      }
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .row.event { grid-template-columns: 10rem minmax(0, 0.8fr) minmax(0, 1.6fr); margin-bottom: 2px; }
    .notes { white-space: pre-wrap; margin: 0 0 var(--space-3); font: inherit; font-size: var(--text-sm); color: var(--text-secondary); }
    .note-input { flex: 1; min-width: 12rem; }
  `],
})
export class AdminWithdrawalDetailComponent implements OnInit {
  private readonly api = inject(AdminWalletService);
  private readonly route = inject(ActivatedRoute);

  readonly detail = signal<AdminWithdrawalDetail | null>(null);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly busy = signal(false);
  readonly dialogError = signal<string | null>(null);
  readonly pending = signal<Step | null>(null);
  readonly note = signal('');
  readonly birr = birr;

  private id = '';

  ngOnInit(): void {
    this.id = this.route.snapshot.paramMap.get('id') ?? '';
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.api.withdrawal(this.id).subscribe({
      next: detail => {
        this.detail.set(detail);
        this.loading.set(false);
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The withdrawal could not be loaded.'));
      },
    });
  }

  ask(step: Step): void {
    this.dialogError.set(null);
    this.pending.set(step);
  }

  take(step: Step, answer: DecisionAnswer): void {
    const d = this.detail();
    if (!d) return;
    const call: Observable<AdminWithdrawalDetail> = step === 'complete'
      ? this.api.completeWithdrawal(d.withdrawal.id, {
          paymentReference: answer.reference ?? '', note: answer.note, internalNote: answer.internalNote, expectedVersion: d.version,
        })
      : this.api.decideWithdrawal(d.withdrawal.id, step,
          { note: answer.note, internalNote: answer.internalNote, expectedVersion: d.version });
    this.busy.set(true);
    call.subscribe({
      next: detail => {
        this.busy.set(false);
        this.pending.set(null);
        this.detail.set(detail);
      },
      error: err => {
        this.busy.set(false);
        this.dialogError.set(messageOf(err, 'That step could not be taken.'));
      },
    });
  }

  addNote(id: string): void {
    const text = this.note().trim();
    if (!text) return;
    this.busy.set(true);
    this.api.noteWithdrawal(id, text).subscribe({
      next: detail => {
        this.busy.set(false);
        this.note.set('');
        this.detail.set(detail);
      },
      error: err => {
        this.busy.set(false);
        this.error.set(messageOf(err, 'The note could not be added.'));
      },
    });
  }
}
