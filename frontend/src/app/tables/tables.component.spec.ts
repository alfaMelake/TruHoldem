import { Component, input, output } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';
import { BehaviorSubject, of } from 'rxjs';

import { BuyInDialogComponent, BuyInTable } from '../game-table/buy-in-dialog/buy-in-dialog.component';
import { Game } from '../model/game';
import { AuthService } from '../services/auth.service';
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
        { provide: TableService, useValue: { listTables: () => of(tables) } },
        { provide: AuthService, useValue: { getCurrentUserValue: () => ({ username: 'alfa' }), currentUser$: new BehaviorSubject(null) } },
        provideRouter([]),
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

  it('lists the tables with no way to make or remove one', async () => {
    await setup();
    fixture.detectChanges();

    expect(rows().length).toBe(4);
    const page = fixture.nativeElement as HTMLElement;
    expect(page.textContent).not.toContain('New table');
    expect(page.querySelector('[data-cy="new-table-btn"]')).toBeNull();
    expect(page.querySelector('[data-cy="remove-table-btn"]')).toBeNull();
  });

  it('opens a table to watch from a click on its row, with no buy-in', async () => {
    await setup();
    fixture.detectChanges();

    (row('Addis').querySelector('.col-stakes') as HTMLElement).click();
    fixture.detectChanges();

    expect(navigate).toHaveBeenCalledWith(['/game'], { queryParams: { tableId: 'a' } });
    expect(dialog()).toBeNull();
  });

  it('opens the buy-in from Join Table, without the row also opening the table', async () => {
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

    row('Hawassa').click();
    expect(picked).toHaveBeenCalledWith(tables[3]);

    component.joinTable(tables[0]);
    fixture.detectChanges();
    const seated = new Game();
    dialog().componentInstance.joined.emit(seated);

    expect(joined).toHaveBeenCalledWith({ table: tables[0], view: seated });
    expect(navigate).not.toHaveBeenCalled();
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
