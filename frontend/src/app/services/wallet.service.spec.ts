import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { BehaviorSubject, Subject } from 'rxjs';

import { WalletService, newRequestKey } from './wallet.service';
import { AuthService } from './auth.service';
import { WebSocketService } from './websocket.service';
import { WalletSummary, formatBirr, wholeChips } from '../model/wallet';
import { environment } from '../../environments/environment';

describe('WalletService', () => {
  const API = `${environment.apiUrl}/v1/wallet`;
  let http: HttpTestingController;
  let user: BehaviorSubject<unknown>;
  let connected: Subject<boolean>;
  let onWalletMessage: ((body: string) => void) | null;

  const summary = (available: number): WalletSummary => ({
    currency: 'ETB', available, held: 0, pendingDeposits: 0, atTables: 0, pendingDepositCount: 0, openWithdrawalCount: 0,
  });

  function create(): WalletService {
    const service = TestBed.inject(WalletService);
    return service;
  }

  beforeEach(() => {
    user = new BehaviorSubject<unknown>(null);
    connected = new Subject<boolean>();
    onWalletMessage = null;
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: { currentUser$: user.asObservable() } },
        {
          provide: WebSocketService,
          useValue: {
            connectionStatus$: connected.asObservable(),
            subscribeToDestination: jest.fn((destination: string, handler: (body: string) => void) => {
              if (destination === '/user/queue/wallet') onWalletMessage = handler;
              return { unsubscribe: jest.fn() };
            }),
          },
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('shows nothing while nobody is signed in, and reads the balance once somebody is', () => {
    const wallet = create();
    expect(wallet.balanceUnavailable()).toBe(true);
    expect(wallet.balance()).toBeNull();
    http.expectNone(API);

    user.next({ username: 'pat', roles: ['USER'] });
    http.expectOne(API).flush(summary(150_050));

    expect(wallet.balanceUnavailable()).toBe(false);
    expect(wallet.available()).toBe(150_050);
    expect(wallet.balance()).toBe(1500);

    user.next(null);
    expect(wallet.summary()).toBeNull();
  });

  it('caps a buy-in by the wallet only at a real-money table', () => {
    const wallet = create();
    user.next({ username: 'pat', roles: ['USER'] });
    http.expectOne(API).flush(summary(30_000));

    expect(wallet.maxBuyIn(1000, true)).toBe(300);
    expect(wallet.maxBuyIn(200, true)).toBe(200);
    expect(wallet.maxBuyIn(1000, false)).toBe(1000);
    expect(wallet.maxBuyIn(1000)).toBe(1000);
  });

  it('reads the balance again when the server says the wallet changed', async () => {
    const wallet = create();
    user.next({ username: 'pat', roles: ['USER'] });
    http.expectOne(API).flush(summary(0));
    await Promise.resolve();

    connected.next(true);
    expect(onWalletMessage).not.toBeNull();
    const before = wallet.changes();
    onWalletMessage!('{"type":"DEPOSIT_APPROVED"}');
    http.expectOne(API).flush(summary(50_000));

    expect(wallet.available()).toBe(50_000);
    expect(wallet.changes()).toBe(before + 1);
  });

  it('sends each request with its own key, so a repeat is done once by the server', () => {
    const wallet = create();
    user.next({ username: 'pat', roles: ['USER'] });
    http.expectOne(API).flush(summary(0));

    wallet.createDeposit({ method: 'TELEBIRR', amount: '100', providerReference: 'TB1', payerAccount: '0911' }, 'key-1')
      .subscribe();
    const request = http.expectOne(`${API}/deposits`);
    expect(request.request.method).toBe('POST');
    expect(request.request.headers.get('Idempotency-Key')).toBe('key-1');
    expect(request.request.body.amount).toBe('100');
    request.flush({ id: 'd1', reference: 'DEP-1' });
    http.expectOne(API).flush(summary(0));

    expect(newRequestKey()).not.toBe(newRequestKey());
  });

  it('writes santim as birr, and counts the whole chips they buy', () => {
    expect(formatBirr(1_234_550)).toBe('12,345.50');
    expect(formatBirr(7)).toBe('0.07');
    expect(formatBirr(-2000)).toBe('-20.00');
    expect(formatBirr(null)).toBe('—');
    expect(wholeChips(15_050)).toBe(150);
    expect(wholeChips(99)).toBe(0);
  });
});
