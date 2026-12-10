import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { CashOverview } from '../../model/admin-cash';
import { AdminCashService } from '../../services/admin-cash.service';
import { AdminBarChartComponent, ChartPoint } from '../admin-bar-chart.component';
import { birr, birrValue, chips, count, localToday, messageOf, percent } from '../admin-format';
import { ADMIN_PAGE_STYLES } from '../admin-page.styles';
import { AdminRangeComponent, DayRange } from '../admin-range.component';

/**
 * The cash games at a glance: tables, seats and money in play now; then hands, rake, money in
 * and out and players over the range chosen, day by day. Every money figure is read from the
 * ledger by the server; nothing here is estimated.
 */
@Component({
  selector: 'app-admin-cash-overview',
  standalone: true,
  imports: [RouterLink, AdminBarChartComponent, AdminRangeComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-cash-overview">
      <header class="page-head">
        <div>
          <h1>Cash games</h1>
          <p class="muted small">Now, and over the days chosen. Money is in birr; one chip is one birr.</p>
        </div>
        @if (data(); as d) {
          <span class="mode" [attr.data-mode]="d.realMoneyEnabled ? 'REAL' : 'PLAY'" data-cy="admin-cash-mode">
            {{ d.realMoneyEnabled ? 'Real money on' : 'Free chips: real money off' }}</span>
        }
      </header>

      @if (data(); as d) {
        @if (!d.realMoneyEnabled) {
          <div class="banner warning" role="status"><span>Cash tables play for free chips. Real money is switched on in
            <a routerLink="/admin/settings">Settings</a>; tables with players change once they are empty.</span></div>
        }
      }

      <div class="toolbar">
        <app-admin-range [from]="range().from" [to]="range().to" [today]="today()" (changed)="load($event)" />
      </div>

      @if (error()) {
        <div class="banner danger" role="alert">{{ error() }}
          <button type="button" class="btn-link" (click)="load(range())">Try again</button></div>
      }

      @if (data(); as d) {
        <h2>Now</h2>
        <div class="tiles">
          <div class="panel tile" data-cy="tile-tables"><span class="tile-label">Tables in service</span>
            <span class="tile-value">{{ d.activeTables }}</span>
            <span class="tile-sub">{{ d.runningTables }} dealing · {{ d.tables }} in all</span></div>
          <div class="panel tile" data-cy="tile-seats"><span class="tile-label">Seats taken</span>
            <span class="tile-value">{{ d.occupiedSeats }} of {{ d.totalSeats }}</span>
            <span class="tile-sub">{{ percent(d.utilization) }} of seats in service</span></div>
          <div class="panel tile"><span class="tile-label">Players seated</span>
            <span class="tile-value">{{ count(d.playersSeated) }}</span>
            <span class="tile-sub">{{ d.avgPlayersPerTable.toFixed(1) }} a table with players</span></div>
          <div class="panel tile" data-cy="tile-money"><span class="tile-label">Money at tables</span>
            <span class="tile-value">{{ birr(d.realMoneyInPlay) }}</span>
            <span class="tile-sub">birr, at real-money tables</span></div>
          <div class="panel tile"><span class="tile-label">Free chips at tables</span>
            <span class="tile-value">{{ chips(d.playChipsInPlay) }}</span>
            <span class="tile-sub">not money</span></div>
        </div>

        <h2>Rake <span class="muted small">birr, from the ledger</span></h2>
        <div class="tiles">
          <div class="panel tile" data-cy="tile-rake-today"><span class="tile-label">Today</span>
            <span class="tile-value">{{ birr(d.rakeToday) }}</span></div>
          <div class="panel tile"><span class="tile-label">This week</span><span class="tile-value">{{ birr(d.rakeThisWeek) }}</span></div>
          <div class="panel tile"><span class="tile-label">This month</span><span class="tile-value">{{ birr(d.rakeThisMonth) }}</span></div>
          <div class="panel tile" data-cy="tile-rake-range"><span class="tile-label">{{ rangeLabel() }}</span>
            <span class="tile-value">{{ birr(d.rakeInRange) }}</span></div>
          <div class="panel tile"><span class="tile-label">All time</span><span class="tile-value">{{ birr(d.rakeAllTime) }}</span></div>
        </div>

        <h2>{{ rangeLabel() }}</h2>
        <div class="tiles">
          <div class="panel tile" data-cy="tile-hands"><span class="tile-label">Hands dealt</span>
            <span class="tile-value">{{ count(d.handsInRange) }}</span>
            <span class="tile-sub">{{ count(d.realHandsInRange) }} for real money</span></div>
          <div class="panel tile"><span class="tile-label">Hands a table</span>
            <span class="tile-value">{{ d.avgHandsPerTable.toFixed(1) }}</span>
            <span class="tile-sub">at tables that dealt</span></div>
        </div>

        <div class="charts">
          <section class="panel"><app-admin-bar-chart title="Rake a day (birr)" cy="chart-rake"
            [series]="[{ name: 'Rake', slot: 1 }]" [points]="rakePoints()" [format]="birrFormat" [loading]="loading()" /></section>
          <section class="panel"><app-admin-bar-chart title="Hands a day" cy="chart-hands"
            [series]="[{ name: 'Hands', slot: 1 }]" [points]="handPoints()" [loading]="loading()" /></section>
          <section class="panel"><app-admin-bar-chart title="Money to and from tables a day (birr)" cy="chart-money"
            [series]="[{ name: 'Bought in', slot: 1 }, { name: 'Cashed out', slot: 2 }]" [points]="moneyPoints()"
            [format]="birrFormat" [loading]="loading()" /></section>
          <section class="panel"><app-admin-bar-chart title="Players a day" cy="chart-players"
            [series]="[{ name: 'Players', slot: 1 }]" [points]="playerPoints()" [loading]="loading()" /></section>
        </div>
      } @else if (loading()) {
        <div class="state"><span class="muted">Loading…</span></div>
      }
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES],
})
export class AdminCashOverviewComponent implements OnInit {
  private readonly api = inject(AdminCashService);

