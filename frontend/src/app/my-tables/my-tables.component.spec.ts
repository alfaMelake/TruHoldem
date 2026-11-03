import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, tick } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { Observable, of, throwError } from 'rxjs';

import { MyTable, TableService } from '../services/table.service';
import { MyTablesComponent } from './my-tables.component';

describe('MyTablesComponent', () => {
  let fixture: ComponentFixture<MyTablesComponent>;
  let component: MyTablesComponent;
  let navigate: jest.SpyInstance;
  let answer: () => Observable<MyTable[]>;
  let myTables: jest.Mock;

  const table = (id: string, name: string, overrides: Partial<MyTable> = {}): MyTable => ({
    id, name, status: 'RUNNING', tournamentId: null, smallBlind: 10, bigBlind: 20, ante: 0,
    seatedPlayers: 3, maxSeats: 6, seatPosition: 2, chips: 1480, away: false, yourTurn: false,
    ...overrides,
  });

  const rows = () => Array.from(fixture.nativeElement.querySelectorAll('[data-cy="my-table"]')) as HTMLElement[];

  beforeEach(async () => {
    answer = () => of([]);
    myTables = jest.fn(() => answer());
    await TestBed.configureTestingModule({
      imports: [MyTablesComponent],
      providers: [provideRouter([]), { provide: TableService, useValue: { myTables } }],
    }).compileComponents();
  });

  /**
   * Inside the test's fake clock: the test injector -- and the zone the page's refresh
   * timer runs in -- is made by the first thing to reach into it, so that has to happen here.
   */
  const create = () => {
    navigate = jest.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    fixture = TestBed.createComponent(MyTablesComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  };

  it('lists each table the player is seated at, with what matters about it', fakeAsync(() => {
    answer = () => of([table('a', 'Addis', { yourTurn: true }), table('h', 'Hawassa', { smallBlind: 20, bigBlind: 40, away: true })]);
    create();
    tick();
    fixture.detectChanges();

    expect(rows().length).toBe(2);
    const addis = rows()[0].textContent!;
    expect(addis).toContain('Addis');
    expect(addis).toContain("Texas Hold'em");
    expect(addis).toContain('10/20');
    expect(addis).toContain('Seat 3');
    expect(addis).toContain('1,480');
    expect(addis).toContain('Your turn');
    expect(rows()[1].textContent).toContain('Sitting out');
    discardPeriodicTasks();
  }));

  it('goes back to a table with the seat already the player\'s: no buy-in, no new seat', fakeAsync(() => {
    answer = () => of([table('a', 'Addis')]);
    create();
    tick();
    fixture.detectChanges();

    rows()[0].click();

    expect(navigate).toHaveBeenCalledWith(['/game'], { queryParams: { tableId: 'a' } });
    discardPeriodicTasks();
  }));

  it("sends a tournament seat to the tournament's own table page", fakeAsync(() => {
    answer = () => of([table('tt', 'Cup · Table 2', { tournamentId: 'cup' })]);
    create();
    tick();
    fixture.detectChanges();

    rows()[0].click();

    expect(navigate).toHaveBeenCalledWith(['/tournaments', 'cup', 'play']);
    discardPeriodicTasks();
  }));

  it('keeps up with the server: a seat taken appears, a seat given up goes', fakeAsync(() => {
    let seats = [table('a', 'Addis')];
    answer = () => of(seats);
    create();
    tick();
    fixture.detectChanges();
    expect(rows().map(r => r.querySelector('[data-cy="my-table-name"]')!.textContent)).toEqual(['Addis']);

    seats = [table('a', 'Addis'), table('g', 'Gondar')];
    tick(5000);
    fixture.detectChanges();
    expect(rows().length).toBe(2);

    seats = [table('g', 'Gondar')];
    tick(5000);
    fixture.detectChanges();
    expect(rows().map(r => r.querySelector('[data-cy="my-table-name"]')!.textContent)).toEqual(['Gondar']);
    discardPeriodicTasks();
  }));

  it('says when the player is seated nowhere, and points to the lobby', fakeAsync(() => {
    create();
    tick();
    fixture.detectChanges();

    const empty = fixture.nativeElement.querySelector('[data-cy="my-tables-empty"]') as HTMLElement;
    expect(empty.textContent).toContain('not seated');
    expect(empty.querySelector('a')!.getAttribute('href')).toBe('/tables');
    discardPeriodicTasks();
  }));

  it('asks a signed-out player to sign in', fakeAsync(() => {
    answer = () => throwError(() => ({ status: 403 }));
    create();
    tick();
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('[data-cy="my-tables-error"]').textContent).toContain('Sign in');
    expect(component.needsSignIn()).toBe(true);
    discardPeriodicTasks();
  }));

  it('keeps the last list through a failed refresh, and recovers', fakeAsync(() => {
    let fail = false;
    answer = () => (fail ? throwError(() => ({ status: 0 })) : of([table('a', 'Addis')]));
    create();
    tick();

    fail = true;
    tick(5000);
    fixture.detectChanges();
    expect(rows().length).toBe(1);
    expect(fixture.nativeElement.querySelector('[data-cy="my-tables-error"]')).toBeTruthy();

    fail = false;
    tick(5000);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-cy="my-tables-error"]')).toBeNull();
    discardPeriodicTasks();
  }));
});
