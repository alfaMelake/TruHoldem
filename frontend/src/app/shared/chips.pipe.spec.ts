import { TestBed } from '@angular/core/testing';

import { ChipsPipe } from './chips.pipe';

describe('ChipsPipe', () => {
  let pipe: ChipsPipe;

  beforeEach(() => {
    pipe = TestBed.runInInjectionContext(() => new ChipsPipe());
  });

  it('prints chips as the number pipe does when no big blind is given', () => {
    expect(pipe.transform(12500)).toBe('12,500');
    expect(pipe.transform(0)).toBe('0');
  });

  it('leaves the thousands unseparated when asked', () => {
    expect(pipe.transform(155817, 0, false)).toBe('155817');
    expect(pipe.transform(1250000, 0, false)).toBe('1250000');
    expect(pipe.transform(0, 0, false)).toBe('0');
    expect(pipe.transform(1000, 20, false)).toBe('50 BB');
    expect(pipe.transform(null, 0, false)).toBeNull();
  });

  it('counts in big blinds, to one place', () => {
    expect(pipe.transform(1000, 20)).toBe('50 BB');
    expect(pipe.transform(1250, 20)).toBe('62.5 BB');
    expect(pipe.transform(15, 20)).toBe('0.8 BB');
  });

  it('prints nothing for no amount', () => {
    expect(pipe.transform(null, 20)).toBeNull();
    expect(pipe.transform(undefined)).toBeNull();
  });
});
