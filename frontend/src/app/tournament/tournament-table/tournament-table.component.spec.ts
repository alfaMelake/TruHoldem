import { Component, input, output } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter, Router } from '@angular/router';

import { TournamentTableComponent } from './tournament-table.component';
import { TournamentStore } from '../../store/tournament.store';
import { GameTableComponent } from '../../game-table/game-table.component';
import { FakeTournamentStore } from '../testing/fake-tournament-store';
import { detail, me, standing } from '../testing/tournament-fixtures';
import { TournamentTable } from '../../model/tournament';

/** Stands in for the real table, which needs a live server. */
@Component({
  selector: 'app-game-table',
  standalone: true,
  template: '<div data-cy="game-table" [attr.data-table]="tableId()"></div>',
})
class StubGameTableComponent {
  readonly tableId = input<string | null>(null);
  readonly tournamentMode = input(false);
  readonly exitTable = output<void>();
  readonly tableClosed = output<void>();
}

describe('TournamentTableComponent', () => {
  let fixture: ComponentFixture<TournamentTableComponent>;
  let component: TournamentTableComponent;
  let store: FakeTournamentStore;
  let queryTable: string | null;

  const tables: TournamentTable[] = [
    { id: 'table-1', gameId: 'game-1', tableNumber: 1, playerCount: 5, isFinalTable: false, playerIds: [] },
    { id: 'table-2', gameId: 'game-2', tableNumber: 2, playerCount: 5, isFinalTable: false, playerIds: [] },
  ];

  const el = (cy: string): HTMLElement | null =>
    fixture.nativeElement.querySelector(`[data-cy="${cy}"]`);

  const shownTable = (): string | null => el('game-table')?.getAttribute('data-table') ?? null;

  const create = async () => {
    await TestBed.configureTestingModule({
      imports: [TournamentTableComponent],
      providers: [
        provideRouter([]),
        {
          provide: ActivatedRoute,
          useValue: {
            snapshot: {
              paramMap: convertToParamMap({ id: 'tournament-1' }),
              queryParamMap: convertToParamMap(queryTable ? { table: queryTable } : {}),
            },
          },
        },
      ],
    })
      .overrideComponent(TournamentTableComponent, {
        set: { providers: [{ provide: TournamentStore, useValue: store }] },
      })
      .overrideComponent(TournamentTableComponent, {
        remove: { imports: [GameTableComponent] },
        add: { imports: [StubGameTableComponent] },
      })
      .compileComponents();

    fixture = TestBed.createComponent(TournamentTableComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  };

  beforeEach(() => {
    store = new FakeTournamentStore();
    queryTable = null;
    store.detail$.next(detail({ status: 'RUNNING', tables, tableCount: 2, playersRemaining: 10, registeredPlayers: 12, paidPositions: 3 }));
    store.me$.next(me({ registered: true, status: 'PLAYING', tableId: 'table-1', tableNumber: 1, gameId: 'game-1', playerId: 'player-2' }));
  });

  it('follows the tournament and shows the viewer\'s own table', async () => {
    await create();
    expect(store.follow).toHaveBeenCalledWith('tournament-1');
    expect(shownTable()).toBe('game-1');
    expect(el('players-left')?.textContent).toContain('10/12');
  });

  it('moves with the player when the tournament reseats them', async () => {
    await create();
    store.me$.next(me({ registered: true, status: 'PLAYING', tableId: 'table-2', tableNumber: 2, gameId: 'game-2' }));
    fixture.detectChanges();
    expect(shownTable()).toBe('game-2');
  });

  it('watches the table named in the link instead', async () => {
    queryTable = 'game-2';
    await create();
    expect(shownTable()).toBe('game-2');
    expect(component.spectating()).toBe(true);
  });

  it('shows the viewer\'s rank and how far off the money the field is', async () => {
    store.detail$.next(detail({
      status: 'RUNNING', tables, playersRemaining: 10, paidPositions: 3,
      players: [standing(1), standing(2, { playerId: 'player-2' })],
    }));
    await create();
    expect(el('my-rank')?.textContent).toContain('2');
    expect(component.toTheMoney()).toBe(7);
  });

  it('offers the rebuy to a busted player still inside the window', async () => {
    store.detail$.next(detail({ status: 'RUNNING', type: 'REBUY', tables, rebuyAmount: 100 }));
    store.me$.next(me({ registered: true, status: 'AWAITING_REBUY', awaitingRebuy: true, canRebuy: true, rebuySecondsLeft: 25 }));
    await create();

    expect(el('rebuy-offer')).not.toBeNull();
    el('rebuy-btn')!.click();
    expect(store.rebuy).toHaveBeenCalledWith('tournament-1');
  });

  it('sells the add-on during the break', async () => {
    store.detail$.next(detail({ status: 'ON_BREAK', onBreak: true, secondsLeftInBreak: 120, tables, addOnAmount: 50, addOnChips: 3000 }));
    store.me$.next(me({ registered: true, status: 'PLAYING', gameId: 'game-1', canAddOn: true }));
    await create();

    expect(el('break-overlay')?.textContent).toContain('2:00');
    el('addon-btn')!.click();
    expect(store.addOn).toHaveBeenCalledWith('tournament-1');
  });

  it('tells an eliminated player where they finished and lets them keep watching', async () => {
    store.me$.next(me({ registered: true, status: 'ELIMINATED', finishPosition: 3, prizeWon: 80 }));
    await create();

    expect(el('eliminated-overlay')?.textContent).toContain('3rd');
    el('watch-btn')!.click();
    fixture.detectChanges();
    expect(shownTable()).not.toBeNull();
  });

  it('goes back to the lobby when the table is left', async () => {
    await create();
    const router = TestBed.inject(Router);
    jest.spyOn(router, 'navigate').mockResolvedValue(true);
    component.toLobby();
    expect(router.navigate).toHaveBeenCalledWith(['/tournaments', 'tournament-1']);
  });

  it('re-reads the tournament when its table closes underneath it', async () => {
    await create();
    store.loadTournament.mockClear();
    component.onTableClosed();
    expect(store.loadTournament).toHaveBeenCalledWith('tournament-1');
  });
});
