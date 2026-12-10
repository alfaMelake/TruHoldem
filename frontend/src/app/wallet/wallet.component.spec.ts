import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { signal } from '@angular/core';
import { of, throwError } from 'rxjs';

import { WalletComponent } from './wallet.component';
import { WalletService } from '../services/wallet.service';
import { DepositRequest, WalletMethods, WalletSummary } from '../model/wallet';

describe('Wallet page', () => {
  let wallet: Record<string, jest.Mock | unknown>;
  const summary = signal<WalletSummary | null>({
    currency: 'ETB', available: 125_050, held: 20_000, pendingDeposits: 50_000, atTables: 40_000,
    pendingDepositCount: 1, openWithdrawalCount: 1,
  });
  const methods: WalletMethods = {
    deposit: [{ method: 'TELEBIRR', label: 'Telebirr', account: '+251911000000', accountName: 'TruHoldem', min: 100, max: 0 }],
    withdrawal: [{ method: 'TELEBIRR', label: 'Telebirr', min: 100, max: 0 }, { method: 'CBE', label: 'Commercial Bank of Ethiopia', min: 100, max: 0 }],
    depositPendingLimit: 3,
    withdrawalPendingLimit: 1,
  };
  const pending: DepositRequest = {
    id: 'd1', reference: 'DEP-AAAA2222', method: 'TELEBIRR', amount: 50_000, providerReference: 'TB123', payerName: null,
    payerAccount: '+251912345678', note: null, status: 'PENDING', decisionNote: null, createdAt: '2026-12-09T10:00:00Z',
    decidedAt: null, evidenceCount: 0, events: [],
  };

  const one = (fixture: ComponentFixture<unknown>, cy: string) =>
    (fixture.nativeElement as HTMLElement).querySelector<HTMLElement>(`[data-cy="${cy}"]`);
  const text = (node: Element | null) => node?.textContent?.replace(/\s+/g, ' ').trim() ?? '';

  beforeEach(() => {
    wallet = {
      summary,
      changes: signal(0),
      refresh: jest.fn(),
      methods: jest.fn().mockReturnValue(of(methods)),
      deposits: jest.fn().mockReturnValue(of([pending])),
      withdrawals: jest.fn().mockReturnValue(of([])),
      history: jest.fn().mockReturnValue(of({ items: [], page: 0, size: 20, total: 0 })),
      createDeposit: jest.fn().mockReturnValue(of({ ...pending, id: 'd2', reference: 'DEP-BBBB3333' })),
      attachEvidence: jest.fn().mockReturnValue(of(pending)),
      cancelDeposit: jest.fn().mockReturnValue(of({ ...pending, status: 'CANCELLED' })),
      createWithdrawal: jest.fn().mockReturnValue(of({ id: 'w1', reference: 'WDR-CCCC4444', amount: 30_000 })),
      cancelWithdrawal: jest.fn(),
    };
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: WalletService, useValue: wallet }],
    });
  });

  function page(): ComponentFixture<WalletComponent> {
    const fixture = TestBed.createComponent(WalletComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('shows the money in its states, every figure the server\'s, in birr', () => {
    const fixture = page();
    expect(text(one(fixture, 'wallet-available'))).toContain('1,250.50');
    expect(text(one(fixture, 'wallet-at-tables'))).toContain('400.00');
    expect(text(one(fixture, 'wallet-held'))).toContain('200.00');
    expect(text(one(fixture, 'wallet-pending'))).toContain('500.00');
    expect(wallet['refresh']).toHaveBeenCalled();
  });

  it('says where to pay, and sends a deposit request with the details and a key', () => {
    const fixture = page();
    expect(text(one(fixture, 'wallet-pay-to'))).toContain('+251911000000');
    const component = fixture.componentInstance;
    component.depositAmount = '250.50';
    component.depositReference = 'TB999';
    component.depositPayerAccount = '0912345678';
    component.submitDeposit();
    fixture.detectChanges();

    expect(wallet['createDeposit']).toHaveBeenCalledWith(
      expect.objectContaining({ method: 'TELEBIRR', amount: '250.50', providerReference: 'TB999', payerAccount: '0912345678' }),
      expect.any(String));
    expect(text(one(fixture, 'wallet-deposit-done'))).toContain('DEP-BBBB3333');
    expect(text(one(fixture, 'wallet-deposit-done'))).toContain('once we have checked the payment');
  });

  it('shows the server\'s reason when a request is refused', () => {
    (wallet['createDeposit'] as jest.Mock).mockReturnValue(throwError(() => ({ status: 409 })));
    const fixture = page();
    fixture.componentInstance.submitDeposit();
    fixture.detectChanges();
    expect(one(fixture, 'wallet-deposit-error')).not.toBeNull();
  });

  it('says when deposits are not open', () => {
    (wallet['methods'] as jest.Mock).mockReturnValue(of({ ...methods, deposit: [] }));
    const fixture = page();
    expect(text(one(fixture, 'wallet-no-deposit-methods'))).toBe('Deposits are not open yet.');
  });

  it('lists the player\'s requests, and lets a waiting one be cancelled', () => {
    jest.spyOn(window, 'confirm').mockReturnValue(true);
    const fixture = page();
    expect(text(one(fixture, 'wallet-deposit-row'))).toContain('DEP-AAAA2222');
    expect(text(one(fixture, 'wallet-deposit-row'))).toContain('Waiting for review');
    one(fixture, 'wallet-deposit-cancel')!.click();
    expect(wallet['cancelDeposit']).toHaveBeenCalledWith('d1');
  });

  it('asks before a withdrawal sets money aside, and sends it with a key', () => {
    const confirm = jest.spyOn(window, 'confirm').mockReturnValue(true);
    const fixture = page();
    const component = fixture.componentInstance;
    component.select('withdraw');
    fixture.detectChanges();
    component.withdrawalAmount = '300';
    component.withdrawalPayeeName = 'Pat Player';
    component.withdrawalPayeeAccount = '0912345678';
    component.submitWithdrawal();
    fixture.detectChanges();

    expect(confirm).toHaveBeenCalled();
    expect(wallet['createWithdrawal']).toHaveBeenCalledWith(
      expect.objectContaining({ method: 'TELEBIRR', amount: '300', payeeName: 'Pat Player' }), expect.any(String));
    expect(text(one(fixture, 'wallet-withdraw-done'))).toContain('300.00 birr is set aside');
  });
});
