import { BehaviorSubject } from 'rxjs';
import { MyTournamentStatus, TournamentDetail, TournamentMessage, TournamentSummary } from '../../model/tournament';

/**
 * A stand-in for TournamentStore: its selectors are subjects a test can push values
 * through, and its actions are mocks a test can check were called.
 */
export class FakeTournamentStore {
  readonly tournaments$ = new BehaviorSubject<TournamentSummary[]>([]);
  readonly openTournaments$ = new BehaviorSubject<TournamentSummary[]>([]);
  readonly runningTournaments$ = new BehaviorSubject<TournamentSummary[]>([]);
  readonly finishedTournaments$ = new BehaviorSubject<TournamentSummary[]>([]);
  readonly detail$ = new BehaviorSubject<TournamentDetail | null>(null);
  readonly me$ = new BehaviorSubject<MyTournamentStatus | null>(null);
  readonly receivedAt$ = new BehaviorSubject<number>(Date.now());
  readonly isLoading$ = new BehaviorSubject<boolean>(false);
  readonly busy$ = new BehaviorSubject<boolean>(false);
  readonly error$ = new BehaviorSubject<string | null>(null);
  readonly lastEvent$ = new BehaviorSubject<TournamentMessage | null>(null);
  readonly lastNotice$ = new BehaviorSubject<TournamentMessage | null>(null);

  readonly loadTournaments = jest.fn();
  readonly followLobby = jest.fn();
  readonly loadTournament = jest.fn();
  readonly follow = jest.fn();
  readonly stopFollowing = jest.fn();
  readonly clearError = jest.fn();
  readonly register = jest.fn();
  readonly unregister = jest.fn();
  readonly reenter = jest.fn();
  readonly joinWaitlist = jest.fn();
  readonly leaveWaitlist = jest.fn();
  readonly update = jest.fn();
  readonly start = jest.fn();
  readonly pause = jest.fn();
  readonly resume = jest.fn();
  readonly cancel = jest.fn();
  readonly rebuy = jest.fn();
  readonly addOn = jest.fn();
}
