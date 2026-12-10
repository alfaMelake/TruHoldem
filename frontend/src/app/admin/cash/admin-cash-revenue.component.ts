import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';

import { CashRevenue, CashTableRow, RakeRuleChange, RakeRuleView, RakeRules } from '../../model/admin-cash';
import { AdminCashService } from '../../services/admin-cash.service';
import { AdminBarChartComponent, ChartPoint } from '../admin-bar-chart.component';
import { AdminConfirmDialogComponent, AdminConfirmation } from '../admin-confirm-dialog.component';
import { addDays, birr, birrValue, bpPercent, chips, count, localToday, messageOf, saveFile } from '../admin-format';
import { ADMIN_PAGE_STYLES } from '../admin-page.styles';
import { AdminRangeComponent, DayRange } from '../admin-range.component';

interface RuleForm {
  /** 'GLOBAL:NLHE', or a table's id. */
  target: string;
  percent: string;
  capChips: number | null;
  minPotChips: number;
  noFlopNoDrop: boolean;
  enabled: boolean;
}

type Pending =
  | { kind: 'rule'; form: RuleForm }
  | { kind: 'clear'; rule: RakeRuleView };

/**
 * The house's rake: what it took, by day, table, game type and player (each player's share of
 * the pots raked), with the totals as CSV; and the rules that take it, every version kept. A
 * changed rule applies to hands dealt from then on, never to one being played.
 */
