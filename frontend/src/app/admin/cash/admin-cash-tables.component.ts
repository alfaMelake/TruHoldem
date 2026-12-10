import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { CashTableRow, CashTableSettings } from '../../model/admin-cash';
import { AdminCashService } from '../../services/admin-cash.service';
import { AdminConfirmDialogComponent, AdminConfirmation } from '../admin-confirm-dialog.component';
import { birr, bpPercent, chips, messageOf } from '../admin-format';
import { ADMIN_PAGE_STYLES } from '../admin-page.styles';

interface TableForm {
  name: string;
  smallBlind: number | null;
  bigBlind: number | null;
  maxSeats: number;
  minBuyInBb: number | null;
  maxBuyInBb: number | null;
  turnSeconds: number | null;
  reason: string;
}

interface PendingSwitch {
  table: CashTableRow;
  change: { active?: boolean; acceptingPlayers?: boolean };
  title: string;
  message: string;
  label: string;
  danger: boolean;
}

const EMPTY_FORM: TableForm = {
  name: '', smallBlind: null, bigBlind: null, maxSeats: 6, minBuyInBb: null, maxBuyInBb: null, turnSeconds: null, reason: '',
};

/**
 * The cash tables: open new ones, change their settings, take them out of service or close them
 * to new players. Stakes, seats and the buy-in range change only while nobody is seated (the
 * server refuses otherwise); players already seated are never moved or cut short.
 */
