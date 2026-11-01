import { Component, input, output } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router, convertToParamMap } from '@angular/router';
import { BehaviorSubject } from 'rxjs';

import { Card } from '../../model/card';
import { AuthService } from '../../services/auth.service';
import { OpenTablesService, TableTabState } from '../../services/open-tables.service';
import { TablesComponent } from '../../tables/tables.component';
import { GameTableComponent } from '../game-table.component';
import { MultiTableComponent } from './multi-table.component';

/** Stands in for a live table: the tabs are what is under test here. */
@Component({ selector: 'app-game-table', standalone: true, template: '' })
class StubTableComponent {
  readonly tableId = input<string | null>(null);
  readonly hosted = input(false);
  readonly active = input(true);
  readonly closeTab = output<string | null>();
  askToLeave = jest.fn();
  openAddStack = jest.fn();
}

@Component({ selector: 'app-tables', standalone: true, template: '' })
class StubLobbyComponent {
  readonly picker = input(false);
  readonly openIds = input<readonly string[]>([]);
  readonly picked = output<unknown>();
}

describe('MultiTableComponent', () => {
  let fixture: ComponentFixture<MultiTableComponent>;
  let component: MultiTableComponent;
  let open: OpenTablesService;
  let navigate: jest.Mock;

  const cards: Card[] = [{ suit: 'HEARTS', value: 'ACE' }, { suit: 'SPADES', value: 'KING' }] as Card[];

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

  const tabs = () => Array.from(fixture.nativeElement.querySelectorAll('[data-cy="table-tab"]')) as HTMLElement[];

  beforeEach(async () => {
    localStorage.clear();
    navigate = jest.fn(() => Promise.resolve(true));

    await TestBed.configureTestingModule({
      imports: [MultiTableComponent],
      providers: [
        { provide: AuthService, useValue: { getCurrentUserValue: () => ({ username: 'alfa' }), currentUser$: new BehaviorSubject(null) } },
        { provide: Router, useValue: { navigate } },
        {
          provide: ActivatedRoute,
          useValue: {
            queryParamMap: new BehaviorSubject(convertToParamMap({ tableId: 't1' })),
            snapshot: { queryParamMap: convertToParamMap({ tableId: 't1' }) },
          },
        },
      ],
    })
      .overrideComponent(MultiTableComponent, {
        remove: { imports: [GameTableComponent, TablesComponent] },
        add: { imports: [StubTableComponent, StubLobbyComponent] },
      })
      .compileComponents();

    open = TestBed.inject(OpenTablesService);
    fixture = TestBed.createComponent(MultiTableComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
    open.open('t2', 'Bole');
    open.activate('t1');
    fixture.detectChanges();
  });

  afterEach(() => localStorage.clear());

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
    expect(tab.textContent).toContain('10 / 20');
  });

  it('marks a table where the player folded, and only that one', () => {
    open.report('t1', state({ folded: true, heroCards: cards }));
    open.report('t2', state({ name: 'Bole' }));
    fixture.detectChanges();

    expect(tabs()[0].classList).toContain('is-folded');
    expect(tabs()[1].classList).not.toContain('is-folded');
  });

  it("draws the turn ring from the server's time left, on a tab not on screen too", () => {
    open.report('t2', state({ name: 'Bole', heroTurn: true, turnSeconds: 30, turnEndsAt: Date.now() + 12_000 }));
    fixture.detectChanges();

    const ring = tabs()[1].querySelector('.mt-ring-time') as SVGElement;
    expect(ring).toBeTruthy();
    expect(ring.style.animationDuration).toBe('30000ms');
    // 18 of the 30 seconds were already gone, so it starts that far through.
    const delay = parseFloat(ring.style.animationDelay);
    expect(delay).toBeLessThanOrEqual(-17_900);
    expect(delay).toBeGreaterThanOrEqual(-18_100);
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

  it('refuses a seventh table with a notice, closing none', () => {
    for (let i = 3; i <= 6; i++) open.open('t' + i);
    fixture.detectChanges();

    component.addTable();
    fixture.detectChanges();

    expect(component.pickerOpen()).toBe(false);
    expect(fixture.nativeElement.querySelector('[data-cy="table-notice"]').textContent).toContain('6 tables');
    expect(open.count()).toBe(6);
  });

  it('closes a tab its table has finished with, and goes to the lobby after the last', () => {
    component.onTableClosed({ id: 't1', name: '' }, null);
    expect(open.tables().map(t => t.id)).toEqual(['t2']);
    expect(navigate).not.toHaveBeenCalledWith(['/tables']);

    component.onTableClosed({ id: 't2', name: '' }, 'This table was removed.');
    expect(navigate).toHaveBeenCalledWith(['/tables']);
  });
});
