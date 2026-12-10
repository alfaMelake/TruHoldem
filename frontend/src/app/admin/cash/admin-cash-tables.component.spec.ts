import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { AdminCashTablesComponent } from './admin-cash-tables.component';
import { AdminCashService } from '../../services/admin-cash.service';
import { CashTableRow } from '../../model/admin-cash';

function row(overrides: Partial<CashTableRow> = {}): CashTableRow {
  return {
    id: 't1', name: 'Addis 5/10', gameType: 'NLHE', moneyMode: 'REAL', pendingMoneyMode: null, active: true, acceptingPlayers: true,
    lobby: true, status: 'WAITING', smallBlind: 5, bigBlind: 10, minBuyIn: 400, maxBuyIn: 1000, maxSeats: 6, seated: 0,
    chipsInPlay: 0, handNumber: 0, handsPlayed: 120, rakeCollected: 15000, turnSeconds: 40, lastHandAt: null, createdAt: null,
    ownRakeRule: null, ...overrides,
  };
}

describe('AdminCashTablesComponent', () => {
  let fixture: ComponentFixture<AdminCashTablesComponent>;
  let api: { tables: jest.Mock; createTable: jest.Mock; updateTable: jest.Mock; setAvailability: jest.Mock };

  async function open(tables: CashTableRow[]): Promise<void> {
    api = {
      tables: jest.fn(() => of(tables)),
      createTable: jest.fn(() => of(row({ id: 't2', name: 'Bole 10/20' }))),
      updateTable: jest.fn(() => of(tables[0])),
      setAvailability: jest.fn(() => of({ ...tables[0], active: false })),
    };
    await TestBed.configureTestingModule({
      imports: [AdminCashTablesComponent],
      providers: [provideRouter([]), { provide: AdminCashService, useValue: api }],
    }).compileComponents();
    fixture = TestBed.createComponent(AdminCashTablesComponent);
    fixture.detectChanges();
  }

  afterEach(() => fixture.destroy());

  const el = (cy: string): HTMLElement | null => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`);
  function type(cy: string, value: string): void {
    const input = el(cy) as HTMLInputElement;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  it('lists each table with its stakes, rake and state', async () => {
    await open([row(), row({ id: 't3', name: 'Old table', active: false })]);
    const rows = fixture.nativeElement.querySelectorAll('[data-cy="admin-table-row"]');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('5/10');
    expect(rows[0].textContent).toContain('150.00');
    expect(rows[1].textContent).toContain('Out of service');
  });

  it('opens a table, leaving the buy-in range and clock to the platform’s defaults', async () => {
    await open([]);
    el('admin-table-new')!.click();
    fixture.detectChanges();
    await fixture.whenStable();
    type('admin-table-name', 'Bole 10/20');
    type('admin-table-sb', '10');
    type('admin-table-bb', '20');
    (el('admin-table-save') as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(api.createTable).toHaveBeenCalledWith({
      name: 'Bole 10/20', smallBlind: 10, bigBlind: 20, maxSeats: 6, minBuyInBb: null, maxBuyInBb: null, turnSeconds: null, reason: null,
    });
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('is open in the lobby');
  });

  it('will not save blinds that make no sense', async () => {
    await open([]);
    el('admin-table-new')!.click();
    fixture.detectChanges();
    await fixture.whenStable();
    type('admin-table-name', 'Odd');
    type('admin-table-sb', '20');
    type('admin-table-bb', '10');
    expect((el('admin-table-save') as HTMLButtonElement).disabled).toBe(true);
  });

  it('keeps the stakes of a table with players as they are', async () => {
    await open([row({ seated: 2 })]);
    el('admin-table-edit')!.click();
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Players are seated');
  });

  it('takes a table out of service only with a reason', async () => {
    await open([row({ seated: 2 })]);
    el('admin-table-deactivate')!.click();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(el('admin-confirm')?.textContent).toContain('The 2 seated play on');
    const button = el('admin-confirm-btn') as HTMLButtonElement;
    expect(button.disabled).toBe(true);
    const reason = el('admin-confirm-reason') as HTMLTextAreaElement;
    reason.value = 'Maintenance';
    reason.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    button.click();
    fixture.detectChanges();
    expect(api.setAvailability).toHaveBeenCalledWith('t1', { active: false }, 'Maintenance');
  });
});
