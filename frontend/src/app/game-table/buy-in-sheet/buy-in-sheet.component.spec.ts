import { ComponentFixture, TestBed } from '@angular/core/testing';

import { BuyInSheetComponent } from './buy-in-sheet.component';

describe('BuyInSheetComponent', () => {
  let fixture: ComponentFixture<BuyInSheetComponent>;
  let sheet: BuyInSheetComponent;
  let changed: jest.Mock;
  let accepted: jest.Mock;
  let closed: jest.Mock;

  /** A table at 25/50: 2,000 to 5,000 chips, in big blinds, unless told otherwise. */
  const open = (inputs: Record<string, unknown> = {}) => {
    fixture = TestBed.createComponent(BuyInSheetComponent);
    sheet = fixture.componentInstance;
    const all: Record<string, unknown> = {
      smallBlind: 25, bigBlind: 50, min: 2000, max: 5000, step: 50, amount: 5000, ...inputs,
    };
    for (const [name, value] of Object.entries(all)) fixture.componentRef.setInput(name, value);
    changed = jest.fn();
    accepted = jest.fn();
    closed = jest.fn();
    sheet.amountChange.subscribe(changed);
    sheet.accept.subscribe(accepted);
    sheet.closed.subscribe(closed);
    fixture.detectChanges();
  };

  // The sheet is moved to the end of the page, so it is looked for there.
  const el = (cy: string) => document.body.querySelector(`[data-cy="${cy}"]`) as HTMLElement;
  const all = (selector: string) => Array.from(document.body.querySelectorAll(selector)) as HTMLElement[];
  const text = (selector: string) => all(selector).map(e => e.textContent!.replace(/\s+/g, ' ').trim());

  beforeEach(async () => {
    await TestBed.configureTestingModule({ imports: [BuyInSheetComponent] }).compileComponents();
  });

  it('has the reference sheet\'s items, in order, under their names', () => {
    open();
    expect(text('.bi-title')).toEqual(['Buy-In']);
    expect(el('buyin-close-btn').getAttribute('aria-label')).toBe('Close');
    expect(text('.bi-fact dt')).toEqual(['Game type:', 'Available balance:', 'You will be charged:']);
    expect(text('.bi-fact dd')).toEqual(["NL Hold'em 25/50", '—', '5,000']);
    expect(all('.bi-fact')[0].querySelector('.bi-chip')).toBeTruthy();
    expect(all('.bi-fact')[1].querySelector('svg')).toBeNull();
    expect(all('.bi-fact')[2].querySelector('.bi-card')).toBeTruthy();
    expect((el('buyin-input') as HTMLInputElement).value).toBe('5000');
    expect(el('buyin-auto-btn').textContent!.replace(/\s+/g, ' ').trim()).toBe('Auto Buy-In And Auto Rebuy');
    expect(all('.bi-stop').length).toBe(7);
    expect(text('.bi-mark')).toEqual(['2,000', '3,000', '4,000', '5,000']);
    expect(text('.bi-preset')).toEqual(['Min', '60BB', '80BB', 'Max']);
    expect(el('buyin-accept-btn').textContent!.trim()).toBe('Buy-In And Accept');
    // Nothing under it: the reference's note is left off.
    expect(el('buyin-modal').textContent).not.toContain('Please note');
  });

  it('covers the whole page, put at its end above the header and footer', () => {
    open();
    expect(el('buyin-modal').parentElement).toBe(document.body);
    fixture.destroy();
    expect(el('buyin-modal')).toBeNull();
  });

  it('shows no dollar sign anywhere', () => {
    open({ balance: 7500 });
    expect(el('buyin-modal').textContent).not.toContain('$');
    expect(el('buyin-balance').textContent).toContain('7,500');
  });

  it('marks the slider up to the amount, and no further', () => {
    open({ amount: 3500 });
    expect(sheet.fill()).toBeCloseTo(0.5);
    expect(all('.bi-stop').map(s => s.classList.contains('is-on'))).toEqual([true, true, true, true, false, false, false]);
  });

  it('takes the quick amounts, and fades those out of reach', () => {
    open({ max: 3500 });
    el('buyin-preset-Min').click();
    el('buyin-preset-60BB').click();
    el('buyin-preset-Max').click();
    expect(changed.mock.calls.map(c => c[0])).toEqual([2000, 3000, 3500]);

    expect((el('buyin-preset-80BB') as HTMLButtonElement).disabled).toBe(true);
    el('buyin-preset-80BB').click();
    expect(changed).toHaveBeenCalledTimes(3);
  });

  it('holds the slider to the range and onto the step', () => {
    open();
    const slider = el('buyin-slider') as HTMLInputElement;
    slider.value = '3020';
    slider.dispatchEvent(new Event('input'));
    expect(changed).toHaveBeenLastCalledWith(3000);
  });

  it('takes a typed amount as it stands once it is in range, and holds the rest on leaving the box', () => {
    open();
    const box = el('buyin-input') as HTMLInputElement;

    box.value = '3';
    box.dispatchEvent(new Event('input'));
    expect(changed).not.toHaveBeenCalled();

    box.value = '3,500';
    box.dispatchEvent(new Event('input'));
    expect(changed).toHaveBeenLastCalledWith(3500);

    box.value = '90000';
    box.dispatchEvent(new Event('change'));
    expect(changed).toHaveBeenLastCalledWith(5000);
    expect(box.value).toBe('5000');

    box.value = 'abc';
    box.dispatchEvent(new Event('change'));
    expect(changed).toHaveBeenLastCalledWith(5000);
  });

  it('keeps Auto Buy-In And Auto Rebuy on the sheet, doing nothing yet', () => {
    open();
    el('buyin-auto-btn').click();
    expect(changed).not.toHaveBeenCalled();
    expect(accepted).not.toHaveBeenCalled();
    expect(closed).not.toHaveBeenCalled();
  });

  it('accepts, and closes on the cross and on Escape', () => {
    open();
    el('buyin-accept-btn').click();
    expect(accepted).toHaveBeenCalledTimes(1);

    el('buyin-close-btn').click();
    el('buyin-modal').dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(closed).toHaveBeenCalledTimes(2);
  });

  it('holds everything while busy', () => {
    open({ busy: true });
    expect((el('buyin-accept-btn') as HTMLButtonElement).disabled).toBe(true);
    sheet.confirm();
    sheet.close();
    sheet.pick(3000);
    expect(accepted).not.toHaveBeenCalled();
    expect(closed).not.toHaveBeenCalled();
    expect(changed).not.toHaveBeenCalled();
  });

  it('offers nothing it cannot cover', () => {
    open({ max: 1000, amount: 2000 });
    expect(sheet.affordable()).toBe(false);
    expect((el('buyin-accept-btn') as HTMLButtonElement).disabled).toBe(true);
    expect(all('.bi-preset').every(b => (b as HTMLButtonElement).disabled)).toBe(true);
    expect(all('.bi-mark').length).toBe(0);
  });

  it('says what the owner needs said, and what went wrong', () => {
    open({ cy: 'topup', notice: 'The chips join your stack when this hand ends.', error: 'Could not add chips.' });
    expect(el('topup-notice').textContent).toContain('when this hand ends');
    expect(el('topup-error').getAttribute('role')).toBe('alert');
    expect(el('topup-error').textContent).toContain('Could not add chips.');
  });
});
