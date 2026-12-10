import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { CashReport, ReportPeriod, ReportRow } from '../../model/admin-cash';
import { AdminCashService } from '../../services/admin-cash.service';
import { birr, change, count, localToday, messageOf, percent, saveFile } from '../admin-format';
import { ADMIN_PAGE_STYLES } from '../admin-page.styles';
import { AdminRangeComponent, DayRange } from '../admin-range.component';

interface Compared {
  label: string;
  now: string;
  before: string;
  /** Signed share, or null with nothing to compare against. */
  delta: number | null;
}

/**
 * Cash-game figures by day, week or month. Gameplay and money are kept in separate blocks;
 * the totals are compared with the period of the same length just before. Money is read from
 * the ledger; hands from the settlement records; players from their stays at tables.
 */
@Component({
  selector: 'app-admin-cash-reports',
  standalone: true,
  imports: [FormsModule, AdminRangeComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-cash-reports">
      <header class="page-head">
        <div>
          <h1>Reports</h1>
          <p class="muted small">Money in birr, from the ledger. Weeks run Monday to Sunday.</p>
        </div>
        <button type="button" class="btn btn-secondary" (click)="download()" [disabled]="downloading()" data-cy="admin-report-csv">
          {{ downloading() ? 'Preparing…' : 'Download CSV' }}</button>
      </header>

      <div class="toolbar">
        <app-admin-range [from]="range().from" [to]="range().to" [today]="today()" (changed)="load($event, period())" />
        <label class="field"><span class="field-label">By</span>
          <select class="form-control" name="period" [ngModel]="period()" (ngModelChange)="load(range(), $event)" data-cy="admin-report-period">
            <option value="day">Day</option><option value="week">Week</option><option value="month">Month</option>
          </select></label>
      </div>
      @if (error()) {
        <div class="banner danger" role="alert">{{ error() }}</div>
      }

      @if (report(); as r) {
        <h2>Against the {{ r.previousTotal.from }} to {{ r.previousTotal.to }} before</h2>
        <div class="tiles">
          @for (c of compared(); track c.label) {
            <div class="panel tile" data-cy="admin-report-compare"><span class="tile-label">{{ c.label }}</span>
              <span class="tile-value">{{ c.now }}</span>
              <span class="tile-sub">before {{ c.before }}
                @if (c.delta !== null) {
                  <span [class.up]="c.delta > 0" [class.down]="c.delta < 0">{{ c.delta > 0 ? '▲' : c.delta < 0 ? '▼' : '' }}
                    {{ c.delta > 0 ? '+' : '' }}{{ percent(c.delta, 1) }}</span>
                }
              </span></div>
          }
        </div>

        <section class="panel">
          <h2>Play</h2>
          <div class="rows" role="table" aria-label="Play by period">
            <div class="row head play" role="row"><span>Period</span><span class="num">Hands</span><span class="num">For money</span>
              <span class="num">Players</span><span class="num">New</span><span class="num">Returning</span><span class="num">Seats used</span></div>
            @for (row of allRows(); track row.label + row.from) {
              <div class="row play" role="row" [class.total]="row === r.total || row === r.previousTotal" data-cy="admin-report-row">
                <span>{{ row.label }}</span><span class="num numeric">{{ count(row.hands) }}</span>
                <span class="num numeric">{{ count(row.realHands) }}</span><span class="num numeric">{{ count(row.activePlayers) }}</span>
                <span class="num numeric">{{ count(row.newPlayers) }}</span><span class="num numeric">{{ count(row.returningPlayers) }}</span>
                <span class="num numeric">{{ percent(row.seatUtilization, 1) }}</span></div>
            }
          </div>
        </section>

        <section class="panel">
          <h2>Money <span class="muted small">birr</span></h2>
          <div class="rows" role="table" aria-label="Money by period">
            <div class="row head money" role="row"><span>Period</span><span class="num">Brought to tables</span>
              <span class="num">Taken from tables</span><span class="num">Rake</span><span class="num">Hands raked</span></div>
            @for (row of allRows(); track row.label + row.from) {
              <div class="row money" role="row" [class.total]="row === r.total || row === r.previousTotal">
                <span>{{ row.label }}</span><span class="num numeric">{{ birr(row.buyIns) }}</span>
                <span class="num numeric">{{ birr(row.cashOuts) }}</span><span class="num numeric">{{ birr(row.rake) }}</span>
                <span class="num numeric">{{ count(row.rakedHands) }}</span></div>
            }
          </div>
          <p class="muted small section-gap">At real-money tables now: {{ birr(r.realMoneyInPlayNow) }} birr.</p>
        </section>

        <div class="charts">
          <section class="panel">
            <h2>Busiest tables <span class="muted small">hands</span></h2>
            @for (t of r.mostActiveTables; track t.key) {
              <div class="row ranked"><span class="name">{{ t.label }}</span><span class="num numeric">{{ count(t.value) }}</span></div>
            } @empty { <p class="muted small">No hands in this range.</p> }
          </section>
          <section class="panel">
            <h2>Most active players <span class="muted small">hands</span></h2>
            @for (p of r.mostActivePlayers; track p.key) {
              <div class="row ranked"><span class="name">{{ p.label }}</span><span class="num numeric">{{ count(p.value) }}</span></div>
            } @empty { <p class="muted small">No hands in this range.</p> }
          </section>
        </div>
      } @else if (loading()) {
        <div class="state"><span class="muted">Loading…</span></div>
      }
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .row.play { grid-template-columns: minmax(0, 1.4fr) repeat(6, minmax(0, 1fr)); }
    .row.money { grid-template-columns: minmax(0, 1.4fr) repeat(4, minmax(0, 1fr)); }
    .row.ranked { grid-template-columns: minmax(0, 1fr) auto; margin-bottom: 2px; }
    .row.total { background: var(--fill-muted); font-weight: var(--weight-semibold); }
    select.form-control { padding-block: 6px; }
    @media (width <= 900px) { .row.play, .row.money { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } .row.head { display: none; } }
  `],
})
export class AdminCashReportsComponent implements OnInit {
  private readonly api = inject(AdminCashService);

  readonly report = signal<CashReport | null>(null);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly range = signal<DayRange>({ from: '', to: '' });
  readonly today = signal(localToday());
  readonly period = signal<ReportPeriod>('day');
  readonly downloading = signal(false);

  readonly birr = birr;
  readonly count = count;
  readonly percent = percent;

  readonly allRows = computed<ReportRow[]>(() => {
    const r = this.report();
    return r ? [...r.rows, r.total, r.previousTotal] : [];
  });

  readonly compared = computed<Compared[]>(() => {
    const r = this.report();
    if (!r) return [];
    const now = r.total;
    const before = r.previousTotal;
    return [
      { label: 'Rake (birr)', now: birr(now.rake), before: birr(before.rake), delta: change(now.rake, before.rake) },
      { label: 'Hands', now: count(now.hands), before: count(before.hands), delta: change(now.hands, before.hands) },
      { label: 'Players', now: count(now.activePlayers), before: count(before.activePlayers),
        delta: change(now.activePlayers, before.activePlayers) },
      { label: 'New players', now: count(now.newPlayers), before: count(before.newPlayers), delta: change(now.newPlayers, before.newPlayers) },
      { label: 'Brought to tables (birr)', now: birr(now.buyIns), before: birr(before.buyIns), delta: change(now.buyIns, before.buyIns) },
    ];
  });

  ngOnInit(): void {
    this.load(null, 'day');
  }

  load(range: DayRange | null, period: ReportPeriod): void {
    this.loading.set(true);
    this.error.set(null);
    this.period.set(period);
    const asked = range && range.from ? range : null;
    this.api.report(period, asked?.from, asked?.to).subscribe({
      next: report => {
        this.report.set(report);
        this.range.set({ from: report.from, to: report.to });
        if (!asked) this.today.set(report.to);
        this.loading.set(false);
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The report could not be loaded.'));
      },
    });
  }

  download(): void {
    this.downloading.set(true);
    const r = this.range();
    this.api.reportCsv(this.period(), r.from || null, r.to || null).subscribe({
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
}
