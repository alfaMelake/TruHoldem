import { HttpClientTestingModule } from '@angular/common/http/testing';
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { Router } from '@angular/router';
import { RouterTestingModule } from '@angular/router/testing';

import { Game } from '../../model/game';
import { Player } from '../../model/player';
import { SoundService } from '../../services/sound.service';
import { UiStateService } from '../../services/ui-state.service';
import { GameStore } from '../../store/game.store';
import { TournamentGameTableComponent } from './tournament-game-table.component';

/**
 * The tournament's table: the cash table's play, with a tournament's rules round it. The
 * betting and hand logic it inherits is covered by the cash table's own spec; this covers
 * what is different.
 */
describe('TournamentGameTableComponent', () => {
  let component: TournamentGameTableComponent;
  let fixture: ComponentFixture<TournamentGameTableComponent>;

  const player = (overrides: Partial<Player> = {}): Player => {
    const p = new Player();
    Object.assign(p, {
      id: 'player-1', name: 'Player', chips: 1500, betAmount: 0, totalBetInRound: 0, folded: false,
      isAllIn: false, hasActed: false, seatPosition: 0, hand: [],
    }, overrides);
    return p;
  };

  const el = (cy: string): HTMLElement | null => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`);

  beforeEach(async () => {
    const soundSpy = jasmine.createSpyObj('SoundService', ['playActionSound', 'playWinSound', 'playLoseSound']);
    await TestBed.configureTestingModule({
      imports: [
        HttpClientTestingModule,
        RouterTestingModule.withRoutes([{ path: 'tables', children: [] }]),
        NoopAnimationsModule,
        TournamentGameTableComponent,
      ],
      providers: [UiStateService, { provide: SoundService, useValue: soundSpy }],
    }).compileComponents();

    fixture = TestBed.createComponent(TournamentGameTableComponent);
    component = fixture.componentInstance;
    const store = component['store'] as GameStore;
    spyOn(store, 'loadTable');
    fixture.detectChanges();
  });

  /** A nine-seat tournament table, as the server sends it. */
  const show = (overrides: Partial<Game> = {}): Game => {
    const game = new Game();
    Object.assign(game, {
      maxSeats: 9,
      tournamentId: 't-1',
      smallBlind: 100,
      bigBlind: 200,
      players: [
        player({ id: 'p1', name: 'You', seatPosition: 7 }),
        player({ id: 'p2', name: 'Next', seatPosition: 8 }),
        player({ id: 'p3', name: 'Across', seatPosition: 2 }),
      ],
      viewerPlayerId: 'p1',
    }, overrides);
    component['store'].setGame(game);
    tick();
    fixture.detectChanges();
    return game;
  };

  it("turns the nine seats so the viewer's is at the bottom, clockwise from there", fakeAsync(() => {
    show();
    const display = (seat: number) => component.seatSlots().find(s => s.seat === seat)!.display;
    expect(component.seatCount()).toBe(9);
    expect(display(7)).toBe(0);
    expect(display(8)).toBe(1);
    expect(display(0)).toBe(2);
    expect(display(2)).toBe(4);
    expect(display(6)).toBe(8);
    expect((fixture.nativeElement.querySelector('.seat.hero') as HTMLElement).classList).toContain('seat-0');
    expect(el('poker-table')!.getAttribute('data-seats')).toBe('9');
  }));

  it('stays on the tournament page rather than sending the table anywhere', fakeAsync(() => {
    const navigate = jest.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    show();
    expect(navigate).not.toHaveBeenCalled();
  }));

  it('lets nobody take a seat, buy in or add chips: the tournament seats everyone', fakeAsync(() => {
    show({ viewerPlayerId: undefined });
    expect(component.isSpectator()).toBe(true);
    expect(component.canTakeSeat()).toBe(false);
    expect(el('take-seat-btn')).toBeNull();
    expect(el('join-table-btn')).toBeNull();
    expect(el('spectator-panel')).not.toBeNull();
  }));

  it('says nothing of buy-ins or the away clock in its particulars', fakeAsync(() => {
    show({ ante: 200 });
    const info = component.tableInfo()!;
    expect(info.format).toBe('Tournament');
    expect(info.minBuyIn).toBeNull();
    expect(info.maxBuyIn).toBeNull();
    expect(info.awayMinutes).toBeNull();
    expect(info.ante).toBe(200);
    expect(info.maxSeats).toBe(9);
  }));

  it('names the ante a big blind ante, and the table by its number', fakeAsync(() => {
    fixture.componentRef.setInput('tableNumber', 3);
    show({ ante: 200 });
    expect(el('tournament-table-stakes')!.textContent).toContain('BB ante 200');
    expect(el('tournament-table-name')!.textContent).toContain('Table 3');
  }));

  it('draws a dead button on its empty seat, and the button on nobody', fakeAsync(() => {
    show({ deadButton: true, buttonSeat: 4, dealerPosition: 2 });
    const seat = el('empty-seat-4')!;
    expect(seat.querySelector('[data-cy="dead-button"]')).not.toBeNull();
    expect(el('dealer-button')).toBeNull();
    expect(el('dead-button-chip')).not.toBeNull();
    expect(component.canvasState().dealerId).toBeNull();
  }));

  it('puts the button on a player when it is live', fakeAsync(() => {
    show({ deadButton: false, buttonSeat: 2, dealerPosition: 2 });
    expect(el('dead-button')).toBeNull();
    expect(component.canvasState().dealerId).toBe('p3');
  }));

  it("shows the viewer's time bank, and a seat spending its own", fakeAsync(() => {
    show({
      players: [
        player({ id: 'p1', name: 'You', seatPosition: 7, timeBankSeconds: 25 }),
        player({ id: 'p2', name: 'Next', seatPosition: 8, timeBankSeconds: 30, usingTimeBank: true }),
      ],
      currentPlayerIndex: 1,
    });
    expect(el('my-time-bank')!.textContent).toContain('25s');
    const next = fixture.nativeElement.querySelector('[data-player-id="p2"]') as HTMLElement;
    expect(next.querySelector('[data-cy="time-bank-badge"]')).not.toBeNull();
    expect(next.classList).toContain('on-time-bank');
    expect(component.onTimeBank()).toBe(true);
  }));

  it('goes back to the tournament when left, without giving up the seat', fakeAsync(() => {
    show();
    const navigate = jest.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    let exited = false;
    component.exitTable.subscribe(() => (exited = true));
    component.askToLeave();
    expect(exited).toBe(true);
    expect(navigate).not.toHaveBeenCalled();
    expect(el('leave-confirm')).toBeNull();
  }));

  it('tells the page when the table goes away, rather than going to the cash room', fakeAsync(() => {
    show();
    const navigate = jest.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    let closed = 0;
    component.tableClosed.subscribe(() => closed++);
    (component as unknown as { returnToLobby(reason: string): void }).returnToLobby('This table was removed.');
    expect(closed).toBe(1);
    expect(navigate).not.toHaveBeenCalled();
  }));
});
