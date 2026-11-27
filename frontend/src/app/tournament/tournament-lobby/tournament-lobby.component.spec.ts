import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';

import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { TournamentLobbyComponent } from './tournament-lobby.component';
import { TournamentStore } from '../../store/tournament.store';
import { FakeTournamentStore } from '../testing/fake-tournament-store';
import { detail, me, standing } from '../testing/tournament-fixtures';

describe('TournamentLobbyComponent', () => {
  let fixture: ComponentFixture<TournamentLobbyComponent>;
  let component: TournamentLobbyComponent;
  let store: FakeTournamentStore;

  const el = (cy: string): HTMLElement | null =>
    fixture.nativeElement.querySelector(`[data-cy="${cy}"]`);

  beforeEach(async () => {
    store = new FakeTournamentStore();
    await TestBed.configureTestingModule({
      imports: [TournamentLobbyComponent],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: convertToParamMap({ id: 'tournament-1' }) } } },
      ],
    })
      .overrideComponent(TournamentLobbyComponent, {
        set: { providers: [{ provide: TournamentStore, useValue: store }] },
      })
      .compileComponents();

    fixture = TestBed.createComponent(TournamentLobbyComponent);
    component = fixture.componentInstance;
    store.detail$.next(detail());
    store.me$.next(me());
    fixture.detectChanges();
  });

  it('loads and follows the tournament in the route', () => {
    expect(store.loadTournament).toHaveBeenCalledWith('tournament-1');
    expect(store.follow).toHaveBeenCalledWith('tournament-1');
  });

  it('shows the rules, prizes and blind structure', () => {
    expect(el('tournament-name')?.textContent).toContain('Sunday Cup');
    expect(el('buy-in')?.textContent).toContain('100');
    expect(el('prize-1')?.textContent).toContain('260');
    expect(el('blind-level-3')?.textContent).toContain('30/60');
    // Breaks every 2 levels.
    expect(fixture.nativeElement.querySelectorAll('[data-cy="break-indicator"]').length).toBe(2);
  });

  it('lets an unregistered player register', () => {
    el('register-btn')!.click();
    expect(store.register).toHaveBeenCalledWith('tournament-1');
  });

  it('lets a registered player unregister before the start', () => {
    store.me$.next(me({ registered: true, status: 'REGISTERED', canUnregister: true }));
    fixture.detectChanges();

    expect(el('register-btn')).toBeNull();
    el('unregister-btn')!.click();
    expect(store.unregister).toHaveBeenCalledWith('tournament-1');
  });

  it('gives the organiser the controls before the start, and nobody else', () => {
    expect(el('start-btn')).toBeNull();
    expect(el('edit-btn')).toBeNull();

    store.me$.next(me({ organiser: true, canControl: true }));
    fixture.detectChanges();
    expect(el('edit-btn')).not.toBeNull();
    el('start-btn')!.click();
    expect(store.start).toHaveBeenCalledWith('tournament-1');
  });

  it('leaves a running tournament to the administrators: the organiser cannot pause it', () => {
    store.detail$.next(detail({ status: 'RUNNING' }));
    store.me$.next(me({ organiser: true, canControl: false }));
    fixture.detectChanges();
    expect(el('pause-btn')).toBeNull();
    expect(el('cancel-btn')).toBeNull();

    store.me$.next(me({ canControl: true, admin: true }));
    fixture.detectChanges();
    el('pause-btn')!.click();
    expect(store.pause).toHaveBeenCalledWith('tournament-1');
    expect(el('manage-btn')).not.toBeNull();

    store.detail$.next(detail({ status: 'PAUSED' }));
    fixture.detectChanges();
    el('resume-btn')!.click();
    expect(store.resume).toHaveBeenCalledWith('tournament-1');
  });

  it('asks before cancelling, and sends the reason given', () => {
    store.me$.next(me({ organiser: true, canControl: true }));
    fixture.detectChanges();

    el('cancel-btn')!.click();
    fixture.detectChanges();
    expect(store.cancel).not.toHaveBeenCalled();
    component.cancelReason.set('Venue closed');
    el('confirm-cancel-btn')!.click();
    expect(store.cancel).toHaveBeenCalledWith('tournament-1', 'Venue closed');
  });

  it('opens the settings to edit before the start', () => {
    store.me$.next(me({ organiser: true, canControl: true }));
    fixture.detectChanges();
    el('edit-btn')!.click();
    fixture.detectChanges();
    expect(el('create-tournament')?.textContent).toContain('Edit tournament');
  });

  it('offers the waiting list when the tournament is full, and leaving it', () => {
    store.detail$.next(detail({ registeredPlayers: 9, maxPlayers: 9, waitlistEnabled: true, waitlistCount: 2 }));
    store.me$.next(me({ canRegister: false, canJoinWaitlist: true }));
    fixture.detectChanges();
    expect(el('register-btn')).toBeNull();
    el('join-waitlist-btn')!.click();
    expect(store.joinWaitlist).toHaveBeenCalledWith('tournament-1');

    store.me$.next(me({ canRegister: false, waitlisted: true, waitlistPosition: 3 }));
    fixture.detectChanges();
    expect(el('waitlist-position')?.textContent).toContain('number 3');
    el('leave-waitlist-btn')!.click();
    expect(store.leaveWaitlist).toHaveBeenCalledWith('tournament-1');
  });

  it('offers a re-entry to a busted player while late registration is open', () => {
    store.detail$.next(detail({ status: 'LATE_REGISTRATION', type: 'REENTRY', lateRegistrationOpen: true, maxReentries: 2 }));
    store.me$.next(me({ registered: true, status: 'ELIMINATED', finishPosition: null, canReenter: true, reentriesLeft: 2 }));
    fixture.detectChanges();
    expect(el('my-place-pending')).not.toBeNull();
    el('reenter-btn')!.click();
    expect(store.reenter).toHaveBeenCalledWith('tournament-1');
  });

  it('says when registration opens, and that payouts are provisional until the field is final', () => {
    const opens = new Date(Date.now() + 3_600_000).toISOString();
    store.detail$.next(detail({ registrationOpensAt: opens }));
    store.me$.next(me({ canRegister: false }));
    fixture.detectChanges();
    expect(el('registration-opens')).not.toBeNull();
    expect(el('register-btn')).toBeNull();
    expect(el('payouts-provisional')).not.toBeNull();

    store.detail$.next(detail({ status: 'RUNNING', payoutsFinal: true }));
    fixture.detectChanges();
    expect(el('payouts-final')).not.toBeNull();
  });

  it('sends a seated player to their table', () => {
    store.detail$.next(detail({ status: 'RUNNING' }));
    store.me$.next(me({ registered: true, status: 'PLAYING', gameId: 'game-1', tableId: 'table-1', tableNumber: 1 }));
    fixture.detectChanges();

    expect(el('go-to-table-btn')).not.toBeNull();
    expect(el('clock-panel')).not.toBeNull();
  });

  it('offers the rebuy when a busted player can still take it', () => {
    store.detail$.next(detail({ status: 'RUNNING', type: 'REBUY', rebuyAmount: 100 }));
    store.me$.next(me({ registered: true, status: 'AWAITING_REBUY', awaitingRebuy: true, canRebuy: true, rebuySecondsLeft: 20 }));
    fixture.detectChanges();

    expect(el('rebuy-offer')?.textContent).toContain('20');
    el('rebuy-btn')!.click();
    expect(store.rebuy).toHaveBeenCalledWith('tournament-1');
  });

  it('announces hand-for-hand play', () => {
    store.detail$.next(detail({ status: 'RUNNING', handForHand: true }));
    fixture.detectChanges();
    expect(el('hand-for-hand')).not.toBeNull();
  });

  it('shows the winner and the viewer\'s result when it is over', () => {
    store.detail$.next(detail({
      status: 'COMPLETED',
      players: [standing(1, { playerName: 'Alice', status: 'FINISHED', finishPosition: 1 })],
    }));
    store.me$.next(me({ registered: true, status: 'ELIMINATED', finishPosition: 2, prizeWon: 140 }));
    fixture.detectChanges();

    expect(component.winnerName()).toBe('Alice');
    expect(el('action-bar')?.textContent).toContain('2nd');
    expect(el('action-bar')?.textContent).toContain('140');
  });
});
