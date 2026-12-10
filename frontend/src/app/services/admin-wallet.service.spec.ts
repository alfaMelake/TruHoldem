import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { AdminWalletService } from './admin-wallet.service';
import { environment } from '../../environments/environment';

describe('AdminWalletService', () => {
  const API = `${environment.apiUrl}/v1/admin/wallet`;
  let service: AdminWalletService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(AdminWalletService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('searches deposits by every status asked for, leaving out what is not set', () => {
    service.deposits({ status: ['PENDING', 'APPROVED'], method: null, q: 'abe', page: 2, size: 50 }).subscribe();
    const req = http.expectOne(r => r.url === `${API}/deposits`);
    expect(req.request.params.getAll('status')).toEqual(['PENDING', 'APPROVED']);
    expect(req.request.params.get('q')).toBe('abe');
    expect(req.request.params.get('page')).toBe('2');
    expect(req.request.params.has('method')).toBe(false);
    req.flush({ items: [], page: 2, size: 50, total: 0 });
  });

  it('approves with what was checked and the version seen', () => {
    service.approveDeposit('d1', { note: null, internalNote: 'On the statement', expectedVersion: 3 }).subscribe();
    const req = http.expectOne(`${API}/deposits/d1/approve`);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ note: null, internalNote: 'On the statement', expectedVersion: 3 });
    req.flush({});
  });

  it('reverses with a reason and the version seen', () => {
    service.reverseDeposit('d1', 'chargeback', 4).subscribe();
    const req = http.expectOne(`${API}/deposits/d1/reverse`);
    expect(req.request.body).toEqual({ reason: 'chargeback', expectedVersion: 4 });
    req.flush({});
  });

  it('fetches a player’s file as it was sent', () => {
    service.evidence('d1', 'e1').subscribe();
    const req = http.expectOne(`${API}/deposits/d1/evidence/e1`);
    expect(req.request.responseType).toBe('blob');
    req.flush(new Blob(['x']));
  });

  it('moves a withdrawal on step by step, and records it paid with its reference', () => {
    service.decideWithdrawal('w1', 'processing', { expectedVersion: 2 }).subscribe();
    http.expectOne(`${API}/withdrawals/w1/processing`).flush({});

    service.completeWithdrawal('w1', { paymentReference: 'TX123', expectedVersion: 3 }).subscribe();
    const done = http.expectOne(`${API}/withdrawals/w1/complete`);
    expect(done.request.body).toEqual({ paymentReference: 'TX123', expectedVersion: 3 });
    done.flush({});
  });

  it('sends an adjustment with its key, so a repeat is made once', () => {
    service.adjust({ userId: 'u1', direction: 'CREDIT', amount: '150.50', reason: 'refund', clientKey: 'k-1' }).subscribe();
    const req = http.expectOne(`${API}/adjustments`);
    expect(req.request.body).toEqual({ userId: 'u1', direction: 'CREDIT', amount: '150.50', reason: 'refund', clientKey: 'k-1' });
    req.flush({});
  });

  it('searches the ledger by kinds and ids', () => {
    service.ledger({ userId: 'u1', kind: ['BUY_IN', 'CASH_OUT'], hand: 7 }).subscribe();
    const req = http.expectOne(r => r.url === `${API}/ledger`);
    expect(req.request.params.getAll('kind')).toEqual(['BUY_IN', 'CASH_OUT']);
    expect(req.request.params.get('userId')).toBe('u1');
    expect(req.request.params.get('hand')).toBe('7');
    req.flush({ items: [], page: 0, size: 50, total: 0 });
  });

  it('changes a setting with the value as written and a reason', () => {
    service.changeSetting('wallet.deposit.min', '150', 'fewer tiny deposits').subscribe();
    const req = http.expectOne(`${API}/settings/wallet.deposit.min`);
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual({ value: '150', reason: 'fewer tiny deposits' });
    req.flush({ key: 'wallet.deposit.min', value: '15000' });
  });

  it('runs a reconciliation on demand', () => {
    service.runReconciliation().subscribe();
    const req = http.expectOne(`${API}/reconciliation/run`);
    expect(req.request.method).toBe('POST');
    req.flush({});
  });
});
