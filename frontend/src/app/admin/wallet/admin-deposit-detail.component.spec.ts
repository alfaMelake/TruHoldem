import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';

import { AdminDepositDetailComponent } from './admin-deposit-detail.component';
import { AdminWalletService } from '../../services/admin-wallet.service';
import { AdminDepositDetail } from '../../model/admin-wallet';

function detail(status: 'PENDING' | 'APPROVED', version = 3): AdminDepositDetail {
  return {
    deposit: {
      id: 'd1', reference: 'DEP-ABCD1234', userId: 'u1', username: 'abebe', method: 'TELEBIRR', amount: 25050,
      providerReference: 'TX-9981', status, createdAt: '2026-12-09T08:00:00Z', decidedBy: status === 'APPROVED' ? 'boss' : null,
      decidedAt: null, evidenceCount: 0, referenceSeenElsewhere: false,
    },
    payerName: 'Abebe K', payerAccount: '+251911234567', playerNote: null, decisionNote: null, internalNote: null,
    ledgerTransactionId: null, reversalTransactionId: null, version, evidence: [], sameReference: [], events: [],
    wallet: { userId: 'u1', username: 'abebe', active: true, available: 0, held: 0, pendingDeposits: 25050, atTables: 0,
      approvedDeposits: 0, paidWithdrawals: 0 },
  };
}

describe('AdminDepositDetailComponent', () => {
  let fixture: ComponentFixture<AdminDepositDetailComponent>;
  let api: { deposit: jest.Mock; approveDeposit: jest.Mock; rejectDeposit: jest.Mock; reverseDeposit: jest.Mock;
    noteDeposit: jest.Mock; evidence: jest.Mock };

  beforeEach(async () => {
    api = {
      deposit: jest.fn(() => of(detail('PENDING'))),
      approveDeposit: jest.fn(() => of(detail('APPROVED', 4))),
      rejectDeposit: jest.fn(),
      reverseDeposit: jest.fn(),
      noteDeposit: jest.fn(),
      evidence: jest.fn(),
    };
    await TestBed.configureTestingModule({
      imports: [AdminDepositDetailComponent],
      providers: [provideRouter([]), { provide: AdminWalletService, useValue: api },
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: convertToParamMap({ id: 'd1' }) } } }],
    }).compileComponents();
    fixture = TestBed.createComponent(AdminDepositDetailComponent);
    fixture.detectChanges();
  });

  afterEach(() => fixture.destroy());

  const el = (cy: string): HTMLElement | null => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`);

  it('tells the administrator to find the payment on the statement before approving', () => {
    const text = (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(text).toContain('Check the Telebirr statement');
    expect(text).toContain('250.50');
    expect(text).toContain('TX-9981');
  });

  it('approves only with what was checked, sending the version seen', async () => {
    el('admin-deposit-approve')!.click();
    fixture.detectChanges();
    await fixture.whenStable();
    const confirm = el('admin-decision-confirm') as HTMLButtonElement;
    expect(confirm.disabled).toBe(true);

    const internal = el('admin-decision-internal') as HTMLTextAreaElement;
    internal.value = 'Seen on the statement at 14:05';
    internal.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(confirm.disabled).toBe(false);
    confirm.click();
    fixture.detectChanges();

    expect(api.approveDeposit).toHaveBeenCalledWith('d1',
      { note: null, internalNote: 'Seen on the statement at 14:05', expectedVersion: 3 });
    expect(el('admin-deposit-status')?.textContent).toContain('APPROVED');
    expect(el('admin-deposit-reverse')).not.toBeNull();
    expect(el('admin-decision')).toBeNull();
  });

  it('keeps the dialog open with the server’s reason when it refuses', async () => {
    api.approveDeposit.mockReturnValue(throwError(() => ({ error: { message: 'Deposit DEP-ABCD1234 changed since you opened it' } })));
    el('admin-deposit-approve')!.click();
    fixture.detectChanges();
    await fixture.whenStable();
    const internal = el('admin-decision-internal') as HTMLTextAreaElement;
    internal.value = 'Checked';
    internal.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    (el('admin-decision-confirm') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(el('admin-decision-error')?.textContent).toContain('changed since you opened it');
    expect(el('admin-deposit-status')?.textContent).toContain('PENDING');
  });
});
