import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';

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

  it('gives the organiser the controls, and only the organiser', () => {
    expect(el('start-btn')).toBeNull();

    store.me$.next(me({ organiser: true }));
    fixture.detectChanges();
    el('start-btn')!.click();
    expect(store.start).toHaveBeenCalledWith('tournament-1');

    store.detail$.next(detail({ status: 'RUNNING' }));
    fixture.detectChanges();
    el('pause-btn')!.click();
    expect(store.pause).toHaveBeenCalledWith('tournament-1');

    store.detail$.next(detail({ status: 'PAUSED' }));
    fixture.detectChanges();
    el('resume-btn')!.click();
    expect(store.resume).toHaveBeenCalledWith('tournament-1');
  });

  it('asks before cancelling', () => {
    store.me$.next(me({ organiser: true }));
    fixture.detectChanges();

    el('cancel-btn')!.click();
    fixture.detectChanges();
    expect(store.cancel).not.toHaveBeenCalled();
    el('confirm-cancel-btn')!.click();
    expect(store.cancel).toHaveBeenCalledWith('tournament-1');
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