  readonly data = signal<CashOverview | null>(null);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly range = signal<DayRange>({ from: '', to: '' });
  /** The server's today once heard (the first load asks for its default range); the browser's until then. */
  readonly today = signal(localToday());

  readonly birr = birr;
  readonly chips = chips;
  readonly count = count;
  readonly percent = percent;
  readonly birrFormat = (v: number) => v.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });

  readonly rangeLabel = computed(() => {
    const r = this.range();
    if (!r.from) return 'The days chosen';
    return r.from === r.to ? r.from : `${r.from} to ${r.to}`;
  });

  readonly rakePoints = computed<ChartPoint[]>(() =>
    (this.data()?.days ?? []).map(d => ({ day: d.date, values: [birrValue(d.rake)] })));
  readonly handPoints = computed<ChartPoint[]>(() =>
    (this.data()?.days ?? []).map(d => ({ day: d.date, values: [d.hands] })));
  readonly moneyPoints = computed<ChartPoint[]>(() =>
    (this.data()?.days ?? []).map(d => ({ day: d.date, values: [birrValue(d.buyIns), birrValue(d.cashOuts)] })));
  readonly playerPoints = computed<ChartPoint[]>(() =>
    (this.data()?.days ?? []).map(d => ({ day: d.date, values: [d.activePlayers] })));

  ngOnInit(): void {
    this.load(null);
  }

  /** Loads a range; with none, the server's last 30 days, which also tells us its today. */
  load(range: DayRange | null): void {
    this.loading.set(true);
    this.error.set(null);
    const asked = range && range.from ? range : null;
    this.api.overview(asked?.from, asked?.to).subscribe({
      next: overview => {
        this.data.set(overview);
        this.range.set({ from: overview.from, to: overview.to });
        if (!asked) this.today.set(overview.to);
        this.loading.set(false);
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The overview could not be loaded.'));
      },
    });
  }
}
