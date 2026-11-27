import { TestBed, fakeAsync, tick, discardPeriodicTasks } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Observable, Subject } from 'rxjs';

import { TournamentStore } from './tournament.store';
import { WebSocketService } from '../services/websocket.service';
import { ErrorHandlerService } from '../services/error-handler.service';
import { TournamentMessage } from '../model/tournament';
import { detail, me, summary } from '../tournament/testing/tournament-fixtures';

describe('TournamentStore', () => {
  let store: TournamentStore;
  let http: HttpTestingController;
  let updates: Subject<TournamentMessage>;
  let notices: Subject<TournamentMessage>;
  let ws: {
    tournamentUpdates$: Subject<TournamentMessage>;
    tournamentNotices$: Subject<TournamentMessage>;
    subscribeToTournament: jest.Mock;
    unsubscribeFromTournament: jest.Mock;
  };

  const API = '/api/v1/tournaments';

  beforeEach(() => {
    updates = new Subject<TournamentMessage>();
    notices = new Subject<TournamentMessage>();
    ws = {
      tournamentUpdates$: updates,
      tournamentNotices$: notices,
      subscribeToTournament: jest.fn(),
      unsubscribeFromTournament: jest.fn(),
    };
    TestBed.configureTestingModule({
      providers: [
        TournamentStore,
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: WebSocketService, useValue: ws },
        { provide: ErrorHandlerService, useValue: { addInfo: jest.fn(), addSuccess: jest.fn(), addWarning: jest.fn() } },
      ],
    });
    store = TestBed.inject(TournamentStore);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  const value = <T>(selector: (s: TournamentStore) => Observable<T>): T => {
    let result!: T;
    selector(store).subscribe(v => (result = v)).unsubscribe();
    return result;
  };

  const flushRead = (id = 'tournament-1', d = detail(), m = me()) => {
    http.expectOne(`${API}/${id}`).flush(d);
    http.expectOne(`${API}/${id}/me`).flush(m);
  };

  it('splits the list into open, in progress and finished', () => {
    store.loadTournaments();
    http.expectOne(r => r.url === API).flush([
      summary({ id: 'a', status: 'REGISTERING' }),
      summary({ id: 'b', status: 'LATE_REGISTRATION', lateRegistrationOpen: true }),
      summary({ id: 'c', status: 'RUNNING' }),
      summary({ id: 'd', status: 'ON_BREAK' }),
      summary({ id: 'e', status: 'COMPLETED' }),
    ]);

    expect(value(s => s.openTournaments$).map(t => t.id)).toEqual(['a', 'b']);
    expect(value(s => s.runningTournaments$).map(t => t.id)).toEqual(['c', 'd']);
    expect(value(s => s.finishedTournaments$).map(t => t.id)).toEqual(['e']);
  });

  it('loads a tournament together with the viewer\'s place in it', () => {
    store.loadTournament('tournament-1');
    flushRead('tournament-1', detail({ name: 'Monday Cup' }), me({ registered: true }));

    expect(value(s => s.detail$)?.name).toBe('Monday Cup');
    expect(value(s => s.me$)?.registered).toBe(true);
    expect(value(s => s.receivedAt$)).toBeGreaterThan(0);
  });

  it('sends an action and reads the tournament back', () => {
    store.register('tournament-1');
    const req = http.expectOne(`${API}/tournament-1/register`);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({});
    req.flush(detail());
    flushRead('tournament-1', detail(), me({ registered: true, status: 'REGISTERED' }));

    expect(value(s => s.me$)?.status).toBe('REGISTERED');
    expect(value(s => s.busy$)).toBe(false);
  });

  it('shows the server\'s reason when an action is refused', () => {
    store.start('tournament-1');
    http.expectOne(`${API}/tournament-1/start`)
      .flush({ message: 'Only the tournament\'s organiser can do that' }, { status: 403, statusText: 'Forbidden' });

    expect(value(s => s.error$)).toBe('Only the tournament\'s organiser can do that');
    expect(value(s => s.busy$)).toBe(false);
  });

  it('unregisters with a DELETE on your own registration', () => {
    store.unregister('tournament-1');
    const req = http.expectOne(`${API}/tournament-1/register`);
    expect(req.request.method).toBe('DELETE');
    req.flush(null);
    flushRead();
  });

  it('follows the tournament feed and re-reads on its events', fakeAsync(() => {
    store.follow('tournament-1');
    expect(ws.subscribeToTournament).toHaveBeenCalledWith('tournament-1');

    updates.next({ type: 'PLAYER_ELIMINATED', tournamentId: 'tournament-1', data: {} });
    updates.next({ type: 'LEVEL_UP', tournamentId: 'other', data: {} });
    tick(300);
    flushRead();
    expect(value(s => s.lastEvent$)?.type).toBe('PLAYER_ELIMINATED');

    store.stopFollowing();
    expect(ws.unsubscribeFromTournament).toHaveBeenCalledWith('tournament-1');
    // The poll lives as long as the store does.
    store.ngOnDestroy();
    discardPeriodicTasks();
  }));

  it('never steps back to an older state than it holds', () => {
    store.loadTournament('tournament-1');
    flushRead('tournament-1', detail({ stateVersion: 12, playersRemaining: 7 }), me());
    // A reply that left the server before event 12 was applied, answered after it.
    store.loadTournament('tournament-1');
    flushRead('tournament-1', detail({ stateVersion: 9, playersRemaining: 9 }), me());

    expect(value(s => s.detail$)?.playersRemaining).toBe(7);
    expect(value(s => s.detail$)?.stateVersion).toBe(12);
  });

  it('re-reads once per new event, ignoring one it has already seen', fakeAsync(() => {
    store.follow('tournament-1');
    updates.next({ type: 'PLAYER_BUSTED', tournamentId: 'tournament-1', data: {}, sequence: 5 });
    tick(300);
    flushRead();
    // The same event again (a reconnect replays it) and an older one: nothing to read.
    updates.next({ type: 'PLAYER_BUSTED', tournamentId: 'tournament-1', data: {}, sequence: 5 });
    updates.next({ type: 'LEVEL_UP', tournamentId: 'tournament-1', data: {}, sequence: 3 });
    tick(300);
    http.expectNone(`${API}/tournament-1`);

    store.ngOnDestroy();
    discardPeriodicTasks();
  }));

  it('reads the tournament straight away when the player is moved, keeping the notice', fakeAsync(() => {
    store.follow('tournament-1');
    notices.next({ type: 'MOVED', tournamentId: 'tournament-1', data: { toTableNumber: 3 } });
    flushRead('tournament-1', detail(), me({ registered: true, tableNumber: 3 }));

    expect(value(s => s.lastNotice$)?.type).toBe('MOVED');
    expect(value(s => s.me$)?.tableNumber).toBe(3);
    store.ngOnDestroy();
    discardPeriodicTasks();
  }));

  it('re-enters, joins and leaves the waiting list as the signed-in player', () => {
    const sent = (url: string, method: string) => {
      const req = http.expectOne(url);
      expect(req.request.method).toBe(method);
      req.flush(method === 'DELETE' ? null : detail());
      flushRead();
    };
    store.reenter('tournament-1');
    sent(`${API}/tournament-1/reenter`, 'POST');
    store.joinWaitlist('tournament-1');
    sent(`${API}/tournament-1/waitlist`, 'POST');
    store.leaveWaitlist('tournament-1');
    sent(`${API}/tournament-1/waitlist`, 'DELETE');
  });

  it('cancels with the reason given', () => {
    store.cancel('tournament-1', 'Not enough players');
    const req = http.expectOne(`${API}/tournament-1/cancel`);
    expect(req.request.body).toEqual({ reason: 'Not enough players' });
    req.flush(detail({ status: 'CANCELLED' }));
    flushRead();
  });
});
