import {
  AfterViewInit,
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  computed,
  inject,
  input,
  signal,
  viewChild,
} from '@angular/core';

import { shortDay } from './admin-format';

/** A series: its name, and its place in the chart palette (1: the site's blue, 2: orange). */
export interface ChartSeries {
  name: string;
  slot: 1 | 2;
}

/** One day: its values, one per series, in display units. */
export interface ChartPoint {
  /** "2026-12-09". */
  day: string;
  values: number[];
}

interface Bar {
  x: number;
  width: number;
  path: string;
  slot: 1 | 2;
}

interface Band {
  index: number;
  x: number;
  width: number;
  bars: Bar[];
}

const HEIGHT = 168;
const MARGIN = { top: 10, right: 8, bottom: 22, left: 48 };
const BAR_MAX = 24;
const GAP = 2;

/** A clean step near a rough one: 1, 2 or 5 times a power of ten. */
export function niceStep(rough: number): number {
  if (!(rough > 0)) return 1;
  const power = Math.pow(10, Math.floor(Math.log10(rough)));
  const f = rough / power;
  return (f <= 1 ? 1 : f <= 2 ? 2 : f <= 5 ? 5 : 10) * power;
}

/** An axis tick in full under 10,000 and compact from there (12K, 1.5M). */
export function tickLabel(n: number): string {
  const abs = Math.abs(n);
  if (abs >= 1_000_000) return `${Number((n / 1_000_000).toFixed(1))}M`;
  if (abs >= 10_000) return `${Number((n / 1_000).toFixed(1))}K`;
  return n.toLocaleString('en-US', { maximumFractionDigits: 2 });
}

/** A bar growing from the baseline, its data end rounded (4px), square where it meets the axis. */
export function barPath(x: number, y: number, width: number, height: number): string {
  if (height <= 0 || width <= 0) return '';
  const r = Math.min(4, width / 2, height);
  const base = y + height;
  return `M${x},${base}V${y + r}Q${x},${y} ${x + r},${y}H${x + width - r}Q${x + width},${y} ${x + width},${y + r}V${base}Z`;
}

/**
 * Columns by day, drawn in SVG with no chart library: one series, or two side by side on the
 * same axis (never two scales). Hover or focus a day for its values; the same values are in
 * the table view beneath, so nothing is reachable only by hovering. Colour follows the series,
 * and a legend names them when there are two; text is never in a series colour.
 */
