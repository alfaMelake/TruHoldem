import { ComponentFixture, TestBed } from '@angular/core/testing';

import { BRAND } from '../brand';
import { LoadingScreenComponent } from './loading-screen.component';

describe('LoadingScreenComponent', () => {
  let now = 1000;

  beforeEach(() => {
    now = 1000;
    jest.spyOn(performance, 'now').mockImplementation(() => now);
  });
  afterEach(() => jest.restoreAllMocks());

  const open = (reached = 0): ComponentFixture<LoadingScreenComponent> => {
    const fixture = TestBed.createComponent(LoadingScreenComponent);
    fixture.componentRef.setInput('reached', reached);
    fixture.detectChanges();
    return fixture;
  };
  const el = (fixture: ComponentFixture<LoadingScreenComponent>) => fixture.nativeElement as HTMLElement;

  /** How far the line has been sent, of 1. */
  const sent = (fixture: ComponentFixture<LoadingScreenComponent>) =>
    Number(el(fixture).querySelector<HTMLElement>('.mark')!.style.getPropertyValue('--load'));

  /** Nothing is drawn here, so how far the line has been seen to get is said for it. */
  const seenAt = (fixture: ComponentFixture<LoadingScreenComponent>, at: number) =>
    jest.spyOn(fixture.componentInstance as unknown as { seen(): number }, 'seen').mockReturnValue(at);

  it('is the logo, and says what it is waiting for to anyone who cannot see it', () => {
    const fixture = TestBed.createComponent(LoadingScreenComponent);
    fixture.componentRef.setInput('label', 'Opening your tables…');
    fixture.detectChanges();

    expect(el(fixture).getAttribute('role')).toBe('status');
    expect(el(fixture).textContent!.trim()).toBe('Opening your tables…');
    const layers = Array.from(el(fixture).querySelectorAll('img'));
    expect(layers.map((layer) => layer.className)).toEqual(['words', 'line is-waiting', 'line is-done']);
    for (const layer of layers) {
      expect(layer.getAttribute('src')).toBe(BRAND.logo.src);
      // A sharp screen has the larger file, whatever size it is drawn at.
      expect(layer.getAttribute('srcset')).toBe(`${BRAND.logo.src} 1x, ${BRAND.logo.src2x} 2x`);
      // The words beside it are its name.
      expect(layer.getAttribute('alt')).toBe('');
    }
  });

  it('sends the line on as more is done, and never all the way while there is a wait', () => {
    const fixture = open(0);
    const start = sent(fixture);
    fixture.componentRef.setInput('reached', 0.55);
    fixture.detectChanges();
    const later = sent(fixture);
    fixture.componentRef.setInput('reached', 1);
    fixture.detectChanges();

    expect(start).toBeGreaterThan(0);
    expect(later).toBeGreaterThan(start);
    expect(sent(fixture)).toBeGreaterThan(later);
    expect(sent(fixture)).toBeLessThan(1);
  });

  it("carries on from another screen's line, which goes out of sight at once", () => {
    const first = open(0);
    seenAt(first, 0.62);
    const second = open(0);

    expect(sent(second)).toBe(0.62);
    first.destroy();
    expect(el(first).classList).toContain('is-over');
    expect(el(second).classList).not.toContain('is-over');
  });

  it('carries on just the same from one that went a moment before', () => {
    const first = open(0);
    seenAt(first, 0.62);
    first.destroy();
    expect(el(first).classList).not.toContain('is-over');

    now += 100;
    const second = open(0);
    expect(sent(second)).toBe(0.62);
    expect(el(first).classList).toContain('is-over');
  });

  it('does not begin to fade until the line has been drawn all the way', async () => {
    const frames = async (n: number) => {
      for (let i = 0; i < n; i++) await new Promise((drawn) => requestAnimationFrame(drawn));
    };
    const fixture = open(0);
    const line = el(fixture).querySelector('.is-done')!;
    let drawn = (): void => undefined;
    line.getAnimations = () => [{ finished: new Promise((done) => (drawn = () => done({} as Animation))) }] as Animation[];

    fixture.destroy();
    await frames(4);
    expect(el(fixture).style.animationPlayState).toBe('paused');

    drawn();
    await frames(4);
    expect(el(fixture).style.animationPlayState).toBe('running');
  });

  it('starts again for another wait', () => {
    const first = open(0);
    const start = sent(first);
    seenAt(first, 0.9);
    first.destroy();

    now += 5000;
    expect(sent(open(0))).toBe(start);
  });
});
