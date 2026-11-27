import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
import { of, throwError } from 'rxjs';

import { By } from '@angular/platform-browser';

import { AdminTournamentDetailComponent } from './admin-tournament-detail.component';
import { AdminConfirmDialogComponent } from './admin-confirm-dialog.component';
import { AdminTournamentService } from '../services/admin-tournament.service';
import { AdminEntry, AdminTable, AdminTournamentDetail } from '../model/tournament';
import { detail } from '../tournament/testing/tournament-fixtures';

describe('AdminTournamentDetailComponent', () => {
  let fixture: ComponentFixture<AdminTournamentDetailComponent>;
  let component: AdminTournamentDetailComponent;
  let api: Record<string, jest.Mock>;

  const entry = (name: string, overrides: Partial<AdminEntry> = {}): AdminEntry => ({
    entryId: `entry-${name}`, playerId: `player-${name}`, playerName: name, entryNumber: 1, status: 'PLAYING',
    chips: 1500, pendingChips: 0, tableNumber: 1, finishPosition: null, prizeWon: 0, prizeWithheld: 0, rebuysUsed: 0,
    addOnsUsed: 0, timeBankSeconds: 30, bustedAt: null, disqualifiedReason: null, registeredAt: '2026-11-01T10:00:00Z',
    ...overrides,
  });

  const table = (overrides: Partial<AdminTable> = {}): AdminTable => ({
    tableId: 'table-1', gameId: 'game-1', tableNumber: 1, finalTable: false, tableStatus: 'RUNNING', handNumber: 12,
    phase: 'FLOP', pot: 300, buttonSeat: 2, deadButton: true, smallBlind: 50, bigBlind: 100, ante: 100,
    seats: [{ playerId: 'player-Ann', playerName: 'Ann', seat: 0, chips: 1400, bet: 100, folded: false, allIn: false,
      sittingOut: false, toAct: true, timeBankSeconds: 30, consecutiveTimeouts: 0 }],
    ...overrides,
  });

  const adminDetail = (overrides: Partial<AdminTournamentDetail> = {}): AdminTournamentDetail => ({
    tournament: detail({ status: 'RUNNING' }),
    entries: [entry('Ann'), entry('Bob')],
    waitlist: [],
    tables: [table()],
    integrity: { chipsExpected: 3000, chipsAccountedFor: 3000, prizePool: 200, prizesAwarded: 0, fieldFinal: false,
      duplicatePlaces: [], missingPlaces: [], ok: true },
    events: [{ sequence: 3, type: 'LEVEL_UP', data: '{"level":2}', createdAt: '2026-11-01T10:15:00Z' }],
    audit: [],
    ...overrides,
  });

  const el = (cy: string): HTMLElement | null => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`);
  const click = (cy: string) => { el(cy)!.click(); fixture.detectChanges(); };

  const create = async (d: AdminTournamentDetail) => {
    api = {
      detail: jest.fn().mockReturnValue(of(d)),
      events: jest.fn().mockReturnValue(of([])),
      pause: jest.fn().mockReturnValue(of(undefined)),
      cancel: jest.fn().mockReturnValue(of(undefined)),
      disqualify: jest.fn().mockReturnValue(of(undefined)),
      transferChips: jest.fn().mockReturnValue(of(undefined)),
      voidHand: jest.fn().mockReturnValue(of(undefined)),
      extendLateRegistration: jest.fn().mockReturnValue(of(undefined)),
      start: jest.fn().mockReturnValue(of(undefined)),
      removeEntry: jest.fn().mockReturnValue(of(undefined)),
    };
    await TestBed.configureTestingModule({
      imports: [AdminTournamentDetailComponent],
      providers: [
        provideRouter([]),
        { provide: AdminTournamentService, useValue: api },
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: convertToParamMap({ id: 'tournament-1' }) } } },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(AdminTournamentDetailComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  };

  afterEach(() => fixture?.destroy());

  /** Fills in the dialog's reason (and number) and confirms. */
  const confirmWith = (reason: string, value?: number) => {
    const dialog = fixture.debugElement.query(By.directive(AdminConfirmDialogComponent)).componentInstance as AdminConfirmDialogComponent;
    dialog.reason.set(reason);
    if (value !== undefined) dialog.value.set(value);
    fixture.detectChanges();
    click('admin-confirm-btn');
  };

  it('shows a running tournament with its controls: pause, director, cancel; no start or edit', async () => {
    await create(adminDetail());
    expect(el('admin-tournament-name')?.textContent).toContain('Sunday Cup');
    expect(el('admin-pause')).not.toBeNull();
    expect(el('admin-run-director')).not.toBeNull();
    expect(el('admin-cancel')).not.toBeNull();
    expect(el('admin-start')).toBeNull();
    expect(el('admin-edit')).toBeNull();
  });

  it('cancels only with a reason, which it sends', async () => {
    await create(adminDetail());
    click('admin-cancel');
    expect((el('admin-confirm-btn') as HTMLButtonElement).disabled).toBe(true);
    confirmWith('Server maintenance');
    expect(api['cancel']).toHaveBeenCalledWith('tournament-1', 'Server maintenance');
    expect(el('admin-notice')?.textContent).toContain('Cancelled');
    expect(el('admin-confirm')).toBeNull();
  });

  it('disqualifies an entry, with its reason, from the entries', async () => {
    await create(adminDetail());
    click('admin-tab-entries');
    (el('admin-entry-Bob')!.querySelector('[data-cy="admin-disqualify"]') as HTMLElement).click();
    fixture.detectChanges();
    confirmWith('Chip dumping');
    expect(api['disqualify']).toHaveBeenCalledWith('tournament-1', 'entry-Bob', 'Chip dumping');
  });

  it('corrects a chip error by moving an amount between two entries, never by setting a stack', async () => {
    await create(adminDetail());
    click('admin-tab-entries');
    component.transferFrom.set('entry-Ann');
    component.transferTo.set('entry-Bob');
    fixture.detectChanges();
    click('admin-transfer');
    confirmWith('Misdealt pot', 200);
    expect(api['transferChips']).toHaveBeenCalledWith('tournament-1', 'entry-Ann', 'entry-Bob', 200, 'Misdealt pot');
  });

  it('shows each live table seat by seat, its dead button, and voids its hand with a reason', async () => {
    await create(adminDetail());
    click('admin-tab-tables');
    const card = el('admin-table-1')!;
    expect(card.textContent).toContain('BB ante 100');
    expect(card.textContent).toContain('(dead)');
    expect(card.textContent).toContain('to act');
    click('admin-void-hand');
    confirmWith('Deck error');
    expect(api['voidHand']).toHaveBeenCalledWith('tournament-1', 'table-1', 'Deck error');
  });

  it('extends late registration through the level given', async () => {
    await create(adminDetail({ tournament: detail({ status: 'LATE_REGISTRATION', lateRegistrationOpen: true, lateRegistrationLevels: 3, currentLevel: 2 }) }));
    click('admin-extend-late-reg');
    confirmWith('Busy night', 6);
    expect(api['extendLateRegistration']).toHaveBeenCalledWith('tournament-1', 6, 'Busy night');
  });

  it('keeps the dialog open with the server reason when it is refused', async () => {
    await create(adminDetail());
    api['pause'].mockReturnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'Already paused' } })));
    click('admin-pause');
    click('admin-confirm-btn');
    expect(el('admin-confirm')).not.toBeNull();
    expect(el('admin-confirm-error')?.textContent).toContain('Already paused');
  });

  it('offers editing, starting and removing entrants only before the start', async () => {
    await create(adminDetail({ tournament: detail({ status: 'REGISTERING' }), entries: [entry('Ann', { status: 'REGISTERED' })], tables: [] }));
    expect(el('admin-edit')).not.toBeNull();
    expect(el('admin-start')).not.toBeNull();
    expect(el('admin-pause')).toBeNull();
    click('admin-tab-entries');
    expect(el('admin-disqualify')).toBeNull();
    click('admin-remove-entry');
    confirmWith('Duplicate account');
    expect(api['removeEntry']).toHaveBeenCalledWith('tournament-1', 'entry-Ann', 'Duplicate account');
  });

  it('warns when the integrity check fails', async () => {
    await create(adminDetail({ integrity: { chipsExpected: 3000, chipsAccountedFor: 2900, prizePool: 200, prizesAwarded: 0,
      fieldFinal: false, duplicatePlaces: [], missingPlaces: [], ok: false } }));
    expect(el('admin-integrity-warning')?.textContent).toContain('2,900 chips accounted for, 3,000 expected');
  });

  it('lists the results in place order once places are given', async () => {
    await create(adminDetail({
      tournament: detail({ status: 'COMPLETED' }), tables: [],
      entries: [entry('Bob', { status: 'FINISHED', finishPosition: 2, prizeWon: 70 }), entry('Ann', { status: 'FINISHED', finishPosition: 1, prizeWon: 130 })],
    }));
    click('admin-tab-results');
    const rows = Array.from(el('admin-results')!.querySelectorAll('.row')).map(r => r.textContent!.replace(/\s+/g, ' ').trim());
    expect(rows[0]).toMatch(/^1st\s*Ann/);
    expect(rows[1]).toMatch(/^2nd\s*Bob/);
  });
});