@Component({
  selector: 'app-admin-cash-tables',
  standalone: true,
  imports: [DatePipe, FormsModule, RouterLink, AdminConfirmDialogComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-cash-tables">
      <header class="page-head">
        <div>
          <h1>Tables</h1>
          <p class="muted small">Every cash table, in service or not. Rake is in birr; stakes and stacks in chips.</p>
        </div>
        <button type="button" class="btn btn-primary" (click)="startNew()" data-cy="admin-table-new">New table</button>
      </header>

      @if (error()) {
        <div class="banner danger" role="alert">{{ error() }}</div>
      }
      @if (notice()) {
        <div class="banner ok" role="status">{{ notice() }}</div>
      }

      @if (editing() !== null) {
        <form class="panel" (ngSubmit)="save()" data-cy="admin-table-form">
          <h2>{{ editing() === 'new' ? 'New table' : 'Change ' + form().name }}</h2>
          @if (locked()) {
            <p class="banner warning">Players are seated: stakes, seats and the buy-in range stay as they are until the table is empty.</p>
          }
          <div class="kv">
            <label class="field"><span class="field-label">Name</span>
              <input class="form-control" name="name" maxlength="100" required [ngModel]="form().name"
                (ngModelChange)="patch({ name: $event })" data-cy="admin-table-name" /></label>
            <label class="field"><span class="field-label">Small blind (chips)</span>
              <input class="form-control" type="number" name="sb" min="1" required [disabled]="locked()"
                [ngModel]="form().smallBlind" (ngModelChange)="patch({ smallBlind: num($event) })" data-cy="admin-table-sb" /></label>
            <label class="field"><span class="field-label">Big blind (chips)</span>
              <input class="form-control" type="number" name="bb" min="2" required [disabled]="locked()"
                [ngModel]="form().bigBlind" (ngModelChange)="patch({ bigBlind: num($event) })" data-cy="admin-table-bb" /></label>
            <label class="field"><span class="field-label">Seats</span>
              <select class="form-control" name="seats" [disabled]="locked()" [ngModel]="form().maxSeats"
                (ngModelChange)="patch({ maxSeats: +$event })" data-cy="admin-table-seats">
                @for (n of seatChoices; track n) { <option [ngValue]="n">{{ n }}</option> }
              </select></label>
            <label class="field"><span class="field-label">Smallest buy-in (big blinds)</span>
              <input class="form-control" type="number" name="minbb" min="1" max="1000" [disabled]="locked()"
                [placeholder]="editing() === 'new' ? 'Platform default' : ''"
                [ngModel]="form().minBuyInBb" (ngModelChange)="patch({ minBuyInBb: num($event) })" /></label>
            <label class="field"><span class="field-label">Largest buy-in (big blinds)</span>
              <input class="form-control" type="number" name="maxbb" min="1" max="1000" [disabled]="locked()"
                [placeholder]="editing() === 'new' ? 'Platform default' : ''"
                [ngModel]="form().maxBuyInBb" (ngModelChange)="patch({ maxBuyInBb: num($event) })" /></label>
            <label class="field"><span class="field-label">Time to act (seconds)</span>
              <input class="form-control" type="number" name="turn" min="10" max="120"
                [placeholder]="editing() === 'new' ? 'Platform default' : ''"
                [ngModel]="form().turnSeconds" (ngModelChange)="patch({ turnSeconds: num($event) })" /></label>
          </div>
          <label class="field section-gap"><span class="field-label">Reason (optional, recorded in the audit log)</span>
            <input class="form-control" name="reason" maxlength="500" [ngModel]="form().reason"
              (ngModelChange)="patch({ reason: $event })" /></label>
          @if (formProblem()) { <p class="field-hint" role="alert">{{ formProblem() }}</p> }
          <div class="actions section-gap">
            <button type="submit" class="btn btn-primary" [disabled]="busy() || !!formProblem()" data-cy="admin-table-save">
              {{ busy() ? 'Saving…' : editing() === 'new' ? 'Open the table' : 'Save' }}</button>
            <button type="button" class="btn btn-secondary" (click)="editing.set(null)" [disabled]="busy()">Cancel</button>
          </div>
        </form>
      }

      <section class="panel">
        <div class="rows" role="table" aria-label="Cash tables">
          <div class="row head" role="row">
            <span>Table</span><span>Stakes</span><span>Buy-in</span><span class="num">Seated</span>
            <span class="num">Hands</span><span class="num">Rake</span><span>State</span><span></span>
          </div>
          @for (t of tables(); track t.id) {
            <div class="row" role="row" data-cy="admin-table-row" [class.retired]="!t.active">
              <span class="name">{{ t.name }}
                <span class="muted small"><span class="mode" [attr.data-mode]="t.moneyMode">{{ t.moneyMode === 'REAL' ? 'Real money' : 'Free chips' }}</span>
                  @if (t.pendingMoneyMode) { → {{ t.pendingMoneyMode === 'REAL' ? 'real money' : 'free chips' }} when empty }
                  @if (t.ownRakeRule) { · own rake {{ bpPercent(t.ownRakeRule.percentBp) }} }</span></span>
              <span class="numeric">{{ chips(t.smallBlind) }}/{{ chips(t.bigBlind) }}</span>
              <span class="numeric small">{{ chips(t.minBuyIn) }}–{{ chips(t.maxBuyIn) }}</span>
              <span class="num numeric">{{ t.seated }}/{{ t.maxSeats }}</span>
              <span class="num numeric">{{ chips(t.handsPlayed) }}</span>
              <span class="num numeric">{{ birr(t.rakeCollected) }}</span>
              <span class="small">
                @if (!t.active) { <span class="status">Out of service</span> }
                @else if (!t.acceptingPlayers) { <span class="status" data-status="PENDING">Closed to new players</span> }
                @else { <span class="status" [attr.data-status]="t.status">{{ t.status === 'RUNNING' ? 'Dealing' : 'Open' }}</span> }
                @if (t.lastHandAt) { <span class="muted"> · last hand {{ t.lastHandAt | date: 'd MMM, HH:mm' }}</span> }
              </span>
              <span class="actions">
                <button type="button" class="btn btn-ghost btn-sm" (click)="startEdit(t)" data-cy="admin-table-edit">Edit</button>
                @if (t.active) {
                  @if (t.acceptingPlayers) {
                    <button type="button" class="btn btn-ghost btn-sm" (click)="ask(t, { acceptingPlayers: false })"
                      data-cy="admin-table-close">Close</button>
                  } @else {
                    <button type="button" class="btn btn-ghost btn-sm" (click)="ask(t, { acceptingPlayers: true })"
                      data-cy="admin-table-open">Open</button>
                  }
                  <button type="button" class="btn btn-ghost btn-sm" (click)="ask(t, { active: false })"
                    data-cy="admin-table-deactivate">Out of service</button>
                } @else {
                  <button type="button" class="btn btn-ghost btn-sm" (click)="ask(t, { active: true })"
                    data-cy="admin-table-activate">Back in service</button>
                }
                <a class="btn btn-ghost btn-sm" routerLink="/admin/hands" [queryParams]="{ gameId: t.id }">Hands</a>
              </span>
            </div>
          } @empty {
            <p class="muted small">{{ loading() ? 'Loading…' : 'No cash tables yet.' }}</p>
          }
        </div>
      </section>

      @if (pending(); as p) {
        <app-admin-confirm-dialog [title]="p.title" [message]="p.message" [confirmLabel]="p.label" [danger]="p.danger"
          [busy]="busy()" [error]="dialogError()" (confirmed)="applySwitch(p, $event)" (cancelled)="pending.set(null)" />
      }
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    /* Every row is its own grid: fixed tracks keep the headings over their columns. */
    .row { grid-template-columns: minmax(0, 1.6fr) 6rem 7rem 4rem 4.5rem 6.5rem minmax(0, 1.2fr) 19rem; }
    .row .actions { justify-content: flex-end; flex-wrap: nowrap; }
    .row.retired { opacity: 0.6; }
    select.form-control { padding-block: 6px; }
    @media (width <= 1100px) { .row { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } .row.head { display: none; } }
  `],
})
export class AdminCashTablesComponent implements OnInit {
  private readonly api = inject(AdminCashService);

  readonly tables = signal<CashTableRow[]>([]);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly busy = signal(false);
  readonly dialogError = signal<string | null>(null);
  /** 'new', a table's id, or null when no form is open. */
  readonly editing = signal<string | null>(null);
  readonly form = signal<TableForm>({ ...EMPTY_FORM });
  readonly pending = signal<PendingSwitch | null>(null);

  readonly seatChoices = [2, 3, 4, 5, 6];
  readonly birr = birr;
  readonly chips = chips;
  readonly bpPercent = bpPercent;

  /** Players seated at the table being changed: its stakes stay as they are. */
  readonly locked = computed(() => {
    const id = this.editing();
    return id !== null && id !== 'new' && (this.tables().find(t => t.id === id)?.seated ?? 0) > 0;
  });

  readonly formProblem = computed(() => {
    const f = this.form();
    if (!f.name.trim()) return 'Give the table a name.';
    if (!f.smallBlind || !f.bigBlind || f.smallBlind < 1) return 'Enter both blinds.';
    if (f.bigBlind <= f.smallBlind) return 'The big blind is larger than the small blind.';
    if (f.minBuyInBb && f.maxBuyInBb && f.maxBuyInBb < f.minBuyInBb) return 'The largest buy-in is no smaller than the smallest.';
    if (f.turnSeconds !== null && (f.turnSeconds < 10 || f.turnSeconds > 120)) return 'The time to act is 10 to 120 seconds.';
    return null;
  });

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.api.tables().subscribe({
      next: tables => {
        this.tables.set(tables);
        this.loading.set(false);
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The tables could not be loaded.'));
      },
    });
  }

  num(value: unknown): number | null {
    return value === '' || value === null || value === undefined || Number.isNaN(+value) ? null : +value;
  }

  patch(change: Partial<TableForm>): void {
    this.form.update(f => ({ ...f, ...change }));
  }

  startNew(): void {
    this.notice.set(null);
    this.form.set({ ...EMPTY_FORM });
    this.editing.set('new');
  }

  startEdit(t: CashTableRow): void {
    this.notice.set(null);
    this.form.set({
      name: t.name, smallBlind: t.smallBlind, bigBlind: t.bigBlind, maxSeats: t.maxSeats,
      minBuyInBb: Math.round(t.minBuyIn / t.bigBlind), maxBuyInBb: Math.round(t.maxBuyIn / t.bigBlind),
      turnSeconds: t.turnSeconds, reason: '',
    });
    this.editing.set(t.id);
  }

  save(): void {
    const id = this.editing();
    if (id === null || this.formProblem() || this.busy()) return;
    const f = this.form();
    const settings: CashTableSettings = {
      name: f.name.trim(), smallBlind: f.smallBlind!, bigBlind: f.bigBlind!, maxSeats: f.maxSeats,
      minBuyInBb: f.minBuyInBb, maxBuyInBb: f.maxBuyInBb, turnSeconds: f.turnSeconds, reason: f.reason.trim() || null,
    };
    this.busy.set(true);
    this.error.set(null);
    const call = id === 'new' ? this.api.createTable(settings) : this.api.updateTable(id, settings);
    call.subscribe({
      next: row => {
        this.busy.set(false);
        this.editing.set(null);
        this.notice.set(id === 'new' ? `${row.name} is open in the lobby.` : `${row.name} is saved.`);
        this.load();
      },
      error: err => {
        this.busy.set(false);
        this.error.set(messageOf(err, 'The table could not be saved.'));
      },
    });
  }

  ask(table: CashTableRow, change: { active?: boolean; acceptingPlayers?: boolean }): void {
    this.dialogError.set(null);
    const seated = table.seated > 0 ? ` The ${table.seated} seated play on and leave with their stacks.` : '';
    if (change.active === false) {
      this.pending.set({ table, change, title: `Take ${table.name} out of service?`, label: 'Take out of service', danger: true,
        message: `It leaves the lobby and takes no new players.${seated}` });
    } else if (change.active === true) {
      this.pending.set({ table, change, title: `Put ${table.name} back in service?`, label: 'Put back', danger: false,
        message: 'It returns to the lobby and takes players again.' });
    } else if (change.acceptingPlayers === false) {
      this.pending.set({ table, change, title: `Close ${table.name} to new players?`, label: 'Close', danger: true,
        message: `It stays in the lobby, but nobody new sits down.${seated}` });
    } else {
      this.pending.set({ table, change, title: `Open ${table.name} to new players?`, label: 'Open', danger: false,
        message: 'Players may sit down again.' });
    }
  }

  applySwitch(p: PendingSwitch, confirmation: AdminConfirmation): void {
    this.busy.set(true);
    this.api.setAvailability(p.table.id, p.change, confirmation.reason).subscribe({
      next: row => {
        this.busy.set(false);
        this.pending.set(null);
        this.tables.update(list => list.map(t => (t.id === row.id ? row : t)));
      },
      error: err => {
        this.busy.set(false);
        this.dialogError.set(messageOf(err, 'The table could not be changed.'));
      },
    });
  }
}
