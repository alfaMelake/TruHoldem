import { Component, input, output, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { BehaviorSubject, Observable, of, throwError } from 'rxjs';

import { BuyInDialogComponent, BuyInTable } from '../game-table/buy-in-dialog/buy-in-dialog.component';
import { Game } from '../model/game';
import { AuthService } from '../services/auth.service';
import { ScreenService } from '../services/screen.service';
import { TableService, TableSummary } from '../services/table.service';
import { TablesComponent } from './tables.component';

@Component({ selector: 'app-buy-in-dialog', standalone: true, template: '' })
class StubBuyInDialogComponent {
  readonly table = input.required<BuyInTable>();
  readonly seat = input<number | null>(null);
  readonly heading = input('Buy in');
  readonly joined = output<Game>();
  readonly closed = output<void>();
  readonly seatTaken = output<void>();
}

describe('TablesComponent', () => {
  let fixture: ComponentFixture<TablesComponent>;
  let component: TablesComponent;
  let navigate: jest.Mock;
  let tables: TableSummary[];
  const phone = signal(false);
  let signedIn = true;
  const listTables = jest.fn((): Observable<TableSummary[]> => of(tables));

  beforeEach(() => {
    phone.set(false);
    signedIn = true;
    listTables.mockClear();
  });

  const summary = (id: string, name: string, overrides: Partial<TableSummary> = {}): TableSummary => ({
    id, name, status: 'WAITING', seatedPlayers: 1, maxSeats: 6, openSeats: 5, joinable: true,
    smallBlind: 10, bigBlind: 20, handNumber: 0, currentPot: 0, createdAt: '', playerNames: ['rival'],
    ...overrides,
  });

  const rows = () => Array.from(fixture.nativeElement.querySelectorAll('[data-cy="table-card"]')) as HTMLElement[];
  const row = (name: string) => rows().find(r => r.textContent!.includes(name))!;
  const dialog = () => fixture.debugElement.query(By.directive(StubBuyInDialogComponent));

  async function setup(picker = false): Promise<void> {
    tables = [
      summary('a', 'Addis'),
      summary('b', 'Bahir Dar', { seatedPlayers: 6, openSeats: 0, joinable: false }),
      summary('g', 'Gondar', { playerNames: ['alfa', 'rival'], seatedPlayers: 2 }),
      summary('h', 'Hawassa', { smallBlind: 20, bigBlind: 40 }),
    ];
    await TestBed.configureTestingModule({
      imports: [TablesComponent],
      providers: [
        { provide: ScreenService, useValue: { phone } },
        { provide: TableService, useValue: { listTables } },
        {
          provide: AuthService,
          useValue: {
            isAuthenticated: () => signedIn,
            getCurrentUserValue: () => ({ username: 'alfa' }),
            currentUser$: new BehaviorSubject(null),
          },
        },
        provideRouter([]),
        // The wallet behind the buy-in reads its balance over HTTP.
        provideHttpClient(),
        provideHttpClientTesting(),
      ],
    })
      .overrideComponent(TablesComponent, {
        remove: { imports: [BuyInDialogComponent] },
        add: { imports: [StubBuyInDialogComponent] },
      })
      .compileComponents();

    navigate = jest.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true) as unknown as jest.Mock;
    fixture = TestBed.createComponent(TablesComponent);
    component = fixture.componentInstance;
    if (picker) fixture.componentRef.setInput('picker', true);
    fixture.detectChanges();
  }

  afterEach(() => component?.ngOnDestroy());

  describe('when the tables cannot be had', () => {
    const alert = () => (fixture.nativeElement as HTMLElement).querySelector('[role="alert"]')?.textContent ?? '';

    beforeEach(() => jest.useFakeTimers());
    afterEach(() => {
      jest.useRealTimers();
      listTables.mockImplementation(() => of(tables));
    });

    it('asks nothing of the server with nobody signed in, and says to sign in', async () => {
      signedIn = false;
      await setup();
      jest.advanceTimersByTime(20_000);
      fixture.detectChanges();

      expect(listTables).not.toHaveBeenCalled();
      expect(alert()).toContain('Sign in to see and join tables.');
      expect(rows()).toEqual([]);
    });

    it('keeps the tables it has through a failed look, and drops the message at the next', async () => {
      await setup();
      listTables.mockImplementationOnce(() => throwError(() => ({ status: 0 })));
      jest.advanceTimersByTime(5000);
      fixture.detectChanges();
      expect(alert()).toContain('The server could not be reached.');
      expect(rows().length).toBe(4);

      jest.advanceTimersByTime(5000);
      fixture.detectChanges();
      expect(alert()).toBe('');
      expect(rows().length).toBe(4);
    });
  });

  it('lists the tables with no way to make or remove one', async () => {
    await setup();
    fixture.detectChanges();

    expect(rows().length).toBe(4);
    const page = fixture.nativeElement as HTMLElement;
    expect(page.textContent).not.toContain('New table');
    expect(page.querySelector('[data-cy="new-table-btn"]')).toBeNull();
    expect(page.querySelector('[data-cy="remove-table-btn"]')).toBeNull();
  });

  it('puts the figures of a table on its card: the game, the seats, the players, the blinds and the average pot', async () => {
    await setup();
    tables[0].averagePot = 415;
    fixture.detectChanges();
    const text = (name: string, selector: string) =>
      row(name).querySelector(selector)!.textContent!.replace(/\s+/g, '');

    expect(text('Addis', '.card-game')).toBe("NLHold'em");
    // Each figure says what it is to anyone who cannot see where on the card it stands.
    expect(text('Addis', '.card-seats')).toBe('Seats:6');
    expect(text('Addis', '.card-players')).toBe('Players:1/6');
    expect(text('Addis', '.card-stakes')).toBe('Blinds:10/20');
    expect(row('Addis').querySelector('[data-cy="table-average-pot"]')!.textContent).toBe('Avg.Pot: 415');
    // A server from before the figure sends none.
    expect(row('Hawassa').querySelector('[data-cy="table-average-pot"]')!.textContent).toBe('Avg.Pot: 0');
  });

  it('puts the buy-in on the button of a card, in plain digits, and says whose it is', async () => {
    await setup();
    fixture.detectChanges();
    const button = row('Hawassa').querySelector('[data-cy="join-table-btn"]') as HTMLElement;

    expect(button.querySelector('.join-word')!.textContent).toBe('Buy-in:');
    expect(button.querySelector('.join-range')!.textContent).toBe('1600 / 4000');
    expect(button.getAttribute('aria-label')).toBe('Join Hawassa, buy-in: 1600 / 4000');

    const full = row('Bahir Dar').querySelector('[data-cy="join-table-btn"]') as HTMLElement;
    expect(full.querySelector('.join-word')!.textContent).toBe('Full');
    expect(full.getAttribute('aria-label')).toBe('Bahir Dar is full');
  });

  it('opens a table to watch from a click on its card, with no buy-in', async () => {
    await setup();
    fixture.detectChanges();

    (row('Addis').querySelector('[data-cy="table-row-open"]') as HTMLElement).click();
    fixture.detectChanges();

    expect(navigate).toHaveBeenCalledWith(['/game'], { queryParams: { tableId: 'a' } });
    expect(dialog()).toBeNull();
  });

  it('puts the cards in the order chosen, and turns it round when chosen again', async () => {
    await setup();
    fixture.detectChanges();
    const names = () => rows().map(r => r.querySelector('[data-cy="table-row-open"]')!.textContent!.trim());
    const sort = (key: string) => {
      (fixture.nativeElement.querySelector(`[data-cy="sort-${key}"]`) as HTMLElement).click();
      fixture.detectChanges();
    };

    // Busiest first, until told otherwise.
    expect(names()).toEqual(['Bahir Dar', 'Gondar', 'Addis', 'Hawassa']);
    expect(fixture.nativeElement.querySelector('.sort-btn[aria-pressed="true"]').textContent).toContain('Players');

    sort('name');
    expect(names()).toEqual(['Hawassa', 'Gondar', 'Bahir Dar', 'Addis']);
    sort('name');
    expect(names()).toEqual(['Addis', 'Bahir Dar', 'Gondar', 'Hawassa']);
    expect(fixture.nativeElement.querySelector('[data-cy="sort-name"]').textContent).toContain('ascending');

    sort('stakes');
    expect(names()[0]).toBe('Hawassa');
  });

  it('opens the buy-in from its button, without the card also opening the table', async () => {
    await setup();
    fixture.detectChanges();

    (row('Addis').querySelector('[data-cy="join-table-btn"]') as HTMLElement).click();
    fixture.detectChanges();

    expect(navigate).not.toHaveBeenCalled();
    expect(dialog()).toBeTruthy();
    expect(dialog().componentInstance.table().id).toBe('a');
    // The first free seat: the server picks it when the buy-in is confirmed.
    expect(dialog().componentInstance.seat()).toBeNull();
  });

  it('opens the table with the player seated once the buy-in goes through', async () => {
    await setup();
    fixture.detectChanges();
    component.joinTable(tables[0]);
    fixture.detectChanges();

    dialog().componentInstance.joined.emit(new Game());
    fixture.detectChanges();

    expect(navigate).toHaveBeenCalledWith(['/game'], { queryParams: { tableId: 'a' } });
    expect(dialog()).toBeNull();
  });

  it('says a full table is full instead of opening a buy-in', async () => {
    await setup();
    fixture.detectChanges();

    const full = row('Bahir Dar').querySelector('[data-cy="join-table-btn"]') as HTMLElement;
    expect(full.textContent).toContain('Full');
    full.click();
    fixture.detectChanges();

    expect(dialog()).toBeNull();
    expect(navigate).not.toHaveBeenCalled();
    expect(fixture.nativeElement.querySelector('[data-cy="table-notice"]').textContent).toContain('full');
  });

  it('takes a player already seated back to their seat, never to a second buy-in', async () => {
    await setup();
    fixture.detectChanges();

    const back = row('Gondar').querySelector('[data-cy="return-table-btn"]') as HTMLElement;
    expect(back).toBeTruthy();
    expect(row('Gondar').querySelector('[data-cy="join-table-btn"]')).toBeNull();
    back.click();
    fixture.detectChanges();

    expect(dialog()).toBeNull();
    expect(navigate).toHaveBeenCalledWith(['/game'], { queryParams: { tableId: 'g' } });
  });

  it('over the open tables, hands a watched table and a seat taken back to them', async () => {
    await setup(true);
    fixture.detectChanges();
    const picked = jest.fn();
    const joined = jest.fn();
    component.picked.subscribe(picked);
    component.joined.subscribe(joined);

    (row('Hawassa').querySelector('[data-cy="table-row-open"]') as HTMLElement).click();
    expect(picked).toHaveBeenCalledWith(tables[3]);

    component.joinTable(tables[0]);
    fixture.detectChanges();
    const seated = new Game();
    dialog().componentInstance.joined.emit(seated);

    expect(joined).toHaveBeenCalledWith({ table: tables[0], view: seated });
    expect(navigate).not.toHaveBeenCalled();
  });

  it('starts with the games, with nothing about the room above them', async () => {
    await setup();
    fixture.detectChanges();

    const lobby = fixture.nativeElement.querySelector('[data-cy="lobby-page"]') as HTMLElement;
    expect(lobby.firstElementChild!.classList).toContain('game-tabs');
    expect(lobby.querySelector('.room-strip')).toBeNull();
  });

  describe('on a phone', () => {
    const $ = (cy: string) => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`) as HTMLElement | null;
    const names = () => rows().map(r => r.querySelector('[data-cy="table-row-open"]')!.textContent!.trim());
    const tap = (cy: string) => {
      $(cy)!.click();
      fixture.detectChanges();
    };
    const choose = (cy: string) => {
      ($(cy) as HTMLInputElement).click();
      fixture.detectChanges();
    };

    async function onPhone(picker = false): Promise<void> {
      phone.set(true);
      await setup(picker);
      fixture.detectChanges();
    }

    /** The address names the filters page, as the router would say. */
    const showFilters = (open: boolean) => {
      fixture.componentRef.setInput('filters', open ? 'open' : undefined);
      fixture.detectChanges();
    };

    it('has a bar with the way back to the games, in place of the tabs and the filters', async () => {
      await onPhone();

      expect(fixture.nativeElement.querySelector('.bar-heading').textContent).toBe('Cash Games');
      expect(fixture.nativeElement.querySelector('.game-tabs')).toBeNull();
      expect(fixture.nativeElement.querySelector('.filter-bar')).toBeNull();
      expect($('table-sort')).toBeNull();

      const navigateByUrl = jest.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
      tap('page-back-btn');
      expect(navigateByUrl).toHaveBeenCalledWith('/lobby', { replaceUrl: false });
    });

    it('goes by buy-in, lowest first until turned round', async () => {
      await onPhone();

      expect(names()).toEqual(['Addis', 'Bahir Dar', 'Gondar', 'Hawassa']);
      expect($('buyin-order-btn')!.getAttribute('aria-label')).toBe('Lowest buy-in first');

      tap('buyin-order-btn');
      expect(names()).toEqual(['Hawassa', 'Addis', 'Bahir Dar', 'Gondar']);
      expect($('buyin-order-btn')!.getAttribute('aria-label')).toBe('Highest buy-in first');
    });

    it('searches from the bar, and stops when the search is closed', async () => {
      await onPhone();
      expect($('table-search')).toBeNull();
      expect($('table-count')!.textContent).toBe('4 tables');

      tap('search-btn');
      const box = $('table-search') as HTMLInputElement;
      expect(box).toBeTruthy();
      expect(fixture.nativeElement.querySelector('.bar-heading')).toBeNull();

      box.value = 'gon';
      box.dispatchEvent(new Event('input'));
      fixture.detectChanges();
      expect(names()).toEqual(['Gondar']);
      expect($('table-count')!.textContent).toBe('1 of 4 tables');

      // The arrow is out of the search before it is out of the page.
      tap('page-back-btn');
      expect(navigate).not.toHaveBeenCalled();
      expect($('table-search')).toBeNull();
      expect(names().length).toBe(4);
    });

    it('keeps the filters on a page of their own, at an address of its own', async () => {
      await onPhone();
      expect($('filters-page')).toBeNull();

      tap('filters-btn');
      expect(navigate).toHaveBeenCalledWith(['/tables'], { queryParams: { filters: 'open' } });

      showFilters(true);
      expect($('filters-page')).toBeTruthy();
      expect($('lobby-table')).toBeNull();

      choose('filter-stakes-low');
      expect($('filters-done-btn')!.textContent!.trim()).toBe('Show 1 of 4 tables');
      showFilters(false);
      expect(names()).toEqual(['Hawassa']);
      expect($('filters-in-use')).toBeTruthy();
    });

    it('filters by table size and by full and empty tables, and puts it all back', async () => {
      await onPhone();
      showFilters(true);

      choose('filter-seats-9');
      expect($('filters-done-btn')!.textContent!.trim()).toBe('No tables match');
      choose('filter-seats-6');
      choose('filter-full');
      expect(component.filteredTables().map(t => t.name)).not.toContain('Bahir Dar');
      choose('filter-empty');
      expect(component.showEmpty()).toBe(false);

      tap('filters-reset-btn');
      expect($('filters-done-btn')!.textContent!.trim()).toBe('Show 4 tables');
      expect(component.filtersActive()).toBe(false);
      expect(($('filters-reset-btn') as HTMLButtonElement).disabled).toBe(true);
    });

    it('resets the filters without stopping a search', async () => {
      await onPhone();
      component.search.set('gon');
      component.stakesFilter.set('low');
      component.resetFilters();

      expect(component.search()).toBe('gon');
      component.clearFilters();
      expect(component.search()).toBe('');
    });

    it('over the open tables, has no way back of its own and keeps the address to itself', async () => {
      await onPhone(true);
      expect($('page-back-btn')).toBeNull();

      tap('filters-btn');
      expect(navigate).not.toHaveBeenCalled();
      expect($('filters-page')).toBeTruthy();

      tap('filters-done-btn');
      expect($('filters-page')).toBeNull();
      expect(names().length).toBe(4);
    });
  });

  it('copes with the router setting its unused inputs to undefined', async () => {
    await setup();
    // What withComponentInputBinding does to inputs a route does not supply.
    fixture.componentRef.setInput('openIds', undefined);
    fixture.componentRef.setInput('picker', undefined);
    fixture.detectChanges();

    expect(rows().length).toBe(4);
    expect(component.isOpen(tables[0])).toBe(false);
  });
});
