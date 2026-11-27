import { Component, forwardRef, input, output, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter, Router } from '@angular/router';

import { TournamentTableComponent } from './tournament-table.component';
import { TournamentStore } from '../../store/tournament.store';
import { TournamentGameTableComponent } from '../tournament-game-table/tournament-game-table.component';
import { FakeTournamentStore } from '../testing/fake-tournament-store';
import { detail, me, standing } from '../testing/tournament-fixtures';
import { TournamentTable } from '../../model/tournament';

/** Whether the tables made are still on their way. */
const opening = signal(false);

/** Stands in for the real table, which needs a live server -- and for the page's query for it. */
@Component({
  selector: 'app-tournament-game-table',
  standalone: true,
  template: '<div data-cy="game-table" [attr.data-table]="tableId()" [attr.data-number]="tableNumber()"></div>',
  providers: [{ provide: TournamentGameTableComponent, useExisting: forwardRef(() => StubGameTableComponent) }],
})
class StubGameTableComponent {
  readonly opening = opening;
  readonly tableId = input<string | null>(null);
  readonly tableNumber = input<number | null>(null);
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
        remove: { imports: [TournamentGameTableComponent] },
        add: { imports: [StubGameTableComponent] },
      })
      .compileComponents();

    fixture = TestBed.createComponent(TournamentTableComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  };

  beforeEach(() => {
    opening.set(false);
    store = new FakeTournamentStore();
    queryTable = null;
    store.detail$.next(detail({ status: 'RUNNING', tables, tableCount: 2, playersRemaining: 10, registeredPlayers: 12, paidPositions: 3 }));
    store.me$.next(me({ registered: true, status: 'PLAYING', tableId: 'table-1', tableNumber: 1, gameId: 'game-1', playerId: 'player-2' }));
  });

  it('is a loading screen until there is a tournament, and the table of it, to show', async () => {
    const loaded = { detail: store.detail$.value, me: store.me$.value };
    store.detail$.next(null);
    store.me$.next(null);
    opening.set(true);
    await create();
    expect(el('loading-overlay')).toBeTruthy();

    store.detail$.next(loaded.detail);
    store.me$.next(loaded.me);
    fixture.detectChanges();
    expect(shownTable()).toBe('game-1');
    expect(el('loading-overlay')).toBeTruthy();

    opening.set(false);
    fixture.detectChanges();
    expect(el('loading-overlay')).toBeNull();
  });

  it('does not go on loading a tournament that could not be had', async () => {
    store.detail$.next(null);
    store.me$.next(null);
    await create();
    store.error$.next('The server could not be reached.');
    fixture.detectChanges();

    expect(el('loading-overlay')).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('The server could not be reached.');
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

  describe('the standings panel, where it slides over the table', () => {
    const isOpen = () => el('standings-panel')!.classList.contains('is-open');
    const press = (cy: string) => {
      el(cy)!.click();
      fixture.detectChanges();
    };

    beforeEach(async () => create());

    it('is shut until its button is pressed, and the button says which', () => {
      expect(isOpen()).toBe(false);
      expect(el('standings-btn')!.getAttribute('aria-expanded')).toBe('false');
      expect(el('standings-backdrop')).toBeNull();

      press('standings-btn');
      expect(isOpen()).toBe(true);
      expect(el('standings-btn')!.getAttribute('aria-expanded')).toBe('true');

      press('standings-btn');
      expect(isOpen()).toBe(false);
    });

    it('shuts by its own button, by a tap beside it, and on Escape', () => {
      press('standings-btn');
      press('close-standings-btn');
      expect(isOpen()).toBe(false);

      press('standings-btn');
      press('standings-backdrop');
      expect(isOpen()).toBe(false);

      press('standings-btn');
      document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
      fixture.detectChanges();
      expect(isOpen()).toBe(false);
    });

    it('gets out of the way of the table picked in it', () => {
      press('standings-btn');
      (fixture.nativeElement.querySelector('.table-switch .chip:not(.mine)') as HTMLElement).click();
      fixture.detectChanges();

      expect(shownTable()).toBe('game-2');
      expect(isOpen()).toBe(false);
    });

    it('gives the blinds the bar may have cut short in full', () => {
      store.detail$.next(detail({
        status: 'RUNNING', tables,
        currentBlinds: { level: 12, smallBlind: 100000, bigBlind: 200000, ante: 25000 },
      }));
      fixture.detectChanges();

      expect(el('panel-blinds')!.textContent!.replace(/\s+/g, ' ').trim()).toBe('100,000/200,000 · BB ante 25,000');
    });

    it('turns the sound on and off', () => {
      const sound = () => el('tournament-sound-btn')!;
      const before = sound().getAttribute('aria-pressed');
      press('tournament-sound-btn');
      expect(sound().getAttribute('aria-pressed')).not.toBe(before);
      press('tournament-sound-btn');
      expect(sound().getAttribute('aria-pressed')).toBe(before);
    });
  });

  it("shows the viewer's stack, in chips and in big blinds, and the table number on the table", async () => {
    store.me$.next(me({ registered: true, status: 'PLAYING', chips: 3000, tableId: 'table-1', tableNumber: 1, gameId: 'game-1' }));
    await create();
    expect(el('my-stack')?.textContent).toContain('3,000');
    expect(el('my-stack')?.textContent).toContain('150 BB');
    expect(el('game-table')?.getAttribute('data-number')).toBe('1');
  });

  it('says payouts are provisional until the field is final', async () => {
    await create();
    expect(el('payouts-provisional')).not.toBeNull();
    store.detail$.next(detail({ status: 'RUNNING', tables, payoutsFinal: true }));
    fixture.detectChanges();
    expect(el('payouts-provisional')).toBeNull();
    expect(el('panel-payouts')?.textContent).toContain('260');
  });

  it('tells a player out before the field is final that their place comes later, and offers a re-entry', async () => {
    store.detail$.next(detail({ status: 'LATE_REGISTRATION', type: 'REENTRY', tables, buyIn: 100, lateRegistrationOpen: true }));
    store.me$.next(me({ registered: true, status: 'ELIMINATED', finishPosition: null, canReenter: true }));
    await create();

    expect(el('eliminated-overlay')?.textContent).toContain('out');
    expect(el('place-pending')).not.toBeNull();
    el('reenter-btn')!.click();
    expect(store.reenter).toHaveBeenCalledWith('tournament-1');
  });

  it('says so when the tournament moves the player to another table', async () => {
    // Built with real timers: faking them first would fake the scheduling the setup relies on.
    await create();
    jest.useFakeTimers();
    try {
      store.lastNotice$.next({ type: 'MOVED', tournamentId: 'tournament-1',
        data: { tournamentName: 'Sunday Cup', fromTableNumber: 1, toTableNumber: 2, finalTable: false } });
      fixture.detectChanges();
      expect(el('tournament-notice')?.textContent).toContain('moved from table 1 to table 2');

      jest.advanceTimersByTime(8_100);
      fixture.detectChanges();
      expect(el('tournament-notice')).toBeNull();
    } finally {
      jest.useRealTimers();
    }
  });

  it('marks hand-for-hand and a final table about to form', async () => {
    store.detail$.next(detail({ status: 'RUNNING', tables, handForHand: true, finalTablePending: true }));
    await create();
    expect(el('hand-for-hand')).not.toBeNull();
    expect(el('final-table-pending')).not.toBeNull();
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
