import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { AdminCashLiveComponent, LIVE_REFRESH_MS } from './admin-cash-live.component';
import { AdminCashService } from '../../services/admin-cash.service';
import { LiveTable } from '../../model/admin-cash';

const TABLE: LiveTable = {
  id: 't1', name: 'Addis 5/10', moneyMode: 'REAL', status: 'RUNNING', phase: 'FLOP', handNumber: 12, pot: 340, currentBet: 40,
  toAct: 'abebe', turnEndsAt: null, handStartedAt: '2026-12-09T10:00:00Z', handSeconds: 75, runCount: 1, smallBlind: 5, bigBlind: 10,
  seats: [
    { seat: 0, playerId: 'p1', userId: 'u1', name: 'abebe', stack: 960, pendingTopUp: 0, bet: 0, folded: false, allIn: false,
      sittingOut: false, away: false, leaving: false, toAct: true },
    { seat: 1, playerId: 'p2', userId: 'u2', name: 'sara', stack: 1200, pendingTopUp: 100, bet: 40, folded: false, allIn: false,
      sittingOut: false, away: false, leaving: false, toAct: false },
  ],
};

describe('AdminCashLiveComponent', () => {
  let fixture: ComponentFixture<AdminCashLiveComponent>;
  let live: jest.Mock;

  beforeEach(async () => {
    jest.useFakeTimers();
    live = jest.fn(() => of([TABLE]));
    await TestBed.configureTestingModule({
      imports: [AdminCashLiveComponent],
      providers: [provideRouter([]), { provide: AdminCashService, useValue: { live } }],
    }).compileComponents();
    fixture = TestBed.createComponent(AdminCashLiveComponent);
    fixture.detectChanges();
  });

  afterEach(() => {
    fixture.destroy();
    jest.useRealTimers();
  });

  it('shows each table’s hand as it stands: street, pot, whose turn, hand time', () => {
    const text = (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(text).toContain('Addis 5/10');
    expect(text).toContain('Flop');
    expect(text).toContain('340');
    expect(text).toContain('1m 15s');
    const seats = fixture.nativeElement.querySelectorAll('[data-cy="admin-live-seat"]');
    expect(seats.length).toBe(2);
    expect(seats[0].classList).toContain('to-act');
    expect(seats[1].textContent).toContain('+100');
  });

  it('asks again every few seconds while open, and stops when closed', () => {
    expect(live).toHaveBeenCalledTimes(1);
    jest.advanceTimersByTime(LIVE_REFRESH_MS);
    expect(live).toHaveBeenCalledTimes(2);
    fixture.destroy();
    jest.advanceTimersByTime(LIVE_REFRESH_MS * 3);
    expect(live).toHaveBeenCalledTimes(2);
  });
});
