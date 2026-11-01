import { TestBed } from '@angular/core/testing';
import { BehaviorSubject } from 'rxjs';

import { AuthService } from './auth.service';
import { MAX_OPEN_TABLES, OpenTablesService, TableTabState } from './open-tables.service';

describe('OpenTablesService', () => {
  let service: OpenTablesService;
  let user: { username: string } | null;

  const state = (overrides: Partial<TableTabState> = {}): TableTabState => ({
    name: 'Addis',
    stakes: '25 / 50',
    seated: true,
    heroCards: [],
    heroTurn: false,
    turnEndsAt: null,
    turnSeconds: null,
    folded: false,
    unreadChat: 0,
    ...overrides,
  });

  const fresh = () => {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      providers: [
        OpenTablesService,
        { provide: AuthService, useValue: { getCurrentUserValue: () => user, currentUser$: new BehaviorSubject(user) } },
      ],
    });
    return TestBed.inject(OpenTablesService);
  };

  beforeEach(() => {
    localStorage.clear();
    user = { username: 'Alfa' };
    service = fresh();
  });

  afterEach(() => localStorage.clear());

  it('opens a table and puts it on screen', () => {
    expect(service.open('t1', 'Addis')).toBe('opened');
    expect(service.tables().map(t => t.id)).toEqual(['t1']);
    expect(service.activeId()).toBe('t1');
  });

  it('shows a table that is already open rather than opening it twice', () => {
    service.open('t1');
    service.open('t2');

    expect(service.open('t1')).toBe('shown');
    expect(service.tables().length).toBe(2);
    expect(service.activeId()).toBe('t1');
  });

  it(`refuses a seventh table without closing any of the ${MAX_OPEN_TABLES}`, () => {
    for (let i = 1; i <= MAX_OPEN_TABLES; i++) service.open('t' + i);

    expect(service.isFull()).toBe(true);
    expect(service.open('t7')).toBe('full');
    expect(service.tables().map(t => t.id)).toEqual(['t1', 't2', 't3', 't4', 't5', 't6']);
    expect(service.activeId()).toBe('t6');
  });

  it('closing a table puts its neighbour on screen and makes room for another', () => {
    for (let i = 1; i <= MAX_OPEN_TABLES; i++) service.open('t' + i);
    service.activate('t3');

    service.close('t3');

    expect(service.tables().map(t => t.id)).toEqual(['t1', 't2', 't4', 't5', 't6']);
    expect(service.activeId()).toBe('t4');
    expect(service.open('t7')).toBe('opened');
  });

  it('steps through the tabs both ways, wrapping round', () => {
    service.open('t1');
    service.open('t2');
    service.open('t3');

    service.step(1);
    expect(service.activeId()).toBe('t1');
    service.step(-1);
    expect(service.activeId()).toBe('t3');
    service.step(-1);
    expect(service.activeId()).toBe('t2');
  });

  it('keeps each table\'s tab state apart, and names the tab after the table', () => {
    service.open('t1', '');
    service.open('t2', '');

    service.report('t1', state({ name: 'Addis', folded: true }));
    service.report('t2', state({ name: 'Bole', heroTurn: true }));

    expect(service.states().get('t1')!.folded).toBe(true);
    expect(service.states().get('t1')!.heroTurn).toBe(false);
    expect(service.states().get('t2')!.heroTurn).toBe(true);
    expect(service.tables().map(t => t.name)).toEqual(['Addis', 'Bole']);
  });

  it('ignores a report from a table that is not open', () => {
    service.report('ghost', state());
    expect(service.states().size).toBe(0);
  });

  it('brings back the same tables, and the same one on screen, after a refresh', () => {
    service.open('t1', 'Addis');
    service.open('t2', 'Bole');
    service.open('t3', 'Piassa');
    service.activate('t2');

    const after = fresh();
    after.restore();

    expect(after.tables().map(t => t.id)).toEqual(['t1', 't2', 't3']);
    expect(after.activeId()).toBe('t2');
    expect(after.hasSaved()).toBe(true);
  });

  it("keeps one account's tables apart from another's", () => {
    service.open('t1');

    user = { username: 'Somebody' };
    const other = fresh();
    other.restore();

    expect(other.tables()).toEqual([]);
    expect(other.hasSaved()).toBe(false);
  });
});
