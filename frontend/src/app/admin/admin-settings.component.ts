import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';

import { PlatformSetting } from '../model/admin-wallet';
import { AdminWalletService } from '../services/admin-wallet.service';
import { AdminConfirmDialogComponent, AdminConfirmation } from './admin-confirm-dialog.component';
import { birr, messageOf } from './admin-format';
import { ADMIN_PAGE_STYLES } from './admin-page.styles';

/** What administrators call each setting. */
export const SETTING_LABELS: Record<string, string> = {
  'cash.real-money.enabled': 'Real money at cash tables',
  'cash.new-table.min-buy-in-bb': 'New tables: smallest buy-in (big blinds)',
  'cash.new-table.max-buy-in-bb': 'New tables: largest buy-in (big blinds)',
  'cash.new-table.turn-seconds': 'New tables: time to act (seconds)',
  'cash.absent-seconds': 'A disconnected seat is held for (seconds)',
  'cash.away-seconds': 'A seat sitting out or busted is held for (seconds)',
  'cash.straddles': 'Straddles',
  'cash.run-it-twice': 'Run it twice',
  'wallet.deposit.telebirr.account': 'Telebirr number players pay',
  'wallet.deposit.telebirr.name': 'Name on that Telebirr account',
  'wallet.deposit.cbe.account': 'CBE account players pay',
  'wallet.deposit.cbe.name': 'Holder of that CBE account',
  'wallet.deposit.min': 'Smallest deposit (birr)',
  'wallet.deposit.max': 'Largest deposit (birr)',
  'wallet.deposit.pending-limit': 'Deposit requests one player may have waiting',
  'wallet.withdrawal.telebirr.enabled': 'Withdrawals by Telebirr',
  'wallet.withdrawal.cbe.enabled': 'Withdrawals to CBE accounts',
  'wallet.withdrawal.min': 'Smallest withdrawal (birr)',
  'wallet.withdrawal.max': 'Largest withdrawal (birr)',
  'wallet.withdrawal.pending-limit': 'Withdrawal requests one player may have open',
};

const GROUPS = [
  { title: 'Cash games', prefix: 'cash.' },
  { title: 'Deposits', prefix: 'wallet.deposit.' },
  { title: 'Withdrawals', prefix: 'wallet.withdrawal.' },
];

const REAL_MONEY = 'cash.real-money.enabled';

/**
 * The platform's settings, each with its default and who changed it last. A change is checked by
 * the server, needs a reason and a confirmation, and is written to the audit log. Money is
 * written in birr; a money limit of 0 is no limit. A setting left empty uses the server's own
 * configured value, shown beside it.
 */
