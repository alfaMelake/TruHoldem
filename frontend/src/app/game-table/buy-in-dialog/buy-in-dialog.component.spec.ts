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

  const open = (seat: number | null = null, heading?: string) => {
    fixture = TestBed.createComponent(BuyInDialogComponent);
    dialog = fixture.componentInstance;
    fixture.componentRef.setInput('table', table);
    fixture.componentRef.setInput('seat', seat);
    if (heading) fixture.componentRef.setInput('heading', heading);
    fixture.detectChanges();
  };

  const el = (cy: string) => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`) as HTMLElement;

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
            maxBuyIn: (tableMax: number) => (balance === null ? tableMax : Math.min(tableMax, balance)),
          },
        },
      ],
    }).compileComponents();
  });

  it('names the table and its stakes, and the seat', () => {
    open(3);
    expect(el('buyin-table').textContent).toContain('Addis');
    expect(el('buyin-table').textContent).toContain('25/50');
    expect(el('buyin-seat').textContent).toContain('Seat 4');

    open(null, 'Quick Join');
    expect(el('buyin-seat').textContent).toContain('First free seat');
    expect(fixture.nativeElement.querySelector('.modal-title').textContent).toContain('Quick Join');
  });

  it('offers 40, 60 and 80 BB and Max, and opens at the most allowed', () => {
    open();
    expect(dialog.presets().map(p => p.label)).toEqual(['40 BB', '60 BB', '80 BB', 'Max']);
    expect(dialog.bb()).toBe(100);
    expect(dialog.chips()).toBe(5000);
  });

  it('keeps the amount between 40 and 100 big blinds', () => {
    open();
    dialog.setBb(10);
    expect(dialog.bb()).toBe(40);
    dialog.setBb('250');
    expect(dialog.bb()).toBe(100);
    dialog.setBb(63);
    expect(dialog.chips()).toBe(3150);
  });

  it('caps the buy-in at what a balance covers, once there is one', () => {
    balance = 3000;
    open();
    expect(dialog.maxBb()).toBe(60);
    expect(dialog.bb()).toBe(60);
  });

  it('takes the seat with the amount chosen, and hands back what the server answered', () => {
    const seated = new Game();
    seated.viewerPlayerId = 'me';
    joinTable.mockReturnValue(of(seated));
    open(3);
    const joined = jest.fn();
    dialog.joined.subscribe(joined);

    dialog.setBb(60);
    el('buyin-join-btn').click();

    expect(joinTable).toHaveBeenCalledWith('t1', { startingChips: 3000, seatPosition: 3 });
    expect(joined).toHaveBeenCalledWith(seated);
  });

  it('when the seat was taken first, says so and offers whichever seat is free', () => {
    joinTable.mockReturnValue(
      throwError(() => ({ status: 409, error: { message: 'Seat 4 has just been taken. Pick another seat.' } })));
    open(3);
    const taken = jest.fn();
    dialog.seatTaken.subscribe(taken);

    dialog.confirm();
    fixture.detectChanges();

    expect(taken).toHaveBeenCalled();
    expect(dialog.requestedSeat()).toBeNull();
    expect(el('buyin-seat').textContent).toContain('First free seat');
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

  it('closes on Cancel, on Escape and on a click outside the panel', () => {
    open();
    const closed = jest.fn();
    dialog.closed.subscribe(closed);

    el('buyin-cancel-btn').click();
    el('buyin-modal').dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    el('buyin-modal').click();
    (fixture.nativeElement.querySelector('.modal-panel') as HTMLElement).click();

    expect(closed).toHaveBeenCalledTimes(3);
  });
});
