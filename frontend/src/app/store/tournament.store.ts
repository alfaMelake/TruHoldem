import { Injectable, inject } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { ComponentStore } from '@ngrx/component-store';
import { tapResponse } from '@ngrx/operators';
import { EMPTY, Observable, forkJoin, merge, timer } from 'rxjs';
import { catchError, debounceTime, exhaustMap, filter, switchMap, takeUntil, tap } from 'rxjs/operators';

import {
  MyTournamentStatus,
  TournamentDetail,
  TournamentMessage,
  TournamentSummary,
  isInProgress,
  isOver,
} from '../model/tournament';
import { TournamentService } from '../services/tournament.service';
import { WebSocketService } from '../services/websocket.service';

/** How often an open tournament is re-read when no live event has prompted it. */
const POLL_MS = 10_000;

export interface TournamentStoreState {
  tournaments: TournamentSummary[];
  detail: TournamentDetail | null;
  me: MyTournamentStatus | null;
  /** When `detail` arrived, which its "seconds left" figures count down from. */
  receivedAt: number;
  isLoading: boolean;
  /** An action (register, start, rebuy...) is on its way to the server. */
  busy: boolean;
  error: string | null;
  lastEvent: TournamentMessage | null;
}

const initialState: TournamentStoreState = {
  tournaments: [],
  detail: null,
  me: null,
  receivedAt: 0,
  isLoading: false,
  busy: false,
  error: null,
  lastEvent: null,
};

/**
 * One tournament page's view of the tournament (or of the tournament list).
 *
 * The server is the only source of truth: every action is sent, and the tournament is
 * then read back rather than patched locally. Live events over the socket trigger that
 * re-read straight away; a slow poll covers a socket that is down.
 */
@Injectable()
export class TournamentStore extends ComponentStore<TournamentStoreState> {
  private readonly api = inject(TournamentService);
  private readonly ws = inject(WebSocketService);

  /** The feed this store asked the socket for, so it only ever stops its own. */
  private followed: string | 'lobby' | null = null;

  constructor() {
    super(initialState);
  }

  // ---------------------------------------------------------------- selectors --

  readonly tournaments$ = this.select(s => s.tournaments);
  readonly detail$ = this.select(s => s.detail);
  readonly me$ = this.select(s => s.me);
  readonly receivedAt$ = this.select(s => s.receivedAt);
  readonly isLoading$ = this.select(s => s.isLoading);
  readonly busy$ = this.select(s => s.busy);
  readonly error$ = this.select(s => s.error);
  readonly lastEvent$ = this.select(s => s.lastEvent);

  readonly openTournaments$ = this.select(this.tournaments$, list =>
    list.filter(t => t.status === 'REGISTERING' || t.lateRegistrationOpen));

  readonly runningTournaments$ = this.select(this.tournaments$, list =>
    list.filter(t => isInProgress(t.status) && !t.lateRegistrationOpen));

  readonly finishedTournaments$ = this.select(this.tournaments$, list =>
    list.filter(t => isOver(t.status)));

  // ------------------------------------------------------------------ updaters --

  readonly setError = this.updater((state, error: string | null) => ({ ...state, error, busy: false }));
  readonly clearError = this.updater(state => ({ ...state, error: null }));

  private readonly setLoaded = this.updater((state, loaded: { detail: TournamentDetail; me: MyTournamentStatus }) => ({
    ...state,
    detail: loaded.detail,
    me: loaded.me,
    receivedAt: Date.now(),
    isLoading: false,
  }));

  // ------------------------------------------------------------------ the list --

  readonly loadTournaments = this.effect<void>(trigger$ => trigger$.pipe(
    tap(() => this.patchState({ isLoading: true })),
    switchMap(() => this.api.list('all').pipe(
      tapResponse(
        tournaments => this.patchState({ tournaments, isLoading: false, error: null }),
        (error: HttpErrorResponse) => this.fail(error),
      ),
    )),
  ));

  /** Keeps the list current: lobby events reload it, as does a slow poll. */
  readonly followLobby = this.effect<void>(trigger$ => trigger$.pipe(
    tap(() => {
      this.followed = 'lobby';
      this.ws.subscribeToTournament('lobby');
    }),
    switchMap(() => merge(
      this.ws.tournamentUpdates$.pipe(debounceTime(500)),
      timer(30_000, 30_000),
    ).pipe(
      switchMap(() => this.api.list('all').pipe(catchError(() => EMPTY))),
      tap(tournaments => this.patchState({ tournaments })),
      takeUntil(this.destroy$),
    )),
  ));

  // ---------------------------------------------------------- one tournament --

  readonly loadTournament = this.effect<string>(id$ => id$.pipe(
    tap(() => this.patchState({ isLoading: this.get().detail === null })),
    switchMap(id => this.read(id).pipe(
      tapResponse(
        loaded => this.setLoaded(loaded),
        (error: HttpErrorResponse) => this.fail(error),
      ),
    )),
  ));

  /**
   * Follows a tournament live until the page goes away: every event on its feed prompts
   * a fresh read, and a slow poll catches anything a dropped socket missed.
   */
  readonly follow = this.effect<string>(id$ => id$.pipe(
    tap(id => {
      this.followed = id;
      this.ws.subscribeToTournament(id);
    }),
    switchMap(id => merge(
      this.ws.tournamentUpdates$.pipe(
        filter(message => message.tournamentId === id),
        tap(message => this.patchState({ lastEvent: message })),
        debounceTime(250),
      ),
      timer(POLL_MS, POLL_MS),
    ).pipe(
      exhaustMap(() => this.read(id).pipe(catchError(() => EMPTY))),
      tap(loaded => this.setLoaded(loaded)),
      takeUntil(this.destroy$),
    )),
  ));

  stopFollowing(): void {
    if (this.followed !== null) {
      this.ws.unsubscribeFromTournament(this.followed);
      this.followed = null;
    }
  }

  // ------------------------------------------------------------------ actions --

  register(id: string): void { this.act(id, this.api.register(id)); }
  unregister(id: string): void { this.act(id, this.api.unregister(id)); }
  start(id: string): void { this.act(id, this.api.start(id)); }
  pause(id: string): void { this.act(id, this.api.pause(id)); }
  resume(id: string): void { this.act(id, this.api.resume(id)); }
  cancel(id: string): void { this.act(id, this.api.cancel(id)); }
  rebuy(id: string): void { this.act(id, this.api.rebuy(id)); }
  addOn(id: string): void { this.act(id, this.api.addOn(id)); }

  // ------------------------------------------------------------------ helpers --

  private read(id: string): Observable<{ detail: TournamentDetail; me: MyTournamentStatus }> {
    return forkJoin({ detail: this.api.get(id), me: this.api.me(id) });
  }

  /** Sends an action, then reads the tournament back so the page shows what the server did. */
  private act(id: string, request: Observable<unknown>): void {
    this.patchState({ busy: true, error: null });
    request.pipe(
      switchMap(() => this.read(id)),
      takeUntil(this.destroy$),
    ).subscribe({
      next: loaded => {
        this.setLoaded(loaded);
        this.patchState({ busy: false });
      },
      error: (error: HttpErrorResponse) => this.fail(error),
    });
  }

  private fail(error: HttpErrorResponse): void {
    const message = error?.error?.message
      || (error?.status === 0 ? 'The server could not be reached.' : error?.message)
      || 'Something went wrong.';
    this.patchState({ error: message, isLoading: false, busy: false });
  }
}