@Component({
  selector: 'app-admin-settings',
  standalone: true,
  imports: [DatePipe, FormsModule, AdminConfirmDialogComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-settings">
      <header class="page-head">
        <div>
          <h1>Settings</h1>
          <p class="muted small">Every change needs a reason and is recorded in the audit log. Rake rules are under Revenue and rake.</p>
        </div>
      </header>
      @if (error()) {
        <div class="banner danger" role="alert">{{ error() }}</div>
      }
      @if (notice()) {
        <div class="banner ok" role="status">{{ notice() }}</div>
      }

      @for (g of grouped(); track g.title) {
        <section class="panel">
          <h2>{{ g.title }}</h2>
          <div class="rows">
            @for (s of g.settings; track s.key) {
              <div class="row setting" [attr.data-cy]="'admin-setting-' + s.key">
                <span class="name">{{ label(s) }}<span class="muted small">{{ s.description }}</span></span>
                <span class="value">
                  @if (editing() === s.key) {
                    @switch (s.kind) {
                      @case ('BOOLEAN') {
                        <select class="form-control" [ngModel]="draft()" (ngModelChange)="draft.set($event)" data-cy="admin-setting-input">
                          <option value="true">On</option><option value="false">Off</option></select>
                      }
                      @case ('OPTIONAL_BOOLEAN') {
                        <select class="form-control" [ngModel]="draft()" (ngModelChange)="draft.set($event)" data-cy="admin-setting-input">
                          <option value="">Server's value ({{ s.serverValue === 'true' ? 'on' : 'off' }})</option>
                          <option value="true">On</option><option value="false">Off</option></select>
                      }
                      @default {
                        <input class="form-control" [attr.inputmode]="numeric(s) ? 'decimal' : null" [ngModel]="draft()"
                          (ngModelChange)="draft.set($event)" [placeholder]="s.serverValue !== null ? 'Empty: server’s ' + s.serverValue : ''"
                          data-cy="admin-setting-input" />
                      }
                    }
                    <span class="actions">
                      <button type="button" class="btn btn-primary btn-sm" (click)="ask(s)" data-cy="admin-setting-save">Save…</button>
                      <button type="button" class="btn btn-ghost btn-sm" (click)="editing.set(null)">Cancel</button>
                    </span>
                  } @else {
                    <strong class="numeric">{{ shown(s) }}</strong>
                    @if (s.value !== s.defaultValue) { <span class="muted small">default {{ shown(s, s.defaultValue) }}</span> }
                    @if (s.updatedBy) { <span class="muted small">by {{ s.updatedBy }}, {{ s.updatedAt | date: 'd MMM y' }}</span> }
                    <button type="button" class="btn btn-ghost btn-sm" (click)="edit(s)" data-cy="admin-setting-edit">Change</button>
                  }
                </span>
              </div>
            }
          </div>
        </section>
      } @empty {
        <p class="muted">{{ loading() ? 'Loading…' : '' }}</p>
      }

      @if (pending(); as p) {
        <app-admin-confirm-dialog [title]="'Change ' + label(p.setting) + '?'" confirmLabel="Change it"
          [danger]="p.setting.key === realMoney" [message]="confirmMessage(p.setting, p.value)"
          [busy]="busy()" [error]="dialogError()" (confirmed)="save(p.setting, p.value, $event)" (cancelled)="pending.set(null)" />
      }
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .row.setting { grid-template-columns: minmax(0, 1.5fr) minmax(0, 1fr); align-items: center; }
    .value { display: flex; align-items: center; justify-content: flex-end; gap: var(--space-2); flex-wrap: wrap; }
    .value .form-control { width: 14rem; }
    select.form-control { padding-block: 6px; }
    @media (width <= 800px) { .row.setting { grid-template-columns: minmax(0, 1fr); } .value { justify-content: flex-start; } }
  `],
})
export class AdminSettingsComponent implements OnInit {
  private readonly api = inject(AdminWalletService);

  readonly settings = signal<PlatformSetting[]>([]);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly editing = signal<string | null>(null);
  readonly draft = signal('');
  readonly pending = signal<{ setting: PlatformSetting; value: string } | null>(null);
  readonly busy = signal(false);
  readonly dialogError = signal<string | null>(null);
  readonly realMoney = REAL_MONEY;

  readonly grouped = computed(() => GROUPS
    .map(g => ({ title: g.title, settings: this.settings().filter(s => s.key.startsWith(g.prefix)) }))
    .filter(g => g.settings.length > 0));

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.api.settings().subscribe({
      next: settings => {
        this.settings.set(settings);
        this.loading.set(false);
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The settings could not be loaded.'));
      },
    });
  }

  label(s: PlatformSetting): string {
    return SETTING_LABELS[s.key] ?? s.key;
  }

  numeric(s: PlatformSetting): boolean {
    return ['COUNT', 'MONEY', 'BIG_BLINDS', 'TURN_SECONDS', 'SECONDS'].includes(s.kind);
  }

  /** A value as administrators read it: money in birr, switches as on or off, empty as the server's. */
  shown(s: PlatformSetting, value: string = s.value): string {
    if (value === '' || value === null) {
      if (s.serverValue === null) return 'not set';
      const server = s.kind === 'OPTIONAL_BOOLEAN' ? (s.serverValue === 'true' ? 'on' : 'off') : s.serverValue;
      return `server's value: ${server}`;
    }
    switch (s.kind) {
      case 'BOOLEAN':
      case 'OPTIONAL_BOOLEAN':
        return value === 'true' ? 'On' : 'Off';
      case 'MONEY':
        return value === '0' ? 'no limit' : `${birr(Number(value))} birr`;
      default:
        return value;
    }
  }

  edit(s: PlatformSetting): void {
    this.notice.set(null);
    this.editing.set(s.key);
    // Money is stored in santim and written in birr.
    this.draft.set(s.kind === 'MONEY' && s.value !== '' ? (Number(s.value) / 100).toFixed(2).replace(/\.00$/, '') : s.value);
  }

  ask(s: PlatformSetting): void {
    this.dialogError.set(null);
    this.pending.set({ setting: s, value: (this.draft() ?? '').toString().trim() });
  }

  confirmMessage(s: PlatformSetting, value: string): string {
    if (s.key === REAL_MONEY) {
      return value === 'true'
        ? 'Cash tables will play for money from players’ wallets. Empty tables change at once; a table with players stops taking new ones and changes when its last player leaves. Every buy-in will then need money in a wallet.'
        : 'Cash tables will play for free chips. Empty tables change at once; a table with players stops taking new ones and changes when its last player leaves, each stack going back to its wallet.';
    }
    const shownValue = s.kind === 'MONEY' && value !== '' ? (value === '0' ? 'no limit' : `${value} birr`) : this.shown(s, value);
    return `From ${this.shown(s)} to ${shownValue}.`;
  }

  save(s: PlatformSetting, value: string, confirmation: AdminConfirmation): void {
    this.busy.set(true);
    this.api.changeSetting(s.key, value, confirmation.reason).subscribe({
      next: () => {
        this.busy.set(false);
        this.pending.set(null);
        this.editing.set(null);
        this.notice.set(`${this.label(s)} is changed.`);
        this.load();
      },
      error: err => {
        this.busy.set(false);
        this.dialogError.set(messageOf(err, 'The setting could not be changed.'));
      },
    });
  }
}
