import { ComponentFixture, TestBed } from '@angular/core/testing';

import { AdminBarChartComponent, ChartPoint, ChartSeries, barPath, niceStep, tickLabel } from './admin-bar-chart.component';
import { addDays, bpPercent, change, messageOf, shortDay } from './admin-format';
import { AdminRangeComponent } from './admin-range.component';

describe('AdminBarChartComponent', () => {
  let fixture: ComponentFixture<AdminBarChartComponent>;

  function render(series: ChartSeries[], points: ChartPoint[]): HTMLElement {
    fixture = TestBed.createComponent(AdminBarChartComponent);
    fixture.componentRef.setInput('title', 'Rake a day');
    fixture.componentRef.setInput('series', series);
    fixture.componentRef.setInput('points', points);
    fixture.componentRef.setInput('format', (v: number) => `${v.toFixed(2)} birr`);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  afterEach(() => fixture?.destroy());

  it('draws one bar a day with a value, none for a day without', () => {
    const el = render([{ name: 'Rake', slot: 1 }], [
      { day: '2026-12-07', values: [12] }, { day: '2026-12-08', values: [0] }, { day: '2026-12-09', values: [30] },
    ]);
    expect(el.querySelectorAll('path.bar').length).toBe(2);
    expect(el.querySelector('.legend')).toBeNull();
    expect(el.querySelector('.empty')).toBeNull();
  });

  it('names two series in a legend, side by side on one axis', () => {
    const el = render([{ name: 'Bought in', slot: 1 }, { name: 'Cashed out', slot: 2 }], [
      { day: '2026-12-08', values: [100, 40] }, { day: '2026-12-09', values: [50, 80] },
    ]);
    expect(el.querySelector('.legend')?.textContent).toContain('Bought in');
    expect(el.querySelector('.legend')?.textContent).toContain('Cashed out');
    expect(el.querySelectorAll('path.bar[data-slot="2"]').length).toBe(2);
  });

  it('shows a day’s values on hover, and every value in the table view', () => {
    const el = render([{ name: 'Rake', slot: 1 }], [{ day: '2026-12-08', values: [5] }, { day: '2026-12-09', values: [7.5] }]);
    const hits = el.querySelectorAll('rect.hit');
    hits[1].dispatchEvent(new Event('pointerenter'));
    fixture.detectChanges();
    expect(el.querySelector('.tooltip')?.textContent).toContain('7.50 birr');
    expect(el.querySelector('.tooltip')?.textContent).toContain('9 Dec');
    const cells = Array.from(el.querySelectorAll('.table-view td')).map(td => td.textContent?.trim());
    expect(cells).toEqual(['5.00 birr', '7.50 birr']);
  });

  it('moves through the days with the keyboard', () => {
    const el = render([{ name: 'Hands', slot: 1 }], [{ day: '2026-12-08', values: [5] }, { day: '2026-12-09', values: [7] }]);
    const svg = el.querySelector('svg')!;
    svg.dispatchEvent(new Event('focus'));
    fixture.detectChanges();
    expect(fixture.componentInstance.active()).toBe(1);
    svg.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowLeft' }));
    expect(fixture.componentInstance.active()).toBe(0);
  });

  it('says so when the range has nothing', () => {
    const el = render([{ name: 'Rake', slot: 1 }], [{ day: '2026-12-09', values: [0] }]);
    expect(el.querySelector('.empty')?.textContent).toContain('Nothing in this range');
  });

  it('steps its axis cleanly and labels it compactly from 10,000', () => {
    expect(niceStep(23)).toBe(50);
    expect(niceStep(0.3)).toBeCloseTo(0.5);
    expect(niceStep(0)).toBe(1);
    expect(tickLabel(2500)).toBe('2,500');
    expect(tickLabel(25000)).toBe('25K');
    expect(tickLabel(1_500_000)).toBe('1.5M');
  });

  it('rounds a bar’s data end and keeps its base square', () => {
    const d = barPath(10, 20, 12, 50);
    expect(d.startsWith('M10,70V24')).toBe(true);
    expect(d.endsWith('V70Z')).toBe(true);
    expect(barPath(10, 20, 12, 0)).toBe('');
  });
});

describe('admin formatting', () => {
  it('moves calendar days across months and years', () => {
    expect(addDays('2026-12-31', 1)).toBe('2027-01-01');
    expect(addDays('2026-03-01', -1)).toBe('2026-02-28');
    expect(addDays('', 3)).toBe('');
    expect(shortDay('2026-12-09')).toBe('9 Dec');
  });

  it('writes basis points and changes as people read them', () => {
    expect(bpPercent(700)).toBe('7%');
    expect(bpPercent(725)).toBe('7.25%');
    expect(change(150, 100)).toBeCloseTo(0.5);
    expect(change(5, 0)).toBeNull();
  });

  it('prefers the server’s field errors, then its message, then the fallback', () => {
    expect(messageOf({ error: { fieldErrors: [{ message: 'Give a reason' }] } }, 'x')).toBe('Give a reason');
    expect(messageOf({ error: { message: 'Table changed' } }, 'x')).toBe('Table changed');
    expect(messageOf(null, 'Fallback')).toBe('Fallback');
  });
});

describe('AdminRangeComponent', () => {
  it('turns a preset into a range ending on the server’s today', () => {
    const fixture = TestBed.createComponent(AdminRangeComponent);
    fixture.componentRef.setInput('from', '2026-11-10');
    fixture.componentRef.setInput('to', '2026-12-09');
    fixture.componentRef.setInput('today', '2026-12-09');
    fixture.detectChanges();
    const emitted: { from: string; to: string }[] = [];
    fixture.componentInstance.changed.subscribe(r => emitted.push(r));

    expect(fixture.componentInstance.presetOn()).toBe(29);
    (fixture.nativeElement.querySelector('[data-cy="admin-range-6"]') as HTMLButtonElement).click();
    expect(emitted).toEqual([{ from: '2026-12-03', to: '2026-12-09' }]);
    fixture.destroy();
  });
});
