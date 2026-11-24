import { ComponentFixture, TestBed } from '@angular/core/testing';

import { BetSliderComponent } from './bet-slider.component';

describe('BetSliderComponent', () => {
  let fixture: ComponentFixture<BetSliderComponent>;
  let bets: number[];

  const host = () => fixture.nativeElement as HTMLElement;

  beforeEach(() => {
    fixture = TestBed.createComponent(BetSliderComponent);
    fixture.componentRef.setInput('min', 40);
    fixture.componentRef.setInput('max', 2015);
    fixture.componentRef.setInput('step', 20);
    fixture.componentRef.setInput('value', 40);
    bets = [];
    fixture.componentInstance.changed.subscribe((amount) => bets.push(amount));
    fixture.detectChanges();
    // 100px of track, from 100 down to 200.
    const track = host().querySelector('.track')!;
    track.getBoundingClientRect = () => ({ top: 100, bottom: 200, height: 100 }) as DOMRect;
  });

  /** A finger on it, at a height on screen. */
  const point = (type: string, y: number) => {
    const event = new Event(type) as Event & { clientY: number; pointerId: number };
    event.clientY = y;
    event.pointerId = 1;
    host().dispatchEvent(event);
  };
  const hold = () => {
    host().setPointerCapture = () => undefined;
    host().hasPointerCapture = () => true;
  };
  const press = (key: string) => host().dispatchEvent(new KeyboardEvent('keydown', { key }));

  it('has the least at the bottom and the whole stack at the top', () => {
    point('pointerdown', 200);
    point('pointerdown', 100);
    // Past either end is that end.
    point('pointerdown', 400);
    point('pointerdown', 0);
    expect(bets).toEqual([40, 2015, 40, 2015]);
  });

  it('goes up in steps between them', () => {
    point('pointerdown', 150);
    expect(bets).toEqual([1020]);
  });

  it('follows the finger for as long as it is held, and not after', () => {
    point('pointermove', 150);
    expect(bets).toEqual([]);

    hold();
    point('pointerdown', 190);
    point('pointermove', 100);
    expect(bets).toEqual([240, 2015]);
  });

  it('draws the knob where the amount is', () => {
    const knob = host().querySelector<HTMLElement>('.knob')!;
    expect(knob.style.bottom).toBe('0%');

    fixture.componentRef.setInput('value', 2015);
    fixture.detectChanges();
    expect(knob.style.bottom).toBe('100%');
    expect(host().getAttribute('aria-valuenow')).toBe('2015');
  });

  it('stays at the bottom when there is only one amount to bet', () => {
    fixture.componentRef.setInput('min', 300);
    fixture.componentRef.setInput('max', 300);
    fixture.componentRef.setInput('value', 300);
    fixture.detectChanges();

    expect(fixture.componentInstance.percent()).toBe(0);
    point('pointerdown', 150);
    expect(bets).toEqual([300]);
  });

  it('answers to the keyboard, as a slider does', () => {
    fixture.componentRef.setInput('value', 100);
    fixture.detectChanges();

    for (const key of ['ArrowUp', 'ArrowDown', 'Home', 'End']) press(key);
    expect(bets).toEqual([120, 80, 40, 2015]);

    press('Tab');
    expect(bets.length).toBe(4);
  });
});