@Component({
  selector: 'app-admin-bar-chart',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <figure class="chart" [class.is-loading]="loading()" [attr.data-cy]="cy()">
      <figcaption class="chart-head">
        <span class="chart-title">{{ title() }}</span>
        @if (series().length > 1) {
          <span class="legend">
            @for (s of series(); track s.name) {
              <span class="key"><span class="swatch" [attr.data-slot]="s.slot"></span>{{ s.name }}</span>
            }
          </span>
        }
      </figcaption>

      <div class="plot" #plot>
        <svg [attr.width]="width()" [attr.height]="height" [attr.viewBox]="'0 0 ' + width() + ' ' + height"
          role="img" [attr.aria-label]="title() + ': ' + summary()" tabindex="0"
          (focus)="focusLast()" (blur)="active.set(null)" (keydown)="key($event)" (pointerleave)="active.set(null)">
          @for (t of ticks(); track t.value) {
            <line class="grid" [attr.x1]="margin.left" [attr.x2]="width() - margin.right" [attr.y1]="t.y" [attr.y2]="t.y" />
            <text class="tick" [attr.x]="margin.left - 6" [attr.y]="t.y" dy="0.32em" text-anchor="end">{{ t.label }}</text>
          }
          @if (active() !== null) {
            <rect class="band-hover" [attr.x]="bands()[active()!].x" [attr.y]="margin.top"
              [attr.width]="bands()[active()!].width" [attr.height]="plotHeight" />
          }
          @for (b of bands(); track b.index) {
            @for (bar of b.bars; track $index) {
              @if (bar.path) { <path class="bar" [attr.data-slot]="bar.slot" [attr.d]="bar.path" /> }
            }
          }
          <line class="baseline" [attr.x1]="margin.left" [attr.x2]="width() - margin.right"
            [attr.y1]="margin.top + plotHeight" [attr.y2]="margin.top + plotHeight" />
          @for (l of xLabels(); track l.index) {
            <text class="tick" [attr.x]="l.x" [attr.y]="height - 6" text-anchor="middle">{{ l.label }}</text>
          }
          @for (b of bands(); track b.index) {
            <rect class="hit" [attr.x]="b.x" [attr.y]="margin.top" [attr.width]="b.width" [attr.height]="plotHeight"
              (pointerenter)="active.set(b.index)" />
          }
        </svg>
        @if (empty()) {
          <p class="empty">{{ emptyText() }}</p>
        }
        @if (active() !== null && points()[active()!]; as p) {
          <div class="tooltip" role="status" [style.left.px]="tooltipLeft()">
            <span class="tip-day">{{ dayLabel(p.day) }}</span>
            @for (s of series(); track s.name; let i = $index) {
              <span class="tip-row"><span class="line-key" [attr.data-slot]="s.slot"></span>
                <strong>{{ format()(valueAt(p, i)) }}</strong><span class="tip-name">{{ s.name }}</span></span>
            }
          </div>
        }
      </div>

      <details class="table-view">
        <summary>Table</summary>
        <table>
          <thead><tr><th scope="col">Day</th>
            @for (s of series(); track s.name) { <th scope="col" class="num">{{ s.name }}</th> }</tr></thead>
          <tbody>
            @for (p of points(); track p.day) {
              <tr><th scope="row">{{ p.day }}</th>
                @for (v of p.values; track $index) { <td class="num">{{ format()(v) }}</td> }</tr>
            }
          </tbody>
        </table>
      </details>
    </figure>
  `,
  styles: [`
    :host { display: block; --series-1: var(--accent); --series-2: #d95926; }
    .chart { margin: 0; min-width: 0; transition: opacity 120ms ease; }
    .chart.is-loading { opacity: 0.5; }
    .chart-head { display: flex; align-items: baseline; justify-content: space-between; gap: var(--space-3); flex-wrap: wrap;
      margin-bottom: var(--space-2); }
    .chart-title { color: var(--text-primary); font-size: var(--text-sm); font-weight: var(--weight-semibold); }
    .legend { display: flex; gap: var(--space-3); color: var(--text-secondary); font-size: var(--text-xs); }
    .key { display: inline-flex; align-items: center; gap: var(--space-1); }
    .swatch { width: 10px; height: 10px; border-radius: 2px; background: var(--series-1); }
    .swatch[data-slot="2"], .line-key[data-slot="2"] { background: var(--series-2); }
    .plot { position: relative; min-width: 0; }
    svg { display: block; width: 100%; overflow: visible; outline: none; }
    svg:focus-visible { outline: 2px solid var(--border-accent); outline-offset: 2px; border-radius: var(--radius-sm); }
    .grid { stroke: var(--border-subtle); stroke-width: 1; shape-rendering: crispEdges; }
    .baseline { stroke: var(--border-muted); stroke-width: 1; shape-rendering: crispEdges; }
    .tick { fill: var(--text-muted); font-size: 10px; font-variant-numeric: tabular-nums; }
    .bar { fill: var(--series-1); }
    .bar[data-slot="2"] { fill: var(--series-2); }
    .band-hover { fill: var(--fill-muted); }
    .hit { fill: transparent; cursor: default; }
    .empty { position: absolute; inset: 0 0 22px 48px; display: flex; align-items: center; justify-content: center; margin: 0;
      color: var(--text-muted); font-size: var(--text-xs); pointer-events: none; }
    .tooltip { position: absolute; top: 0; transform: translateX(-50%); display: flex; flex-direction: column; gap: 2px;
      padding: var(--space-2) var(--space-3); border: 1px solid var(--border-muted); border-radius: var(--radius-md);
      background: var(--bg-elevated); box-shadow: 0 6px 18px rgb(0 0 0 / 35%); pointer-events: none; white-space: nowrap; z-index: 2; }
    .tip-day { color: var(--text-secondary); font-size: var(--text-2xs); }
    .tip-row { display: flex; align-items: center; gap: var(--space-2); font-size: var(--text-xs); }
    .tip-row strong { color: var(--text-primary); font-variant-numeric: tabular-nums; }
    .tip-name { color: var(--text-muted); }
    .line-key { width: 12px; height: 2px; border-radius: 1px; background: var(--series-1); }
    .table-view { margin-top: var(--space-2); font-size: var(--text-xs); color: var(--text-secondary); }
    .table-view summary { cursor: pointer; color: var(--text-muted); }
    .table-view table { width: 100%; margin-top: var(--space-2); border-collapse: collapse; }
    .table-view th, .table-view td { padding: 2px var(--space-2); text-align: left; font-weight: var(--weight-normal); }
    .table-view .num { text-align: right; font-variant-numeric: tabular-nums; }
    .table-view thead th { color: var(--text-muted); }
  `],
})
export class AdminBarChartComponent implements AfterViewInit {
  private readonly destroyRef = inject(DestroyRef);
  private readonly plot = viewChild<ElementRef<HTMLElement>>('plot');

  readonly title = input.required<string>();
  readonly series = input.required<ChartSeries[]>();
  readonly points = input.required<ChartPoint[]>();
  /** A value as the tooltip and table show it. */
  readonly format = input<(value: number) => string>(v => v.toLocaleString('en-US'));
  readonly loading = input(false);
  readonly emptyText = input('Nothing in this range');
  readonly cy = input<string | null>(null);

  readonly margin = MARGIN;
  readonly height = HEIGHT;
  readonly plotHeight = HEIGHT - MARGIN.top - MARGIN.bottom;
  readonly width = signal(640);
  readonly active = signal<number | null>(null);

  ngAfterViewInit(): void {
    const element = this.plot()?.nativeElement;
    if (!element) return;
    const measure = () => {
      const w = Math.floor(element.getBoundingClientRect().width);
      if (w > 0) this.width.set(Math.max(240, w));
    };
    measure();
    if (typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    this.destroyRef.onDestroy(() => observer.disconnect());
  }

  private readonly max = computed(() =>
    this.points().reduce((m, p) => Math.max(m, ...p.values.map(v => (Number.isFinite(v) ? v : 0))), 0));

  readonly empty = computed(() => this.max() <= 0);

  private readonly scale = computed(() => {
    const step = niceStep(this.max() / 4);
    const top = Math.max(step, Math.ceil(this.max() / step) * step);
    return { step, top };
  });

  readonly ticks = computed(() => {
    const { step, top } = this.scale();
    const out: { value: number; y: number; label: string }[] = [];
    for (let v = 0; v <= top + step / 2; v += step) {
      out.push({ value: v, y: this.y(v), label: tickLabel(v) });
    }
    return out;
  });

  readonly bands = computed<Band[]>(() => {
    const points = this.points();
    const n = Math.max(1, points.length);
    const plotWidth = this.width() - MARGIN.left - MARGIN.right;
    const band = plotWidth / n;
    const k = Math.max(1, this.series().length);
    const barWidth = Math.max(1, Math.min(BAR_MAX, (band * 0.72 - GAP * (k - 1)) / k));
    const group = barWidth * k + GAP * (k - 1);
    return points.map((p, index) => {
      const x = MARGIN.left + index * band;
      const start = x + (band - group) / 2;
      const bars = this.series().map((s, i) => {
        const value = Math.max(0, p.values[i] ?? 0);
        const top = this.y(value);
        const barX = start + i * (barWidth + GAP);
        return { x: barX, width: barWidth, slot: s.slot, path: barPath(barX, top, barWidth, MARGIN.top + this.plotHeight - top) };
      });
      return { index, x, width: band, bars };
    });
  });

  readonly xLabels = computed(() => {
    const points = this.points();
    const plotWidth = this.width() - MARGIN.left - MARGIN.right;
    const fit = Math.max(2, Math.floor(plotWidth / 56));
    const every = Math.max(1, Math.ceil(points.length / fit));
    const band = plotWidth / Math.max(1, points.length);
    // Counted back from the last day, so the latest is always labelled and the spacing is even.
    return points
      .map((p, index) => ({ index, x: MARGIN.left + index * band + band / 2, label: shortDay(p.day) }))
      .filter(l => (points.length - 1 - l.index) % every === 0);
  });

  readonly summary = computed(() => {
    const points = this.points();
    if (points.length === 0) return 'no days';
    const totals = this.series().map((s, i) => `${s.name} ${this.format()(points.reduce((t, p) => t + (p.values[i] ?? 0), 0))}`);
    return `${points.length} days from ${points[0].day} to ${points[points.length - 1].day}; in all ${totals.join(', ')}`;
  });

  readonly tooltipLeft = computed(() => {
    const index = this.active();
    if (index === null) return 0;
    const b = this.bands()[index];
    if (!b) return 0;
    const centre = b.x + b.width / 2;
    return Math.min(Math.max(centre, 70), this.width() - 70);
  });

  private y(value: number): number {
    return MARGIN.top + this.plotHeight - (value / this.scale().top) * this.plotHeight;
  }

  /** A point's value for one series; nothing when the point has fewer values than series. */
  valueAt(point: ChartPoint, index: number): number {
    const value = point.values[index];
    return Number.isFinite(value) ? value : 0;
  }

  dayLabel(day: string): string {
    return `${shortDay(day)} ${day.slice(0, 4)}`;
  }

  focusLast(): void {
    if (this.points().length > 0) this.active.set(this.points().length - 1);
  }

  key(event: KeyboardEvent): void {
    const n = this.points().length;
    if (n === 0) return;
    const now = this.active() ?? n - 1;
    if (event.key === 'ArrowLeft') {
      this.active.set(Math.max(0, now - 1));
      event.preventDefault();
    } else if (event.key === 'ArrowRight') {
      this.active.set(Math.min(n - 1, now + 1));
      event.preventDefault();
    } else if (event.key === 'Home') {
      this.active.set(0);
      event.preventDefault();
    } else if (event.key === 'End') {
      this.active.set(n - 1);
      event.preventDefault();
    }
  }
}
