import { TestBed, fakeAsync, tick, discardPeriodicTasks } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Observable, Subject } from 'rxjs';

import { TournamentStore } from './tournament.store';
import { WebSocketService } from '../services/websocket.service';
import { TournamentMessage } from '../model/tournament';
import { detail, me, summary } from '../tournament/testing/tournament-fixtures';

describe('TournamentStore', () => {
  let store: TournamentStore;
  let http: HttpTestingController;
  let updates: Subject<TournamentMessage>;
  let ws: { tournamentUpdates$: Subject<TournamentMessage>; subscribeToTournament: jest.Mock; unsubscribeFromTournament: jest.Mock };

  const API = '/api/v1/tournaments';

  beforeEach(() => {
    updates = new Subject<TournamentMessage>();
    ws = {
      tournamentUpdates$: updates,
      subscribeToTournament: jest.fn(),
      unsubscribeFromTournament: jest.fn(),
    };
    TestBed.configureTestingModule({
      providers: [
        TournamentStore,
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: WebSocketService, useValue: ws },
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
});
