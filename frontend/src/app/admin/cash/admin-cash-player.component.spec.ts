import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { AdminCashPlayerComponent } from './admin-cash-player.component';
import { AdminCashService } from '../../services/admin-cash.service';
import { CashPlayerDetail } from '../../model/admin-cash';

const DETAIL: CashPlayerDetail = {
  player: { userId: 'u1', username: 'abebe', active: true, cashBlockedUntil: null, cashBlockReason: null, tablesNow: 1,
    atTables: 960, sessions: 4, realBoughtIn: 4000, realCashedOut: 4600, net: 600, hands: 310, rakeAttributed: 42,
    lastPlayedAt: '2026-12-09T10:00:00Z' },
  wallet: { userId: 'u1', username: 'abebe', active: true, available: 250000, held: 0, pendingDeposits: 0, atTables: 96000,
    approvedDeposits: 500000, paidWithdrawals: 0 },
  seats: [{ tableId: 't1', tableName: 'Addis 5/10', moneyMode: 'REAL', seat: 2, stack: 960, pendingTopUp: 0, inHand: true,
    away: false, leaving: false }],
  sessions: [],
  recentHands: [],
};

describe('AdminCashPlayerComponent', () => {
  let fixture: ComponentFixture<AdminCashPlayerComponent>;
  let api: { player: jest.Mock; removeFromTable: jest.Mock; restrict: jest.Mock; signOutEverywhere: jest.Mock };

  beforeEach(async () => {
    api = {
      player: jest.fn(() => of(DETAIL)),
      removeFromTable: jest.fn(() => of(undefined)),
      restrict: jest.fn(() => of(DETAIL.player)),
      signOutEverywhere: jest.fn(() => of(undefined)),
    };
    await TestBed.configureTestingModule({
      imports: [AdminCashPlayerComponent],
      providers: [provideRouter([]), { provide: AdminCashService, useValue: api },
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: convertToParamMap({ id: 'u1' }) } } }],
    }).compileComponents();
    fixture = TestBed.createComponent(AdminCashPlayerComponent);
    fixture.detectChanges();
  });

  afterEach(() => fixture.destroy());

  const el = (cy: string): HTMLElement | null => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`);
  async function confirmWith(reason: string, value?: string): Promise<void> {
    await fixture.whenStable();
    if (value !== undefined) {
      const number = el('admin-confirm-value') as HTMLInputElement;
      number.value = value;
      number.dispatchEvent(new Event('input'));
    }
    const box = el('admin-confirm-reason') as HTMLTextAreaElement;
    box.value = reason;
    box.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    (el('admin-confirm-btn') as HTMLButtonElement).click();
    fixture.detectChanges();
  }

  it('shows the player’s wallet in birr and their cash games in chips', () => {
    const text = (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(text).toContain('2,500.00');
    expect(text).toContain('+600');
    expect(el('admin-player-seat')?.textContent).toContain('in a hand');
  });

  it('removes them from a table, as leaving does, with a reason', async () => {
    el('admin-player-remove')!.click();
    fixture.detectChanges();
    expect(el('admin-confirm')?.textContent).toContain('an all-in hand plays on');
    await confirmWith('Abusive chat');
    expect(api.removeFromTable).toHaveBeenCalledWith('u1', 't1', 'Abusive chat');
    expect(api.player).toHaveBeenCalledTimes(2);
  });

  it('keeps them from cash tables for the days given', async () => {
    const before = Date.now();
    el('admin-player-restrict')!.click();
    fixture.detectChanges();
    await confirmWith('Cooling off', '3');
    const [userId, until, reason] = api.restrict.mock.calls[0];
    expect(userId).toBe('u1');
    expect(reason).toBe('Cooling off');
    const days = (Date.parse(until) - before) / 86_400_000;
    expect(days).toBeGreaterThan(2.99);
    expect(days).toBeLessThan(3.01);
  });

  it('signs them out everywhere with a reason', async () => {
    el('admin-player-signout')!.click();
    fixture.detectChanges();
    await confirmWith('Account reported stolen');
    expect(api.signOutEverywhere).toHaveBeenCalledWith('u1', 'Account reported stolen');
  });
});
