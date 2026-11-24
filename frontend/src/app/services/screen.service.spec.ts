import { TestBed } from '@angular/core/testing';

import { PHONE_QUERY, ScreenService } from './screen.service';

describe('ScreenService', () => {
  const real = window.matchMedia;
  let changed: ((event: { matches: boolean }) => void) | undefined;

  const screenIs = (phone: boolean) => {
    window.matchMedia = jest.fn().mockImplementation((query: string) => ({
      matches: phone && query === PHONE_QUERY,
      addEventListener: (_: string, listener: typeof changed) => (changed = listener),
    }));
  };

  afterEach(() => {
    window.matchMedia = real;
    changed = undefined;
  });

  it('knows a phone from anything wider', () => {
    screenIs(true);
    expect(TestBed.inject(ScreenService).phone()).toBe(true);

    TestBed.resetTestingModule();
    screenIs(false);
    expect(TestBed.inject(ScreenService).phone()).toBe(false);
  });

  it('follows a window made narrower or wider', () => {
    screenIs(false);
    const screen = TestBed.inject(ScreenService);

    changed!({ matches: true });
    expect(screen.phone()).toBe(true);

    changed!({ matches: false });
    expect(screen.phone()).toBe(false);
  });
});
