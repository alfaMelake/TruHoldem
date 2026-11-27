import { Injectable, inject } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { ComponentStore } from '@ngrx/component-store';
import { tapResponse } from '@ngrx/operators';
import { EMPTY, Observable, forkJoin, merge, timer } from 'rxjs';
import { catchError, debounceTime, exhaustMap, filter, switchMap, takeUntil, tap } from 'rxjs/operators';

import {
  CreateTournamentRequest,
  MyTournamentStatus,
  TournamentDetail,
  TournamentMessage,
  TournamentSummary,
  isInProgress,
  isOver,
} from '../model/tournament';
import { TournamentService } from '../services/tournament.service';
import { TournamentNoticesService } from '../services/tournament-notices.service';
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
  /** The latest notice for the signed-in player about this tournament (moved, out, a rebuy...). */
  lastNotice: TournamentMessage | null;
  /** The highest event number seen on the tournament's feed. */
  lastSequence: number;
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
  lastNotice: null,
  lastSequence: 0,
};

/**
 * One tournament page's view of the tournament (or of the tournament list).
 *
 * The server is the only source of truth: every action is sent, and the tournament is
 * then read back rather than patched locally. Live events over the socket trigger that
 * re-read straight away; a slow poll covers a socket that is down.
 *
 * Replies can arrive out of order -- a poll sent before an event, answered after the read
 * the event prompted. Each tournament reply carries its `stateVersion` (the number of the
 * tournament's latest event), and one older than the state already held is dropped, so the
 * page never steps back. Events carry the same numbers; one already seen prompts nothing.
 */
@Injectable()
export class TournamentStore extends ComponentStore<TournamentStoreState> {
  private readonly api = inject(TournamentService);
  private readonly ws = inject(WebSocketService);
  private readonly notices = inject(TournamentNoticesService);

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
  readonly lastNotice$ = this.select(s => s.lastNotice);

  readonly openTournaments$ = this.select(this.tournaments$, list =>
    list.filter(t => t.status === 'REGISTERING' || t.lateRegistrationOpen));

  readonly runningTournaments$ = this.select(this.tournaments$, list =>
    list.filter(t => isInProgress(t.status) && !t.lateRegistrationOpen));

  readonly finishedTournaments$ = this.select(this.tournaments$, list =>
    list.filter(t => isOver(t.status)));

  // ------------------------------------------------------------------ updaters --

  readonly setError = this.updater((state, error: string | null) => ({ ...state, error, busy: false }));
  readonly clearError = this.updater(state => ({ ...state, error: null }));

  /** Takes a reply, unless the state already held is newer than it. */
  private readonly setLoaded = this.updater((state, loaded: { detail: TournamentDetail; me: MyTournamentStatus }) => {
    const held = state.detail;
    if (held && held.id === loaded.detail.id && (loaded.detail.stateVersion ?? 0) < (held.stateVersion ?? 0)) {
      return { ...state, isLoading: false };
    }
    return {
      ...state,
      detail: loaded.detail,
      me: loaded.me,
      receivedAt: Date.now(),
      isLoading: false,
    };
  });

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
   * Follows a tournament live until the page goes away: every new event on its feed, and
   * every notice for the player about it, prompts a fresh read; a slow poll catches anything
   * a dropped socket missed.
   */
  readonly follow = this.effect<string>(id$ => id$.pipe(
    tap(id => {
      this.followed = id;
      this.patchState({ lastSequence: 0 });
      this.ws.subscribeToTournament(id);
    }),
    switchMap(id => merge(
      this.ws.tournamentUpdates$.pipe(
        filter(message => message.tournamentId === id && this.isNew(message)),
        tap(message => this.patchState({
          lastEvent: message,
          lastSequence: Math.max(this.get().lastSequence, message.sequence ?? 0),
        })),
        debounceTime(250),
      ),
      this.notices.notices$.pipe(
        filter(notice => notice.tournamentId === id),
        tap(notice => this.patchState({ lastNotice: notice })),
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
  reenter(id: string): void { this.act(id, this.api.reenter(id)); }
  joinWaitlist(id: string): void { this.act(id, this.api.joinWaitlist(id)); }
  leaveWaitlist(id: string): void { this.act(id, this.api.leaveWaitlist(id)); }
  start(id: string): void { this.act(id, this.api.start(id)); }
  pause(id: string): void { this.act(id, this.api.pause(id)); }
  resume(id: string): void { this.act(id, this.api.resume(id)); }
  cancel(id: string, reason?: string | null): void { this.act(id, this.api.cancel(id, reason)); }
  update(id: string, request: CreateTournamentRequest): void { this.act(id, this.api.update(id, request)); }
  rebuy(id: string): void { this.act(id, this.api.rebuy(id)); }
  addOn(id: string): void { this.act(id, this.api.addOn(id)); }

  // ------------------------------------------------------------------ helpers --

  /** An event not seen before: unnumbered, or numbered past the highest seen. */
  private isNew(message: TournamentMessage): boolean {
    const sequence = message.sequence ?? 0;
    return sequence <= 0 || sequence > this.get().lastSequence;
  }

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
