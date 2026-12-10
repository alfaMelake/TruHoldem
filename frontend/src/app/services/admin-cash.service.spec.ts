import { TestBed } from '@angular/core/testing';
import { HttpHeaders, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { AdminCashService, DownloadedFile } from './admin-cash.service';
import { environment } from '../../environments/environment';

describe('AdminCashService', () => {
  const API = `${environment.apiUrl}/v1/admin/cash`;
  let service: AdminCashService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(AdminCashService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('asks for the overview of a range, or of the server’s default range', () => {
    service.overview('2026-12-01', '2026-12-09').subscribe();
    const ranged = http.expectOne(r => r.url === `${API}/overview`);
    expect(ranged.request.params.get('from')).toBe('2026-12-01');
    expect(ranged.request.params.get('to')).toBe('2026-12-09');
    ranged.flush({});

    service.overview().subscribe();
    const plain = http.expectOne(r => r.url === `${API}/overview`);
    expect(plain.request.params.keys()).toEqual([]);
    plain.flush({});
  });

  it('opens a table with what the form gave, leaving the defaults to the server', () => {
    service.createTable({ name: 'Addis 1', smallBlind: 5, bigBlind: 10, maxSeats: 6, minBuyInBb: null, maxBuyInBb: null }).subscribe();
    const req = http.expectOne(`${API}/tables`);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ name: 'Addis 1', smallBlind: 5, bigBlind: 10, maxSeats: 6, minBuyInBb: null, maxBuyInBb: null });
    req.flush({});
  });

  it('switches one thing about a table, with the reason, leaving the other as it is', () => {
    service.setAvailability('t1', { active: false }, 'maintenance').subscribe();
    const req = http.expectOne(`${API}/tables/t1/availability`);
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual({ active: false, acceptingPlayers: null, reason: 'maintenance' });
    req.flush({});
  });

  it('sends each player action with its reason', () => {
    service.removeFromTable('u1', 't1', 'abuse').subscribe();
    const remove = http.expectOne(`${API}/players/u1/tables/t1/remove`);
    expect(remove.request.method).toBe('POST');
    expect(remove.request.body).toEqual({ reason: 'abuse' });
    remove.flush(null);

    service.restrict('u1', '2026-12-10T00:00:00.000Z', 'cooling off').subscribe();
    const restrict = http.expectOne(`${API}/players/u1/restriction`);
    expect(restrict.request.method).toBe('PUT');
    expect(restrict.request.body).toEqual({ until: '2026-12-10T00:00:00.000Z', reason: 'cooling off' });
    restrict.flush({});

    service.signOutEverywhere('u1', 'stolen').subscribe();
    const out = http.expectOne(`${API}/players/u1/sign-out`);
    expect(out.request.body).toEqual({ reason: 'stolen' });
    out.flush(null);
  });

  it('searches players only when there is something to search for', () => {
    service.players('  ', 20).subscribe();
    const all = http.expectOne(r => r.url === `${API}/players`);
    expect(all.request.params.has('q')).toBe(false);
    expect(all.request.params.get('limit')).toBe('20');
    all.flush([]);

    service.players(' abe ').subscribe();
    const named = http.expectOne(r => r.url === `${API}/players`);
    expect(named.request.params.get('q')).toBe('abe');
    named.flush([]);
  });

  it('downloads a CSV with the name the server gave it', () => {
    let file: DownloadedFile | undefined;
    service.revenueCsv('2026-12-01', '2026-12-09').subscribe(f => (file = f));
    const req = http.expectOne(r => r.url === `${API}/revenue/csv`);
    expect(req.request.responseType).toBe('blob');
    req.flush(new Blob(['group,key\n']), {
      headers: new HttpHeaders({ 'Content-Disposition': 'attachment; filename="rake-2026-12-01-to-2026-12-09.csv"' }),
    });
    expect(file?.fileName).toBe('rake-2026-12-01-to-2026-12-09.csv');
  });

  it('asks for a report by period', () => {
    service.report('week', '2026-11-01', '2026-11-30').subscribe();
    const req = http.expectOne(r => r.url === `${API}/reports`);
    expect(req.request.params.get('period')).toBe('week');
    expect(req.request.params.get('from')).toBe('2026-11-01');
    req.flush({});
  });

  it('changes and ends rake rules with their reasons', () => {
    const rule = { percent: '7', capChips: 20, minPotChips: 0, noFlopNoDrop: true, enabled: true, reason: 'launch' };
    service.changeGlobalRake('NLHE', rule).subscribe();
    const global = http.expectOne(`${API}/rake/global/NLHE`);
    expect(global.request.method).toBe('PUT');
    expect(global.request.body).toEqual(rule);
    global.flush({});

    service.clearTableRake('t1', 'back to normal').subscribe();
    const clear = http.expectOne(`${API}/tables/t1/rake`);
    expect(clear.request.method).toBe('DELETE');
    expect(clear.request.body).toEqual({ reason: 'back to normal' });
    clear.flush(null);
  });

  it('reads a hand’s actions', () => {
    service.handActions('t1', 42).subscribe();
    http.expectOne(`${API}/tables/t1/hands/42/actions`).flush([]);
  });
});
