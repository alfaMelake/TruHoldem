import { Component, computed, forwardRef, input, output, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { ActivatedRoute, Router, convertToParamMap } from '@angular/router';
import { BehaviorSubject, Observable, Subject, of, throwError } from 'rxjs';

import { Card } from '../../model/card';
import { Game } from '../../model/game';
import { AuthService } from '../../services/auth.service';
import { OpenTablesService, TableTabState } from '../../services/open-tables.service';
import { GameSettingsService } from '../../services/game-settings.service';
import { MyTable, TableService, TableSummary } from '../../services/table.service';
import { TablesComponent } from '../../tables/tables.component';
import { BuyInDialogComponent, BuyInTable } from '../buy-in-dialog/buy-in-dialog.component';
import { GameTableComponent, TableInfo } from '../game-table.component';
import { MultiTableComponent } from './multi-table.component';

/**
 * Stands in for a live table: the tabs are what is under test here. Provided as the real
 * table too, so the header's query for the tables finds it.
 */
@Component({
  selector: 'app-game-table',
  standalone: true,
  template: '',
  providers: [{ provide: GameTableComponent, useExisting: forwardRef(() => StubTableComponent) }],
})
class StubTableComponent {
  readonly tableId = input<string | null>(null);
  readonly opening = signal(false);
  readonly hosted = input(false);
  readonly active = input(true);
  readonly closeTab = output<string | null>();
  askToLeave = jest.fn();
  openAddStack = jest.fn();
  adoptSeat = jest.fn();
  standUp = jest.fn();
  askToStandUp = jest.fn();
  leaveGame = jest.fn();
  readonly canStandUp = signal(true);
  readonly canAddMoney = signal(true);
  readonly tableInfo = computed<TableInfo>(() => ({
    name: `Table ${this.tableId()}`,
    game: "Texas Hold'em",
    potType: 'No Limit',
    format: 'Cash game',
    smallBlind: 10,
    bigBlind: 20,
    ante: 0,
    minBuyIn: 800,
    maxBuyIn: 2000,
    seated: 2,
    maxSeats: 6,
    turnSeconds: 30,
    awayMinutes: 5,
    status: 'Waiting for players',
  }));
}

@Component({ selector: 'app-tables', standalone: true, template: '' })
class StubLobbyComponent {
  readonly picker = input(false);
  readonly openIds = input<readonly string[]>([]);
  readonly picked = output<unknown>();
  readonly joined = output<unknown>();
}

@Component({ selector: 'app-buy-in-dialog', standalone: true, template: '' })
class StubBuyInDialogComponent {
  readonly table = input.required<BuyInTable>();
  readonly seat = input<number | null>(null);
  readonly heading = input('Buy in');
  readonly joined = output<Game>();
  readonly closed = output<void>();
  readonly seatTaken = output<void>();
}

interface Setup {
  /** The address's table. */
  tableId?: string | null;
  /** False for the page the browser loaded -- a reload -- rather than one reached in the app. */
  navigated?: boolean;
  /** What the server says the player is seated at; an Error when it cannot be asked. */
  seated?: string[] | Error;
  /** The server's answer as to where the player is seated, when the test is to give it. */
  answer?: Observable<MyTable[]>;
  /** Tabs saved from before the page loaded. */
  saved?: { tables: { id: string; name: string; seated?: boolean }[]; activeId: string | null };
}

describe('MultiTableComponent', () => {
  let fixture: ComponentFixture<MultiTableComponent>;
  let component: MultiTableComponent;
  let open: OpenTablesService;
  let navigate: jest.Mock;
  let quickJoin: jest.Mock;
  let myTables: jest.Mock;

  const cards: Card[] = [{ suit: 'HEARTS', value: 'ACE' }, { suit: 'SPADES', value: 'KING' }] as Card[];

  const state = (overrides: Partial<TableTabState> = {}): TableTabState => ({
    name: 'Addis',
    stakes: '25 / 50',
    seated: true,
    heroCards: [],
    heroTurn: false,
    turnEndsAt: null,
    turnSeconds: null,
    straddle: false,
    folded: false,
    unreadChat: 0,
    ...overrides,
  });

  const summary = (id: string, name = 'Bole'): TableSummary => ({
    id, name, status: 'WAITING', seatedPlayers: 2, maxSeats: 6, openSeats: 4, joinable: true,
    smallBlind: 10, bigBlind: 20, handNumber: 0, currentPot: 0, createdAt: '', playerNames: ['a', 'b'],
  });

  const tabs = () => Array.from(fixture.nativeElement.querySelectorAll('[data-cy="table-tab"]')) as HTMLElement[];
  const el = (cy: string) => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`) as HTMLElement | null;

  async function setup(options: Setup = {}): Promise<void> {
    const { tableId = 't1', navigated = true, seated = [], saved, answer } = options;
    localStorage.clear();
    if (saved) localStorage.setItem('truholdem.open-tables.alfa', JSON.stringify(saved));
    navigate = jest.fn(() => Promise.resolve(true));
    quickJoin = jest.fn();
    myTables = jest.fn((): Observable<MyTable[]> => answer ?? (seated instanceof Error
      ? throwError(() => seated)
      : of(seated.map(id => ({ id }) as MyTable))));

    const params = convertToParamMap(tableId ? { tableId } : {});
    await TestBed.configureTestingModule({
      imports: [MultiTableComponent],
      providers: [
        { provide: AuthService, useValue: { getCurrentUserValue: () => ({ username: 'alfa' }), currentUser$: new BehaviorSubject(null) } },
        { provide: Router, useValue: { navigate, navigated } },
        { provide: ActivatedRoute, useValue: { queryParamMap: new BehaviorSubject(params), snapshot: { queryParamMap: params } } },
        { provide: TableService, useValue: { myTables, quickJoin } },
      ],
    })
      .overrideComponent(MultiTableComponent, {
        remove: { imports: [GameTableComponent, TablesComponent, BuyInDialogComponent] },
        add: { imports: [StubTableComponent, StubLobbyComponent, StubBuyInDialogComponent] },
      })
      .compileComponents();

    open = TestBed.inject(OpenTablesService);
    fixture = TestBed.createComponent(MultiTableComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  }

  afterEach(() => localStorage.clear());

  describe('Show Table On Your Turn', () => {
    beforeEach(async () => {
      await setup();
      open.open('t2', 'Bole');
      open.open('t3', 'Adama');
      open.activate('t1');
      fixture.detectChanges();
    });

    const turn = (id: string, endsIn: number) =>
      open.report(id, state({ heroTurn: true, turnSeconds: 40, turnEndsAt: Date.now() + endsIn }));
    const done = (id: string) => open.report(id, state({ heroTurn: false }));
    const settle = () => {
      fixture.detectChanges();
      TestBed.tick();
    };

    it('brings the table where it is your turn on screen', () => {
      turn('t2', 30_000);
      settle();
      expect(open.activeId()).toBe('t2');
    });

    it('waits while you are deciding on the table in front of you, then shows the next', () => {
      turn('t1', 30_000);
      settle();
      turn('t3', 20_000);
      settle();
      expect(open.activeId()).toBe('t1');

      done('t1');
      settle();
      expect(open.activeId()).toBe('t3');
    });

    it('shows each turn once: looking elsewhere while it waits is left alone', () => {
      turn('t2', 30_000);
      settle();
      open.activate('t1');
      done('t3');
      settle();
      expect(open.activeId()).toBe('t1');
    });

    it('stays put with the box unticked', () => {
      TestBed.inject(GameSettingsService).update({ showTableOnTurn: false });
      turn('t2', 30_000);
      settle();
      expect(open.activeId()).toBe('t1');
    });
  });

  describe('tabs', () => {
    beforeEach(async () => {
      await setup();
      open.open('t2', 'Bole');
      open.activate('t1');
      fixture.detectChanges();
    });

    it('draws a tab for every open table, the one on screen marked', () => {
      expect(tabs().length).toBe(2);
      expect(tabs()[0].classList).toContain('is-active');
      expect(fixture.nativeElement.querySelectorAll('app-game-table').length).toBe(2);
    });

    it("shows the player's own two cards in a table's tab, with its stakes", () => {
      open.report('t2', state({ name: 'Bole', stakes: '10 / 20', heroCards: cards }));
      fixture.detectChanges();

      const tab = tabs()[1];
      expect(tab.querySelectorAll('app-playing-card').length).toBe(2);
      expect(tab.textContent).toContain('10/20');
    });

    it('shortens the stakes to fit the tab, and keeps them whole in its name', () => {
      const shown = (stakes: string) => {
        open.report('t2', state({ name: 'Bole', stakes }));
        fixture.detectChanges();
        return tabs()[1].textContent!.trim();
      };

      expect(shown('25 / 50')).toBe('25/50');
      expect(shown('500 / 1000')).toBe('500/1K');
      expect(shown('2500 / 5000')).toBe('2.5K/5K');
      expect(shown('1250 / 2500')).toBe('1.25K/2.5K');
      expect(shown('1000000 / 2000000')).toBe('1M/2M');
      expect(tabs()[1].title).toContain('1000000 / 2000000');
    });

    it('marks a table where the player folded, and only that one', () => {
      open.report('t1', state({ folded: true, heroCards: cards }));
      open.report('t2', state({ name: 'Bole' }));
      fixture.detectChanges();

      expect(tabs()[0].classList).toContain('is-folded');
      expect(tabs()[1].classList).not.toContain('is-folded');
    });

    /** The ring's two stages at a tab: the purple one, if it has one, and the red one. */
    const stages = (tab: HTMLElement) => {
      const purple = tab.querySelector('.mt-ring-time:not(.is-final)') as SVGElement | null;
      const red = tab.querySelector('.mt-ring-time.is-final') as SVGElement;
      const timing = (el: SVGElement | null) =>
        el && { duration: el.style.animationDuration, delay: parseFloat(el.style.animationDelay) };
      return { purple: timing(purple), red: timing(red)! };
    };

    it("draws the turn ring from the server's time left, on a tab not on screen too", () => {
      open.report('t2', state({ name: 'Bole', heroTurn: true, turnSeconds: 40, turnEndsAt: Date.now() + 35_000 }));
      fixture.detectChanges();

      const { purple, red } = stages(tabs()[1]);
      // Purple over the first ten seconds, five of them already gone...
      expect(purple!.duration).toBe('10000ms');
      expect(purple!.delay).toBeLessThanOrEqual(-4_900);
      expect(purple!.delay).toBeGreaterThanOrEqual(-5_100);
      // ...then red over the last thirty, starting when the purple runs out.
      expect(red.duration).toBe('30000ms');
      expect(red.delay).toBeGreaterThanOrEqual(4_900);
      expect(red.delay).toBeLessThanOrEqual(5_100);
    });

    it('starts the ring in its red stage when the purple one has already run out', () => {
      open.report('t1', state({ heroTurn: true, turnSeconds: 40, turnEndsAt: Date.now() + 12_000 }));
      fixture.detectChanges();

      const { purple, red } = stages(tabs()[0]);
      // 28 of the 40 seconds were gone: the purple stage is over, and 18 of the red's 30.
      expect(purple!.delay).toBeLessThanOrEqual(-27_900);
      expect(red.delay).toBeLessThanOrEqual(-17_900);
      expect(red.delay).toBeGreaterThanOrEqual(-18_100);
    });

    it('draws a straddle decision all in purple, over its five seconds', () => {
      open.report('t1', state({ heroTurn: true, straddle: true, turnSeconds: 5, turnEndsAt: Date.now() + 4_000 }));
      fixture.detectChanges();

      const { purple, red } = stages(tabs()[0]);
      expect(purple!.duration).toBe('5000ms');
      expect(purple!.delay).toBeLessThanOrEqual(-900);
      expect(purple!.delay).toBeGreaterThanOrEqual(-1_100);
      expect(red).toBeNull();
    });

    it('draws a turn no longer than the red stage in red throughout', () => {
      open.report('t1', state({ heroTurn: true, turnSeconds: 5, turnEndsAt: Date.now() + 5_000 }));
      fixture.detectChanges();

      const { purple, red } = stages(tabs()[0]);
      expect(purple).toBeNull();
      expect(red.duration).toBe('5000ms');
    });

    it('keeps a ring running through redraws, and starts a new one for a new deadline', () => {
      const endsAt = Date.now() + 20_000;
      open.report('t1', state({ heroTurn: true, turnSeconds: 30, turnEndsAt: endsAt }));
      fixture.detectChanges();
      const first = tabs()[0].querySelector('.mt-ring');

      // Something else at the table changes; the deadline does not.
      open.report('t1', state({ heroTurn: true, turnSeconds: 30, turnEndsAt: endsAt + 40, unreadChat: 1 }));
      fixture.detectChanges();
      expect(tabs()[0].querySelector('.mt-ring')).toBe(first);

      // The server resets the clock.
      open.report('t1', state({ heroTurn: true, turnSeconds: 30, turnEndsAt: endsAt + 10_000 }));
      fixture.detectChanges();
      expect(tabs()[0].querySelector('.mt-ring')).not.toBe(first);
    });

    it('draws no ring when the player is not on the clock', () => {
      open.report('t1', state({ heroTurn: false }));
      fixture.detectChanges();
      expect(tabs()[0].querySelector('.mt-ring')).toBeNull();
    });

    it('switches tables by swiping sideways on the felt, and not elsewhere', () => {
      const felt = document.createElement('div');
      felt.className = 'table-stage';
      fixture.nativeElement.appendChild(felt);
      const touch = (x: number) => ({ clientX: x, clientY: 300 }) as Touch;
      const swipe = (target: Element, from: number, to: number) => {
        component.onTouchStart({ target, touches: [touch(from)] } as unknown as TouchEvent);
        component.onTouchEnd({ changedTouches: [touch(to)] } as unknown as TouchEvent);
      };

      swipe(felt, 300, 100);
      expect(open.activeId()).toBe('t2');

      swipe(felt, 100, 300);
      expect(open.activeId()).toBe('t1');

      const chat = document.createElement('app-table-chat');
      felt.appendChild(chat);
      swipe(chat, 300, 100);
      expect(open.activeId()).toBe('t1');
    });

    it('closes a tab its table has finished with, and goes to the lobby after the last', () => {
      component.onTableClosed({ id: 't1', name: '' }, null);
      expect(open.tables().map(t => t.id)).toEqual(['t2']);
      expect(navigate).not.toHaveBeenCalledWith(['/tables']);

      component.onTableClosed({ id: 't2', name: '' }, 'This table was removed.');
      expect(navigate).toHaveBeenCalledWith(['/tables']);
    });
  });

  describe('the loading screen', () => {
    const stub = (id: string): StubTableComponent => fixture.debugElement
      .queryAll(By.directive(StubTableComponent))
      .map(d => d.componentInstance as StubTableComponent)
      .find(t => t.tableId() === id)!;

    it('covers the page while the table on screen is on its way, and not while another is', async () => {
      await setup();
      open.open('t2', 'Bole');
      fixture.detectChanges();
      expect(el('loading-overlay')).toBeNull();

      stub('t2').opening.set(true);
      fixture.detectChanges();
      expect(el('loading-overlay')).toBeTruthy();

      open.activate('t1');
      fixture.detectChanges();
      expect(el('loading-overlay')).toBeNull();
    });

    it('covers it while the tables are being put back after a reload', async () => {
      // The server is still to say where the player is seated.
      const answer = new Subject<MyTable[]>();
      await setup({ navigated: false, saved: { tables: [{ id: 't1', name: 'Addis', seated: true }], activeId: 't1' }, answer });
      expect(el('loading-overlay')!.textContent).toContain('Opening your tables');

      answer.next([{ id: 't1' } as MyTable]);
      fixture.detectChanges();
      expect(el('loading-overlay')).toBeNull();
    });

    it('is not there when there is no table to wait for', async () => {
      await setup({ tableId: null });
      expect(el('loading-overlay')).toBeNull();
    });
  });

  describe('after a reload', () => {
    it('reopens the tables the player is seated at, and not one they were watching', async () => {
      await setup({
        navigated: false,
        tableId: 'watched',
        seated: ['s1', 's2'],
        saved: { tables: [{ id: 's1', name: 'Addis' }, { id: 'watched', name: 'Bole' }, { id: 's2', name: 'Axum' }], activeId: 'watched' },
      });

      expect(open.tables().map(t => t.id)).toEqual(['s1', 's2']);
      expect(open.activeId()).toBe('s1');
      // The address moves off the watched table rather than opening it again.
      expect(navigate).toHaveBeenCalledWith([], expect.objectContaining({ queryParams: { tableId: 's1' }, replaceUrl: true }));
    });

    it('goes back to the lobby when the reload leaves no seat to return to', async () => {
      await setup({
        navigated: false,
        tableId: 'watched',
        seated: [],
        saved: { tables: [{ id: 'watched', name: 'Bole' }], activeId: 'watched' },
      });

      expect(open.count()).toBe(0);
      expect(navigate).toHaveBeenCalledWith(['/tables'], { replaceUrl: true });
    });

    it('reopens a table the address names when the player is seated there', async () => {
      await setup({ navigated: false, tableId: 's9', seated: ['s9'] });

      expect(open.tables().map(t => t.id)).toEqual(['s9']);
      expect(open.activeId()).toBe('s9');
    });

    it('keeps the tables last known to be seated when the server cannot be asked', async () => {
      await setup({
        navigated: false,
        tableId: null,
        seated: new Error('offline'),
        saved: {
          tables: [{ id: 's1', name: 'Addis', seated: true }, { id: 'w1', name: 'Bole', seated: false }],
          activeId: 'w1',
        },
      });

      expect(open.tables().map(t => t.id)).toEqual(['s1']);
    });

    it('still opens a table chosen in the lobby to watch, on the first visit since the reload', async () => {
      await setup({ navigated: true, tableId: 'watch-me', seated: [] });

      expect(myTables).toHaveBeenCalled();
      expect(open.tables().map(t => t.id)).toEqual(['watch-me']);
    });
  });

  describe('the plus button', () => {
    beforeEach(async () => {
      await setup();
      fixture.detectChanges();
    });

    const plus = () => el('add-table-btn') as HTMLButtonElement;

    it('goes back to the lobby from the home button, leaving the tables open', () => {
      const tables = tabs().length;
      expect(tables).toBeGreaterThan(0);

      const home = el('home-btn')!;
      expect(home.getAttribute('aria-label')).toBe('Back to lobby');
      home.click();
      fixture.detectChanges();

      expect(navigate).toHaveBeenCalledWith(['/tables']);
      expect(open.count()).toBe(tables);
    });

    it('offers Quick Join and the lobby, from a dropdown inside the header', () => {
      plus().click();
      fixture.detectChanges();

      const menu = el('add-table-menu')!;
      expect(menu).toBeTruthy();
      expect(menu.textContent).toContain('Quick Join');
      expect(menu.textContent).toContain('Open Lobby');
      expect(parseFloat(menu.style.left)).toBeGreaterThanOrEqual(8);

      plus().click();
      fixture.detectChanges();
      expect(el('add-table-menu')).toBeNull();
    });

    it('opens the lobby over the tables', () => {
      plus().click();
      fixture.detectChanges();
      el('open-lobby-btn')!.click();
      fixture.detectChanges();

      expect(component.pickerOpen()).toBe(true);
      expect(el('table-picker')).toBeTruthy();
    });

    it('Quick Join asks for a table like the one on screen, and opens its buy-in', () => {
      quickJoin.mockReturnValue(of(summary('q1', 'Gondar')));
      plus().click();
      fixture.detectChanges();
      el('quick-join-btn')!.click();
      fixture.detectChanges();

      expect(quickJoin).toHaveBeenCalledWith('t1');
      const dialog = fixture.debugElement.query(By.directive(StubBuyInDialogComponent));
      expect(dialog).toBeTruthy();
      expect(dialog.componentInstance.table().id).toBe('q1');
      // Nobody is seated, and nothing opened, until the buy-in is confirmed.
      expect(open.tables().map(t => t.id)).toEqual(['t1']);
    });

    it('once the buy-in is confirmed, puts the table on screen with the player in their seat', () => {
      quickJoin.mockReturnValue(of(summary('q1', 'Gondar')));
      component.quickJoin();
      fixture.detectChanges();

      const dialog = fixture.debugElement.query(By.directive(StubBuyInDialogComponent));
      dialog.componentInstance.joined.emit(new Game());
      fixture.detectChanges();

      expect(open.tables().map(t => t.id)).toEqual(['t1', 'q1']);
      expect(open.activeId()).toBe('q1');
      expect(fixture.debugElement.query(By.directive(StubBuyInDialogComponent))).toBeNull();
    });

    it('seats a table already open to watch straight away', () => {
      open.open('q1', 'Gondar');
      open.activate('t1');
      fixture.detectChanges();
      quickJoin.mockReturnValue(of(summary('q1', 'Gondar')));
      component.quickJoin();
      fixture.detectChanges();

      const seated = new Game();
      fixture.debugElement.query(By.directive(StubBuyInDialogComponent)).componentInstance.joined.emit(seated);

      const view = fixture.debugElement.queryAll(By.directive(StubTableComponent))
        .map(d => d.componentInstance as StubTableComponent)
        .find(v => v.tableId() === 'q1')!;
      expect(view.adoptSeat).toHaveBeenCalledWith(seated);
      expect(open.activeId()).toBe('q1');
    });

    it('says so when no table has a free seat', () => {
      quickJoin.mockReturnValue(of(null));
      component.quickJoin();
      fixture.detectChanges();

      expect(el('table-notice')!.textContent).toContain('No table has a free seat');
      expect(fixture.debugElement.query(By.directive(StubBuyInDialogComponent))).toBeNull();
    });

    it('refuses a seventh table with a notice, closing none', () => {
      for (let i = 2; i <= 6; i++) open.open('t' + i);
      fixture.detectChanges();

      plus().click();
      fixture.detectChanges();

      expect(el('add-table-menu')).toBeNull();
      expect(component.pickerOpen()).toBe(false);
      expect(el('table-notice')!.textContent).toContain('6 tables');
      expect(open.count()).toBe(6);
    });
  });

  describe('the table menu', () => {
    const item = (cy: string) => document.body.querySelector(`[data-cy="${cy}"]`) as HTMLElement | null;
    const view = () => fixture.debugElement.queryAll(By.directive(StubTableComponent))
      .map(d => d.componentInstance as StubTableComponent)
      .find(v => v.tableId() === 't1')!;
    const openMenu = () => {
      el('table-menu-btn')!.click();
      fixture.detectChanges();
    };
    const press = (cy: string) => {
      item(cy)!.click();
      fixture.detectChanges();
    };

    beforeEach(async () => setup());

    it('slides out over the whole page with its seven items, in order', () => {
      openMenu();
      const drawer = item('table-menu')!;
      expect(drawer.parentElement).toBe(document.body);
      const names = Array.from(drawer.querySelectorAll('.mt-drawer-item')).map(e => e.textContent!.trim());
      expect(names).toEqual(['Stand Up', 'Leave Game', 'Add Money To Table', 'Replay', 'Table Settings', 'Settings', 'Back To Lobby']);
      expect(item('menu-settings')!.querySelector('.mt-drawer-chevron')).toBeTruthy();
    });

    it('stands up and adds money through the table on screen, and closes', () => {
      openMenu();
      press('menu-stand-up');
      // The table asks first; standing up waits for its yes.
      expect(view().askToStandUp).toHaveBeenCalled();
      expect(view().standUp).not.toHaveBeenCalled();
      expect(item('table-menu')).toBeNull();

      openMenu();
      press('menu-add-money');
      expect(view().openAddStack).toHaveBeenCalled();
    });

    it('fades Stand Up without a seat and Add Money with a full stack, which then do nothing', () => {
      view().canStandUp.set(false);
      view().canAddMoney.set(false);
      openMenu();
      expect(item('menu-stand-up')!.classList).toContain('is-off');
      expect(item('menu-add-money')!.getAttribute('aria-disabled')).toBe('true');

      press('menu-stand-up');
      press('menu-add-money');
      expect(view().askToStandUp).not.toHaveBeenCalled();
      expect(view().openAddStack).not.toHaveBeenCalled();
      expect(item('table-menu')).toBeTruthy();
    });

    it('leaves the game through the table, which asks first from a seat', () => {
      openMenu();
      press('leave-table-btn');
      expect(view().leaveGame).toHaveBeenCalled();
    });

    it('goes back to the lobby like the home button', () => {
      openMenu();
      press('lobby-btn');
      expect(navigate).toHaveBeenCalledWith(['/tables']);
    });

    it('opens the Settings sheet on Table settings from Table Settings, and its arrow goes back to the menu', () => {
      openMenu();
      press('menu-table-settings');
      expect(navigate).not.toHaveBeenCalled();
      expect(item('table-menu')).toBeNull();
      expect(item('table-settings-sheet')!.parentElement).toBe(document.body);
      expect(item('ts-section-btn')!.textContent).toContain('Table Settings');
      expect(item('ts-table-page')).toBeTruthy();

      press('ts-back-btn');
      expect(item('table-settings-sheet')).toBeNull();
      // Back on the menu's own list, where Table Settings was.
      expect(item('menu-stand-up')).toBeTruthy();
    });

    it('keeps Replay, which does nothing yet', () => {
      openMenu();
      press('menu-replay');
      expect(navigate).not.toHaveBeenCalled();
      expect(item('table-menu')).toBeTruthy();
    });

    it('opens Settings as a page of its own in the panel, with the way back on top', () => {
      openMenu();
      press('menu-settings');

      expect(item('menu-stand-up')).toBeNull();
      const page = item('table-menu-settings')!;
      expect(page.closest('[data-cy="table-menu"]')).toBeTruthy();
      expect(item('menu-settings-back')!.textContent!.trim()).toBe('Settings');
      // The arrow back, drawn as a shaft with a head.
      expect(item('menu-settings-back')!.querySelector('.mt-drawer-back-icon path')!.getAttribute('d'))
        .toContain('h21.2');
      const names = Array.from(page.querySelectorAll('.mt-drawer-item')).map(e => e.textContent!.trim());
      expect(names).toEqual([
        "Table's Skins", 'Shortcut Buttons Settings', 'Sound Settings', 'Chat Settings', 'Auto Buy-In And Auto Rebuy',
      ]);
      expect(page.querySelectorAll('.mt-drawer-item .mt-drawer-chevron').length).toBe(5);
    });

    it("opens the Settings sheet from Settings' items, each on the page it names", () => {
      const pages: [string, string][] = [
        ['setting-skins', 'Table themes'],
        ['setting-shortcuts', 'Rates slider'],
        ['setting-sound', 'Sound Settings'],
        ['setting-chat', 'Chat settings'],
        ['setting-auto-rebuy', 'Buy-in & Rebuy'],
      ];
      for (const [cy, title] of pages) {
        openMenu();
        press('menu-settings');
        press(cy);
        expect(item('table-menu')).toBeNull();
        expect(item('ts-section-btn')!.textContent).toContain(title);
        press('ts-close-btn');
        expect(item('table-settings-sheet')).toBeNull();
      }
      expect(navigate).not.toHaveBeenCalled();
    });

    it("goes back from the sheet to Settings' list in the menu", () => {
      openMenu();
      press('menu-settings');
      press('setting-chat');
      press('ts-back-btn');
      expect(item('table-settings-sheet')).toBeNull();
      expect(item('table-menu-settings')).toBeTruthy();

      press('menu-settings-back');
      expect(item('table-menu-settings')).toBeNull();
      expect(item('menu-stand-up')).toBeTruthy();
    });

    it('opens on its own list again after closing from Settings', () => {
      openMenu();
      press('menu-settings');
      press('table-menu-scrim');
      expect(item('table-menu')).toBeNull();

      openMenu();
      expect(item('menu-stand-up')).toBeTruthy();
      expect(item('table-menu-settings')).toBeNull();
    });

    it('closes on the dimmed page beside it, or on Escape, and is gone from the page with it', () => {
      openMenu();
      press('table-menu-scrim');
      expect(item('table-menu')).toBeNull();
      expect(item('table-menu-scrim')).toBeNull();

      openMenu();
      document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
      fixture.detectChanges();
      expect(item('table-menu')).toBeNull();
    });
  });

  describe('the information panel', () => {
    beforeEach(async () => {
      await setup();
      open.open('t2', 'Bole');
      open.activate('t1');
      fixture.detectChanges();
    });

    it("slides out the particulars of the table on screen, and follows a switch of table", () => {
      el('table-info-btn')!.click();
      fixture.detectChanges();

      expect(el('table-info-panel')).toBeTruthy();
      expect(el('info-name')!.textContent).toContain('Table t1');
      expect(el('info-stakes')!.textContent).toContain('10 / 20');
      expect(el('info-min-buyin')!.textContent).toContain('800');
      expect(el('info-max-buyin')!.textContent).toContain('2,000');
      expect(el('info-seats')!.textContent).toContain('6');

      tabs()[1].click();
      fixture.detectChanges();
      expect(el('table-info-panel')).toBeTruthy();
      expect(el('info-name')!.textContent).toContain('Table t2');
    });

    it('closes from its own button, a click beside it, or Escape', () => {
      const openInfo = () => {
        el('table-info-btn')!.click();
        fixture.detectChanges();
        expect(el('table-info-panel')).toBeTruthy();
      };

      openInfo();
      el('close-table-info-btn')!.click();
      fixture.detectChanges();
      expect(el('table-info-panel')).toBeNull();

      openInfo();
      el('table-info-backdrop')!.click();
      fixture.detectChanges();
      expect(el('table-info-panel')).toBeNull();

      openInfo();
      document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
      fixture.detectChanges();
      expect(el('table-info-panel')).toBeNull();
    });
  });
});