@Component({
  selector: 'app-admin-cash-revenue',
  standalone: true,
  imports: [DatePipe, FormsModule, AdminBarChartComponent, AdminConfirmDialogComponent, AdminRangeComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-cash-revenue">
      <header class="page-head">
        <div>
          <h1>Revenue and rake</h1>
          <p class="muted small">Rake in birr, read from the ledger. Rake is taken only at real-money tables.</p>
        </div>
        <button type="button" class="btn btn-secondary" (click)="download()" [disabled]="downloading()" data-cy="admin-revenue-csv">
          {{ downloading() ? 'Preparing…' : 'Download CSV' }}</button>
      </header>

      <div class="toolbar">
        <app-admin-range [from]="range().from" [to]="range().to" [today]="today()" (changed)="loadRevenue($event)" />
      </div>
      @if (error()) {
        <div class="banner danger" role="alert">{{ error() }}</div>
      }

      @if (revenue(); as r) {
        <div class="tiles">
          <div class="panel tile" data-cy="admin-revenue-total"><span class="tile-label">Rake</span>
            <span class="tile-value">{{ birr(r.totalRake) }}</span><span class="tile-sub">{{ r.from }} to {{ r.to }}</span></div>
          <div class="panel tile"><span class="tile-label">Hands raked</span><span class="tile-value">{{ count(r.rakedHands) }}</span>
            <span class="tile-sub">of {{ count(r.handsPlayed) }} real-money hands</span></div>
          <div class="panel tile"><span class="tile-label">A raked hand, on average</span>
            <span class="tile-value">{{ birr(r.averageRakePerRakedHand) }}</span></div>
        </div>
        <section class="panel">
          <app-admin-bar-chart title="Rake a day (birr)" cy="chart-revenue" [series]="[{ name: 'Rake', slot: 1 }]"
            [points]="points()" [format]="birrFormat" [loading]="loading()" />
        </section>

        <div class="charts">
          <section class="panel">
            <h2>By table</h2>
            <div class="rows">
              @for (t of r.byTable; track t.key) {
                <div class="row split"><span class="name">{{ t.label }}</span><span class="num numeric">{{ birr(t.rake) }}</span>
                  <span class="num numeric muted">{{ count(t.rakedHands) }} hands</span></div>
              } @empty { <p class="muted small">No rake in this range.</p> }
            </div>
          </section>
          <section class="panel">
            <h2>By player <span class="muted small">their share of pots raked</span></h2>
            <div class="rows">
              @for (p of r.byPlayer; track p.key) {
                <div class="row split"><span class="name">{{ p.label }}</span><span class="num numeric">{{ birr(p.rake) }}</span>
                  <span class="num numeric muted">{{ count(p.rakedHands) }} hands</span></div>
              } @empty { <p class="muted small">No rake in this range.</p> }
            </div>
            @if (r.byGameType.length) {
              <h2 class="section-gap">By game</h2>
              @for (g of r.byGameType; track g.key) {
                <div class="row split"><span>{{ g.label === 'NLHE' ? "No-limit Hold'em" : g.label }}</span>
                  <span class="num numeric">{{ birr(g.rake) }}</span><span class="num numeric muted">{{ count(g.rakedHands) }} hands</span></div>
              }
            }
          </section>
        </div>
      }

      <h2 class="section-gap">Rake rules</h2>
      @if (rules(); as rr) {
        @if (!rr.realMoneyEnabled) {
          <p class="banner warning">Real money is off: no table takes rake until it is switched on.</p>
        }
        <div class="charts">
          <section class="panel" data-cy="admin-rake-global">
            <h2>Every table</h2>
            @for (g of rr.global; track g.id) {
              <p class="rule-line">
                @if (g.enabled) { <span class="status" data-status="COMPLETED">On</span> } @else { <span class="status">Off</span> }
                {{ describe(g) }}</p>
              <p class="muted small">Since {{ g.effectiveFrom | date: 'd MMM y, HH:mm' }}{{ g.createdBy ? ' by ' + g.createdBy : '' }}{{ g.reason ? ': ' + g.reason : '' }}</p>
              <button type="button" class="btn btn-secondary btn-sm" (click)="edit('GLOBAL:' + g.gameType, g)" data-cy="admin-rake-edit-global">Change</button>
            }
          </section>
          <section class="panel">
            <h2>Tables with their own rule</h2>
            <div class="rows">
              @for (t of rr.tables; track t.id) {
                <div class="row rule" data-cy="admin-rake-table-rule"><span class="name">{{ t.tableName ?? t.tableId }}
                  <span class="muted small">{{ t.enabled ? describe(t) : 'no rake' }}</span></span>
                  <button type="button" class="btn btn-ghost btn-sm" (click)="edit(t.tableId!, t)">Change</button>
                  <button type="button" class="btn btn-ghost btn-sm" (click)="ask({ kind: 'clear', rule: t })">Use the rule for every table</button></div>
              } @empty { <p class="muted small">None: every table follows the rule for every table.</p> }
            </div>
            <label class="field section-gap"><span class="field-label">Give a table its own rule</span>
              <select class="form-control" name="newTable" [ngModel]="''" (ngModelChange)="$event && edit($event, null)">
                <option value="">Choose a table…</option>
                @for (t of tablesWithoutRule(); track t.id) { <option [value]="t.id">{{ t.name }}</option> }
              </select></label>
          </section>
        </div>

        @if (form(); as f) {
          <form class="panel section-gap" (ngSubmit)="ask({ kind: 'rule', form: f })" data-cy="admin-rake-form">
            <h2>{{ targetName(f.target) }}</h2>
            <div class="kv">
              <label class="field"><span class="field-label">Share of the pot (%)</span>
                <input class="form-control" name="percent" inputmode="decimal" [ngModel]="f.percent"
                  (ngModelChange)="patch({ percent: $event })" data-cy="admin-rake-percent" />
                <span class="field-hint">Up to two decimals, at most 20.</span></label>
              <label class="field"><span class="field-label">Most from one hand (chips)</span>
                <input class="form-control" type="number" name="cap" min="1" [ngModel]="f.capChips"
                  (ngModelChange)="patch({ capChips: $event === '' || $event === null ? null : +$event })" data-cy="admin-rake-cap" />
                <span class="field-hint">Needed to switch the rake on.</span></label>
              <label class="field"><span class="field-label">Smallest pot raked (chips)</span>
                <input class="form-control" type="number" name="minPot" min="0" [ngModel]="f.minPotChips"
                  (ngModelChange)="patch({ minPotChips: +$event || 0 })" /></label>
            </div>
            <div class="actions section-gap">
              <label class="check"><input type="checkbox" name="nfnd" [ngModel]="f.noFlopNoDrop" (ngModelChange)="patch({ noFlopNoDrop: $event })" />
                No flop, no rake</label>
              <label class="check"><input type="checkbox" name="enabled" [ngModel]="f.enabled" (ngModelChange)="patch({ enabled: $event })"
                data-cy="admin-rake-enabled" /> Take rake</label>
            </div>
            @if (formProblem()) { <p class="field-hint" role="alert">{{ formProblem() }}</p> }
            <div class="actions section-gap">
              <button type="submit" class="btn btn-primary" [disabled]="!!formProblem()" data-cy="admin-rake-save">Save rule…</button>
              <button type="button" class="btn btn-secondary" (click)="form.set(null)">Cancel</button>
            </div>
          </form>
        }

        <details class="panel section-gap">
          <summary>Every version ({{ rr.history.length }})</summary>
          <div class="rows section-gap">
            @for (h of rr.history; track h.id) {
              <div class="row history"><span class="small">{{ h.scope === 'GLOBAL' ? 'Every table' : (h.tableName ?? h.tableId) }}</span>
                <span class="small">{{ h.enabled ? describe(h) : 'off' }}</span>
                <span class="small muted">{{ h.effectiveFrom | date: 'd MMM y, HH:mm' }} – {{ h.supersededAt ? (h.supersededAt | date: 'd MMM y, HH:mm') : 'now' }}</span>
                <span class="small muted">{{ h.createdBy ?? '' }}{{ h.reason ? ': ' + h.reason : '' }}</span></div>
            }
          </div>
        </details>
      }

      @if (pending(); as p) {
        @if (p.kind === 'rule') {
          <app-admin-confirm-dialog [title]="'Change the rake: ' + targetName(p.form.target)" confirmLabel="Save rule" [danger]="p.form.enabled"
            [message]="'For hands dealt from now on: ' + (p.form.enabled ? describeForm(p.form) : 'no rake') + '. A hand being played keeps the rule it was dealt under.'"
            [busy]="busy()" [error]="dialogError()" (confirmed)="saveRule(p.form, $event)" (cancelled)="pending.set(null)" />
        } @else {
          <app-admin-confirm-dialog [title]="'End ' + (p.rule.tableName ?? 'this table') + '’s own rule?'" confirmLabel="End it"
            message="The rule for every table applies there from its next hand." [busy]="busy()" [error]="dialogError()"
            (confirmed)="clearRule(p.rule, $event)" (cancelled)="pending.set(null)" />
        }
      }
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .row.split { grid-template-columns: minmax(0, 1fr) 7.5rem 6.5rem; }
    .row.rule { grid-template-columns: minmax(0, 1fr) auto auto; }
    .row.history { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) minmax(0, 1.2fr) minmax(0, 1.4fr); }
    .rule-line { display: flex; align-items: center; gap: var(--space-2); margin: 0 0 var(--space-1); color: var(--text-primary); }
    .check { display: inline-flex; align-items: center; gap: var(--space-2); font-size: var(--text-sm); color: var(--text-secondary); }
    details summary { cursor: pointer; color: var(--text-secondary); }
    select.form-control { padding-block: 6px; max-width: 22rem; }
  `],
})
export class AdminCashRevenueComponent implements OnInit {
  private readonly api = inject(AdminCashService);

  readonly revenue = signal<CashRevenue | null>(null);
  readonly rules = signal<RakeRules | null>(null);
  readonly tables = signal<CashTableRow[]>([]);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly range = signal<DayRange>({ from: '', to: '' });
  readonly today = signal(localToday());
  readonly downloading = signal(false);
  readonly form = signal<RuleForm | null>(null);
  readonly pending = signal<Pending | null>(null);
  readonly busy = signal(false);
  readonly dialogError = signal<string | null>(null);

  readonly birr = birr;
  readonly count = count;
  readonly birrFormat = (v: number) => v.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });

  /** Every day of the range, a day with no rake at nothing (the server lists only days with some). */
  readonly points = computed<ChartPoint[]>(() => {
    const r = this.revenue();
    if (!r) return [];
    const byDay = new Map(r.byDay.map(d => [d.key, d.rake]));
    const out: ChartPoint[] = [];
    for (let day = r.from; day <= r.to && out.length <= 400; day = addDays(day, 1)) {
      out.push({ day, values: [birrValue(byDay.get(day) ?? 0)] });
    }
    return out;
  });

  readonly tablesWithoutRule = computed(() => {
    const own = new Set((this.rules()?.tables ?? []).map(r => r.tableId));
    return this.tables().filter(t => !own.has(t.id));
  });

  readonly formProblem = computed(() => {
    const f = this.form();
    if (!f) return null;
    if (!/^\d{1,2}(\.\d{1,2})?$/.test(f.percent.trim())) return 'Write the share as a number with at most two decimals, for example 7 or 7.5.';
    if (Number(f.percent) > 20) return 'At most 20%.';
    if (f.enabled && Number(f.percent) <= 0) return 'A rake that is on takes more than 0%.';
    if (f.enabled && !f.capChips) return 'Set the most taken from one hand before switching the rake on.';
    if (f.minPotChips < 0) return 'The smallest pot raked is 0 or more.';
    return null;
  });

  ngOnInit(): void {
    this.loadRevenue(null);
    this.loadRules();
    this.api.tables().subscribe({ next: t => this.tables.set(t), error: () => this.tables.set([]) });
  }

  loadRevenue(range: DayRange | null): void {
    this.loading.set(true);
    this.error.set(null);
    const asked = range && range.from ? range : null;
    this.api.revenue(asked?.from, asked?.to).subscribe({
      next: revenue => {
        this.revenue.set(revenue);
        this.range.set({ from: revenue.from, to: revenue.to });
        if (!asked) this.today.set(revenue.to);
        this.loading.set(false);
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The revenue could not be loaded.'));
      },
    });
  }

  loadRules(): void {
    this.api.rakeRules().subscribe({
      next: rules => this.rules.set(rules),
      error: err => this.error.set(messageOf(err, 'The rake rules could not be loaded.')),
    });
  }

  download(): void {
    this.downloading.set(true);
    const r = this.range();
    this.api.revenueCsv(r.from || null, r.to || null).subscribe({
      next: file => {
        this.downloading.set(false);
        saveFile(file);
      },
      error: err => {
        this.downloading.set(false);
        this.error.set(messageOf(err, 'The CSV could not be prepared.'));
      },
    });
  }

  describe(rule: RakeRuleView): string {
    const parts = [`${bpPercent(rule.percentBp)} of the pot`];
    parts.push(rule.capChips ? `at most ${chips(rule.capChips)} a hand` : 'no cap');
    if (rule.minPotChips > 0) parts.push(`pots from ${chips(rule.minPotChips)}`);
    if (rule.noFlopNoDrop) parts.push('no flop, no rake');
    return parts.join(' · ');
  }

  describeForm(f: RuleForm): string {
    const parts = [`${Number(f.percent)}% of the pot`, f.capChips ? `at most ${chips(f.capChips)} a hand` : 'no cap'];
    if (f.minPotChips > 0) parts.push(`pots from ${chips(f.minPotChips)}`);
    if (f.noFlopNoDrop) parts.push('no flop, no rake');
    return parts.join(', ');
  }

  targetName(target: string): string {
    if (target.startsWith('GLOBAL:')) return 'every table';
    return this.tables().find(t => t.id === target)?.name ?? 'this table';
  }

  edit(target: string, rule: RakeRuleView | null): void {
    const base = rule ?? this.rules()?.global[0] ?? null;
    this.form.set({
      target,
      percent: base ? String(Number((base.percentBp / 100).toFixed(2))) : '7',
      capChips: base?.capChips ?? null,
      minPotChips: base?.minPotChips ?? 0,
      noFlopNoDrop: base?.noFlopNoDrop ?? false,
      enabled: base?.enabled ?? false,
    });
  }

  patch(change: Partial<RuleForm>): void {
    this.form.update(f => (f ? { ...f, ...change } : f));
  }

  ask(pending: Pending): void {
    if (pending.kind === 'rule' && this.formProblem()) return;
    this.dialogError.set(null);
    this.pending.set(pending);
  }

  saveRule(f: RuleForm, confirmation: AdminConfirmation): void {
    const change: RakeRuleChange = {
      percent: f.percent.trim(), capChips: f.capChips, minPotChips: f.minPotChips, noFlopNoDrop: f.noFlopNoDrop,
      enabled: f.enabled, reason: confirmation.reason,
    };
    const call = f.target.startsWith('GLOBAL:')
      ? this.api.changeGlobalRake(f.target.slice('GLOBAL:'.length), change)
      : this.api.changeTableRake(f.target, change);
    this.busy.set(true);
    call.subscribe({
      next: () => {
        this.busy.set(false);
        this.pending.set(null);
        this.form.set(null);
        this.loadRules();
      },
      error: err => {
        this.busy.set(false);
        this.dialogError.set(messageOf(err, 'The rule could not be saved.'));
      },
    });
  }

  clearRule(rule: RakeRuleView, confirmation: AdminConfirmation): void {
    this.busy.set(true);
    this.api.clearTableRake(rule.tableId!, confirmation.reason).subscribe({
      next: () => {
        this.busy.set(false);
        this.pending.set(null);
        this.loadRules();
      },
      error: err => {
        this.busy.set(false);
        this.dialogError.set(messageOf(err, 'The rule could not be ended.'));
      },
    });
  }
}
