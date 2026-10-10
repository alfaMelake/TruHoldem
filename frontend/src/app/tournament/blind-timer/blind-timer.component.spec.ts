import { ComponentFixture, TestBed } from '@angular/core/testing';
import { BlindTimerComponent } from './blind-timer.component';
import { blindLevel } from '../testing/tournament-fixtures';

describe('BlindTimerComponent', () => {
  let fixture: ComponentFixture<BlindTimerComponent>;
  let component: BlindTimerComponent;

  const el = (cy: string): HTMLElement | null =>
    fixture.nativeElement.querySelector(`[data-cy="${cy}"]`);

  beforeEach(async () => {
    await TestBed.configureTestingModule({ imports: [BlindTimerComponent] }).compileComponents();
    fixture = TestBed.createComponent(BlindTimerComponent);
    component = fixture.componentInstance;
    fixture.componentRef.setInput('currentBlinds', blindLevel(3, { smallBlind: 50, bigBlind: 100, ante: 10 }));
    fixture.componentRef.setInput('nextBlinds', blindLevel(4, { smallBlind: 75, bigBlind: 150 }));
    fixture.componentRef.setInput('secondsLeft', 330);
    fixture.componentRef.setInput('totalSeconds', 900);
    fixture.detectChanges();
  });

  it('shows the level, blinds and ante', () => {
    expect(el('level-badge')?.textContent).toContain('Level 3');
    expect(el('current-blinds')?.textContent).toContain('50/100');
    expect(el('ante')?.textContent).toContain('10');
  });

  it('shows what comes next', () => {
    expect(el('next-blinds')?.textContent).toContain('75/150');
  });

  it('formats the time left as mm:ss', () => {
    expect(el('time-remaining')?.textContent?.trim()).toBe('05:30');
  });

  it('warns in the last minute and turns critical in the last 15 seconds', () => {
    fixture.componentRef.setInput('secondsLeft', 45);
    fixture.detectChanges();
    expect(component.isWarning()).toBe(true);
    expect(component.isCritical()).toBe(false);

    fixture.componentRef.setInput('secondsLeft', 10);
    fixture.detectChanges();
    expect(component.isCritical()).toBe(true);
    expect(el('blind-timer')?.classList).toContain('critical');
  });

  it('empties the ring as the level runs down', () => {
    fixture.componentRef.setInput('secondsLeft', 900);
    expect(component.dashOffset()).toBeCloseTo(0);
    fixture.componentRef.setInput('secondsLeft', 450);
    expect(component.dashOffset()).toBeCloseTo(component.circumference / 2);
    fixture.componentRef.setInput('secondsLeft', 0);
    expect(component.dashOffset()).toBeCloseTo(component.circumference);
  });

  it('counts a break down instead of a level, without warnings', () => {
    fixture.componentRef.setInput('onBreak', true);
    fixture.componentRef.setInput('secondsLeft', 10);
    fixture.detectChanges();
    expect(el('level-badge')?.textContent).toContain('Break');
    expect(component.isCritical()).toBe(false);
    expect(component.timerLabel()).toBe('break left');
  });

  it('says when the clock is paused', () => {
    fixture.componentRef.setInput('paused', true);
    fixture.detectChanges();
    expect(component.timerLabel()).toBe('paused');
    expect(component.isWarning()).toBe(false);
  });
});
