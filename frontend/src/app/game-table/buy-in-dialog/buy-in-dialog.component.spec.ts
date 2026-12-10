import { ComponentFixture, TestBed } from '@angular/core/testing';
import { NEVER, of, throwError } from 'rxjs';

import { Game } from '../../model/game';
import { TableService } from '../../services/table.service';
import { WalletService } from '../../services/wallet.service';
import { BuyInDialogComponent, BuyInTable } from './buy-in-dialog.component';

describe('BuyInDialogComponent', () => {
  let fixture: ComponentFixture<BuyInDialogComponent>;
  let dialog: BuyInDialogComponent;
  let joinTable: jest.Mock;
  let balance: number | null;

  const table: BuyInTable = { id: 't1', name: 'Addis', smallBlind: 25, bigBlind: 50 };

  const open = (seat: number | null = null, at: BuyInTable = table) => {
    fixture = TestBed.createComponent(BuyInDialogComponent);
    dialog = fixture.componentInstance;
    fixture.componentRef.setInput('table', at);
    fixture.componentRef.setInput('seat', seat);
    fixture.detectChanges();
  };

  // The sheet is moved to the end of the page, so it is looked for there.
  const el = (cy: string) => document.body.querySelector(`[data-cy="${cy}"]`) as HTMLElement;

  beforeEach(async () => {
    joinTable = jest.fn();
    balance = null;
    await TestBed.configureTestingModule({
      imports: [BuyInDialogComponent],
      providers: [
        { provide: TableService, useValue: { joinTable } },
        {
          provide: WalletService,
          useValue: {
            balance: () => balance,
            refresh: jest.fn(),
            // As the real wallet: only a real-money table is capped by the balance.
            maxBuyIn: (tableMax: number, realMoney = false) =>
              (!realMoney || balance === null ? tableMax : Math.min(tableMax, balance)),
          },
        },
      ],
    }).compileComponents();
  });

  it('is the Buy-In sheet: the game and its stakes, the balance, and what it costs', () => {
    open(3);
    expect(el('buyin-modal').querySelector('.bi-title')!.textContent).toContain('Buy-In');
    expect(el('buyin-game').textContent).toContain("NL Hold'em 25/50");
    // No balance behind the account yet: none is made up.
    expect(el('buyin-balance').textContent!.trim()).toBe('—');
    expect(el('buyin-charge').textContent).toContain('5,000');
  });

  it('runs from 40 to 100 big blinds, opening at the most allowed', () => {
    open();
    expect(dialog.bb()).toBe(100);
    expect(dialog.chips()).toBe(5000);
    expect(dialog.minChips()).toBe(2000);
    expect(dialog.maxChips()).toBe(5000);
    expect((el('buyin-input') as HTMLInputElement).value).toBe('5000');
  });

  it('keeps the amount between 40 and 100 big blinds, in whole big blinds', () => {
    open();
    dialog.setBb(10);
    expect(dialog.bb()).toBe(40);
    dialog.setBb('250');
    expect(dialog.bb()).toBe(100);
    dialog.setBb(63);
    expect(dialog.chips()).toBe(3150);

    dialog.setChips(2345);
    expect(dialog.chips()).toBe(2350);
  });

  it('takes its amount from the quick amounts on the sheet', () => {
    open();
    el('buyin-preset-60BB').click();
    expect(dialog.chips()).toBe(3000);
    el('buyin-preset-Min').click();
    expect(dialog.chips()).toBe(2000);
    el('buyin-preset-Max').click();
    expect(dialog.chips()).toBe(5000);
  });

  it('caps a real-money buy-in at what the wallet covers', () => {
    balance = 3000;
    open(null, { ...table, moneyMode: 'REAL' });
    expect(dialog.maxBb()).toBe(60);
    expect(dialog.bb()).toBe(60);
    fixture.detectChanges();
    expect(el('buyin-balance').textContent).toContain('3,000 birr');
    expect(el('buyin-charge').textContent).toContain('3,000 birr');
    expect((el('buyin-preset-80BB') as HTMLButtonElement).disabled).toBe(true);
    expect((el('buyin-preset-60BB') as HTMLButtonElement).disabled).toBe(false);
  });

  it('never caps free chips by the wallet, and says they cost nothing', () => {
    balance = 3000;
    open(null, { ...table, moneyMode: 'PLAY' });
    expect(dialog.maxBb()).toBe(100);
    fixture.detectChanges();
    expect(el('buyin-balance').textContent!.trim()).toBe('Free chips');
    expect(el('buyin-charge').textContent).toContain('Nothing');
  });

  it('uses the table\'s own buy-in range when it has one', () => {
    open(null, { ...table, minBuyIn: 1000, maxBuyIn: 2500 });
    expect(dialog.minChips()).toBe(1000);
    expect(dialog.maxChips()).toBe(2500);
    expect(dialog.bb()).toBe(50);
  });

  it('takes the seat with the amount chosen, and hands back what the server answered', () => {
    const seated = new Game();
    seated.viewerPlayerId = 'me';
    joinTable.mockReturnValue(of(seated));
    open(3);
    const joined = jest.fn();
    dialog.joined.subscribe(joined);

    dialog.setBb(60);
    fixture.detectChanges();
    expect(el('buyin-accept-btn').textContent).toContain('Buy-In And Accept');
    el('buyin-accept-btn').click();

    expect(joinTable).toHaveBeenCalledWith('t1', { startingChips: 3000, seatPosition: 3 });
    expect(joined).toHaveBeenCalledWith(seated);
  });

  it('when the seat was taken first, says so and asks for whichever seat is free next', () => {
    joinTable.mockReturnValue(
      throwError(() => ({ status: 409, error: { message: 'Seat 4 has just been taken. Pick another seat.' } })));
    open(3);
    const taken = jest.fn();
    dialog.seatTaken.subscribe(taken);

    dialog.confirm();
    fixture.detectChanges();

    expect(taken).toHaveBeenCalled();
    expect(dialog.requestedSeat()).toBeNull();
    expect(el('buyin-error').textContent).toContain('taken');
    expect(dialog.busy()).toBe(false);
  });

  it('cannot be dismissed while the seat is being taken', () => {
    joinTable.mockReturnValue(NEVER);
    open();
    const closed = jest.fn();
    dialog.closed.subscribe(closed);

    dialog.confirm();
    dialog.close();
    expect(closed).not.toHaveBeenCalled();
    expect(dialog.busy()).toBe(true);
  });

  it('closes on the cross, on Escape and on a click outside the sheet', () => {
    open();
    const closed = jest.fn();
    dialog.closed.subscribe(closed);

    el('buyin-close-btn').click();
    el('buyin-modal').dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    el('buyin-modal').click();
    (document.body.querySelector('.bi-panel') as HTMLElement).click();

    expect(closed).toHaveBeenCalledTimes(3);
  });
});
