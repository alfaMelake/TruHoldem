import { signal } from '@angular/core';
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { Observable, of, throwError } from 'rxjs';

import { AuthService } from '../services/auth.service';
import { ScreenService } from '../services/screen.service';
import { TableService, TableSummary } from '../services/table.service';
import { TournamentService } from '../services/tournament.service';
import { summary } from '../tournament/testing/tournament-fixtures';
import { GameTypesComponent } from './game-types.component';

describe('GameTypesComponent', () => {
  let fixture: ComponentFixture<GameTypesComponent>;
  const phone = signal(true);
  let listTables: jest.Mock<Observable<TableSummary[]>>;

  const table = (name: string, smallBlind: number, bigBlind: number, seatedPlayers: number): TableSummary => ({
    id: name, name, status: 'WAITING', seatedPlayers, maxSeats: 6, openSeats: 6 - seatedPlayers, joinable: true,
    smallBlind, bigBlind, handNumber: 0, currentPot: 0, createdAt: '', playerNames: [],
  });

  const box = (cy: string) => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`) as HTMLAnchorElement;
  const facts = (cy: string) => Array.from(box(cy).querySelectorAll('.game-fact'), e => e.textContent);

  function setup(signedIn = true): void {
    TestBed.configureTestingModule({
      imports: [GameTypesComponent],
      providers: [
        provideRouter([]),
        { provide: ScreenService, useValue: { phone } },
        { provide: AuthService, useValue: { isAuthenticated: () => signedIn } },
        { provide: TableService, useValue: { listTables } },
        {
          provide: TournamentService,
          useValue: {
            list: () => of([
              summary({ id: 'a', status: 'REGISTERING' }),
              summary({ id: 'b', status: 'LATE_REGISTRATION', lateRegistrationOpen: true }),
              summary({ id: 'c', status: 'ON_BREAK' }),
              summary({ id: 'd', status: 'COMPLETED' }),
            ]),
          },
        },
      ],
    });
    jest.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    fixture = TestBed.createComponent(GameTypesComponent);
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
  }

  beforeEach(() => {
    phone.set(true);
    listTables = jest.fn(() => of([table('Addis', 10, 20, 2), table('Axum', 20, 40, 1), table('Gondar', 10, 20, 0)]));
  });

  it('leads to the tournaments and to the tables', fakeAsync(() => {
    setup();

    expect(box('game-tournaments').getAttribute('href')).toBe('/tournaments');
    expect(box('game-holdem').getAttribute('href')).toBe('/tables');
    const boxes = Array.from(fixture.nativeElement.querySelectorAll('.game-name'), e => (e as HTMLElement).textContent);
    expect(boxes).toEqual(['Tournaments', "Hold'em"]);
    fixture.destroy();
  }));

  it('says what is going on in each', fakeAsync(() => {
    setup();

    expect(facts('game-holdem')).toEqual(['3 tables', '3 players', '10/20 – 20/40']);
    // Late registration is both open and being played; what is over is neither.
    expect(facts('game-tournaments')).toEqual(['2 open', '2 in progress']);
    fixture.destroy();
  }));

  it('keeps its figures up to date while it is open, and stops when it is not', fakeAsync(() => {
    setup();
    listTables.mockReturnValue(of([table('Addis', 10, 20, 1)]));
    tick(15_000);
    fixture.detectChanges();

    expect(facts('game-holdem')).toEqual(['1 table', '1 player', '10/20']);

    fixture.destroy();
    const asked = listTables.mock.calls.length;
    tick(60_000);
    expect(listTables.mock.calls.length).toBe(asked);
  }));

  it('is still a way to the games when the figures cannot be had', fakeAsync(() => {
    listTables.mockReturnValue(throwError(() => new Error('down')));
    setup();

    expect(facts('game-holdem')).toEqual([]);
    expect(box('game-holdem').getAttribute('href')).toBe('/tables');
    fixture.destroy();
  }));

  it('asks for nothing on behalf of somebody signed out', fakeAsync(() => {
    setup(false);

    expect(listTables).not.toHaveBeenCalled();
    expect(facts('game-holdem')).toEqual([]);
    expect(facts('game-tournaments')).toEqual([]);
    fixture.destroy();
  }));

  it('gives way to the tables when the window is made wider than a phone', fakeAsync(() => {
    setup();
    const navigate = TestBed.inject(Router).navigate as jest.Mock;
    expect(navigate).not.toHaveBeenCalled();

    phone.set(false);
    fixture.detectChanges();
    tick();

    expect(navigate).toHaveBeenCalledWith(['/tables'], { replaceUrl: true });
    fixture.destroy();
  }));
});
