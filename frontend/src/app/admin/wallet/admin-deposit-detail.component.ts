import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';

import { AdminDepositDetail, AdminEvidence } from '../../model/admin-wallet';
import { AdminWalletService } from '../../services/admin-wallet.service';
import { AdminConfirmDialogComponent, AdminConfirmation } from '../admin-confirm-dialog.component';
import { AdminDecisionDialogComponent, DecisionAnswer } from '../admin-decision-dialog.component';
import { birr, messageOf } from '../admin-format';
import { ADMIN_PAGE_STYLES } from '../admin-page.styles';

type Pending = 'approve' | 'reject' | 'reverse' | null;

/**
 * One deposit request, and the decision on it. What the player sent -- a payment reference, a
 * screenshot -- is a claim, not proof: the money is credited only when an administrator has
 * found the payment on the provider's own statement, and says what they checked.
 */
@Component({
  selector: 'app-admin-deposit-detail',
  standalone: true,
  imports: [DatePipe, FormsModule, RouterLink, AdminConfirmDialogComponent, AdminDecisionDialogComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-deposit-detail">
      <a routerLink="/admin/wallet/deposits" class="small">← Deposits</a>
      @if (error()) { <div class="banner danger section-gap" role="alert">{{ error() }}</div> }

      @if (detail(); as d) {
        <header class="page-head section-gap">
          <div>
            <h1>{{ birr(d.deposit.amount) }} birr <span class="muted small mono">{{ d.deposit.reference }}</span></h1>
            <p class="muted small">{{ d.deposit.method === 'TELEBIRR' ? 'Telebirr' : 'CBE' }} · asked
              {{ d.deposit.createdAt | date: 'd MMM y, HH:mm' }} by
              <a [routerLink]="['/admin/wallet/players', d.deposit.userId]">{{ d.deposit.username }}</a></p>
          </div>
          <span class="status" [attr.data-status]="d.deposit.status" data-cy="admin-deposit-status">{{ d.deposit.status }}</span>
        </header>

        @if (d.deposit.status === 'PENDING') {
          <div class="banner warning" role="note">Check the {{ d.deposit.method === 'TELEBIRR' ? 'Telebirr' : 'CBE' }} statement
            for a payment of exactly {{ birr(d.deposit.amount) }} birr with reference {{ d.deposit.providerReference }} before
            approving. The reference and any screenshot come from the player and prove nothing on their own.</div>
        }
        @if (d.sameReference.length) {
          <div class="banner danger" role="alert" data-cy="admin-deposit-same-reference">Other requests name the same payment:
            @for (o of d.sameReference; track o.id) {
              <a [routerLink]="['/admin/wallet/deposits', o.id]">{{ o.reference }} ({{ o.username }}, {{ o.status }})</a>
            }. A payment is credited once.</div>
        }

        <div class="charts">
          <section class="panel">
            <h2>Payment the player reports</h2>
            <dl class="kv">
              <div><dt>Payment reference</dt><dd class="mono">{{ d.deposit.providerReference }}</dd></div>
              <div><dt>Paid from</dt><dd>{{ d.payerAccount ?? '—' }}</dd></div>
              <div><dt>Payer's name</dt><dd>{{ d.payerName ?? '—' }}</dd></div>
              <div><dt>Player's note</dt><dd>{{ d.playerNote ?? '—' }}</dd></div>
            </dl>
            <h2 class="section-gap">Files attached <span class="muted small">{{ d.evidence.length }}</span></h2>
            @for (e of d.evidence; track e.id) {
              <div class="row file"><span class="name">{{ e.fileName }}<span class="muted small">{{ e.contentType }} ·
                {{ (e.sizeBytes / 1024).toFixed(0) }} KB · {{ e.at | date: 'd MMM, HH:mm' }}</span></span>
                <button type="button" class="btn btn-ghost btn-sm" (click)="view(d.deposit.id, e)" data-cy="admin-evidence-view">View</button></div>
            } @empty { <p class="muted small">None.</p> }
            @if (preview(); as p) {
              <figure class="preview"><img [src]="p.url" [alt]="'File from the player: ' + p.name" />
                <figcaption class="muted small">{{ p.name }}: sent by the player, not proof of payment.</figcaption></figure>
            }
          </section>
          <section class="panel">
            <h2>The player's wallet <span class="muted small">birr</span></h2>
            @if (d.wallet; as w) {
              <dl class="kv">
                <div><dt>Available</dt><dd class="numeric">{{ birr(w.available) }}</dd></div>
                <div><dt>Held</dt><dd class="numeric">{{ birr(w.held) }}</dd></div>
                <div><dt>At tables</dt><dd class="numeric">{{ birr(w.atTables) }}</dd></div>
                <div><dt>Deposits waiting</dt><dd class="numeric">{{ birr(w.pendingDeposits) }}</dd></div>
                <div><dt>Approved deposits, ever</dt><dd class="numeric">{{ birr(w.approvedDeposits) }}</dd></div>
                <div><dt>Withdrawals paid, ever</dt><dd class="numeric">{{ birr(w.paidWithdrawals) }}</dd></div>
              </dl>
            }
            <h2 class="section-gap">Decision</h2>
            <dl class="kv">
              <div><dt>Decided by</dt><dd>{{ d.deposit.decidedBy ?? '—' }}</dd></div>
              <div><dt>When</dt><dd>{{ d.deposit.decidedAt ? (d.deposit.decidedAt | date: 'd MMM y, HH:mm') : '—' }}</dd></div>
              <div><dt>Told the player</dt><dd>{{ d.decisionNote ?? '—' }}</dd></div>
              <div><dt>Ledger</dt><dd class="mono">@if (d.ledgerTransactionId) {
                <a routerLink="/admin/cash/activity" [queryParams]="{ userId: d.deposit.userId }">{{ d.ledgerTransactionId.slice(0, 8) }}</a> } @else { — }</dd></div>
            </dl>
            <div class="actions section-gap">
              @if (d.deposit.status === 'PENDING') {
                <button type="button" class="btn btn-primary" (click)="ask('approve')" data-cy="admin-deposit-approve">Approve…</button>
                <button type="button" class="btn btn-secondary" (click)="ask('reject')" data-cy="admin-deposit-reject">Reject…</button>
              }
              @if (d.deposit.status === 'APPROVED') {
                <button type="button" class="btn btn-danger" (click)="ask('reverse')" data-cy="admin-deposit-reverse">Reverse…</button>
              }
            </div>
          </section>
        </div>

        <section class="panel">
          <h2>Internal notes</h2>
          <pre class="notes">{{ d.internalNote ?? 'None yet.' }}</pre>
          <form class="actions" (ngSubmit)="addNote(d.deposit.id)">
            <input class="form-control note-input" name="note" maxlength="1000" placeholder="Add a note for administrators"
              [ngModel]="note()" (ngModelChange)="note.set($event)" data-cy="admin-deposit-note" />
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
            <app-admin-decision-dialog title="Approve and credit this deposit?" confirmLabel="Approve and credit"
              [message]="birr(d.deposit.amount) + ' birr goes to ' + d.deposit.username + '’s wallet at once.'"
              [internal]="{ label: 'What you checked', required: true, hint: 'For example: found on the statement at 14:05, same amount and reference. Recorded in the audit log.' }"
              [player]="{ label: 'Note to the player', required: false }"
              [busy]="busy()" [error]="dialogError()" (confirmed)="approve($event)" (cancelled)="pending.set(null)" />
          }
          @case ('reject') {
            <app-admin-decision-dialog title="Reject this deposit?" confirmLabel="Reject" [danger]="true"
              message="Nothing is credited."
              [player]="{ label: 'Why, for the player', required: true }"
              [internal]="{ label: 'Internal note', required: false }"
              [busy]="busy()" [error]="dialogError()" (confirmed)="reject($event)" (cancelled)="pending.set(null)" />
          }
          @case ('reverse') {
            <app-admin-confirm-dialog title="Reverse this deposit?" confirmLabel="Reverse" [danger]="true"
              [message]="'Takes ' + birr(d.deposit.amount) + ' birr back from the player’s available balance; refused if they no longer have it. The player is shown your reason.'"
              [busy]="busy()" [error]="dialogError()" (confirmed)="reverse($event)" (cancelled)="pending.set(null)" />
          }
        }
      } @else if (loading()) {
        <div class="state"><span class="muted">Loading…</span></div>
      }
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .row.file { grid-template-columns: minmax(0, 1fr) auto; margin-bottom: 2px; }
    .row.event { grid-template-columns: 10rem minmax(0, 0.8fr) minmax(0, 1.6fr); margin-bottom: 2px; }
    .preview { margin: var(--space-3) 0 0; }
    .preview img { max-width: 100%; max-height: 28rem; border-radius: var(--radius-md); border: 1px solid var(--border-muted); }
    .notes { white-space: pre-wrap; margin: 0 0 var(--space-3); font: inherit; font-size: var(--text-sm); color: var(--text-secondary); }
    .note-input { flex: 1; min-width: 12rem; }
    .banner a { margin-left: var(--space-1); }
  `],
})
export class AdminDepositDetailComponent implements OnInit {
  private readonly api = inject(AdminWalletService);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);

  readonly detail = signal<AdminDepositDetail | null>(null);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly busy = signal(false);
  readonly dialogError = signal<string | null>(null);
  readonly pending = signal<Pending>(null);
  readonly note = signal('');
  readonly preview = signal<{ url: string; name: string } | null>(null);
  readonly birr = birr;

  private id = '';

  ngOnInit(): void {
    this.id = this.route.snapshot.paramMap.get('id') ?? '';
    this.destroyRef.onDestroy(() => this.dropPreview());
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.api.deposit(this.id).subscribe({
      next: detail => {
        this.detail.set(detail);
        this.loading.set(false);
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The deposit could not be loaded.'));
      },
    });
  }

  ask(kind: Pending): void {
    this.dialogError.set(null);
    this.pending.set(kind);
  }

  /** Shows an image here; opens a PDF in a tab of its own. Fetched with the administrator's sign-in. */
  view(depositId: string, evidence: AdminEvidence): void {
    this.api.evidence(depositId, evidence.id).subscribe({
      next: blob => {
        const url = URL.createObjectURL(blob);
        if (evidence.contentType.startsWith('image/')) {
          this.dropPreview();
          this.preview.set({ url, name: evidence.fileName });
        } else {
          window.open(url, '_blank', 'noopener');
          setTimeout(() => URL.revokeObjectURL(url), 60_000);
        }
      },
      error: err => this.error.set(messageOf(err, 'The file could not be opened.')),
    });
  }

  private dropPreview(): void {
    const p = this.preview();
    if (p) URL.revokeObjectURL(p.url);
    this.preview.set(null);
  }

  approve(answer: DecisionAnswer): void {
    const d = this.detail();
    if (!d) return;
    this.decide(this.api.approveDeposit(d.deposit.id,
      { note: answer.note, internalNote: answer.internalNote, expectedVersion: d.version }), 'The deposit could not be approved.');
  }

  reject(answer: DecisionAnswer): void {
    const d = this.detail();
    if (!d) return;
    this.decide(this.api.rejectDeposit(d.deposit.id,
      { note: answer.note, internalNote: answer.internalNote, expectedVersion: d.version }), 'The deposit could not be rejected.');
  }

  reverse(confirmation: AdminConfirmation): void {
    const d = this.detail();
    if (!d) return;
    this.decide(this.api.reverseDeposit(d.deposit.id, confirmation.reason, d.version), 'The deposit could not be reversed.');
  }

  addNote(id: string): void {
    const text = this.note().trim();
    if (!text) return;
    this.busy.set(true);
    this.api.noteDeposit(id, text).subscribe({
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

  private decide(call: ReturnType<AdminWalletService['approveDeposit']>, failed: string): void {
    this.busy.set(true);
    call.subscribe({
      next: detail => {
        this.busy.set(false);
        this.pending.set(null);
        this.detail.set(detail);
      },
      error: err => {
        this.busy.set(false);
        this.dialogError.set(messageOf(err, failed));
      },
    });
  }
}
