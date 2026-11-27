import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';
import { HttpErrorResponse } from '@angular/common/http';

import { TournamentHistoryComponent } from './tournament-history.component';
import { TournamentService } from '../../services/tournament.service';
import { PlayerTournamentHistory, TournamentEntryResult } from '../../model/tournament';

describe('TournamentHistoryComponent', () => {
  let fixture: ComponentFixture<TournamentHistoryComponent>;
  let api: { history: jest.Mock };

  const entry = (overrides: Partial<TournamentEntryResult> = {}): TournamentEntryResult => ({
    tournamentId: 't-1', tournamentName: 'Sunday Cup', type: 'FREEZEOUT', tournamentStatus: 'COMPLETED',
    entryNumber: 1, status: 'FINISHED', finishPosition: 2, prizeWon: 300, entries: 12, buyIn: 100,
    startTime: '2026-11-01T18:00:00Z', endTime: '2026-11-01T20:00:00Z', ...overrides,
  });

  const record = (results: TournamentEntryResult[]): PlayerTournamentHistory => ({
    tournamentsPlayed: 2, entries: results.length, cashes: 1, wins: 0, bestFinish: 2, averageFinish: 5.5,
    totalPrizes: 300, totalBuyIns: 300, results,
  });

  const el = (cy: string): HTMLElement | null => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`);
  const all = (cy: string): HTMLElement[] => [...fixture.nativeElement.querySelectorAll(`[data-cy="${cy}"]`)];

  const create = async () => {
    await TestBed.configureTestingModule({
      imports: [TournamentHistoryComponent],
      providers: [provideRouter([]), { provide: TournamentService, useValue: api }],
    }).compileComponents();
    fixture = TestBed.createComponent(TournamentHistoryComponent);
    fixture.detectChanges();
  };

  it('shows the totals and every entry with its result', async () => {
    api = { history: jest.fn().mockReturnValue(of(record([
      entry(),
      entry({ tournamentId: 't-2', tournamentName: 'Re-entry Night', type: 'REENTRY', entryNumber: 2,
        status: 'ELIMINATED', finishPosition: null, prizeWon: 0, tournamentStatus: 'LATE_REGISTRATION' }),
      entry({ tournamentId: 't-2', tournamentName: 'Re-entry Night', type: 'REENTRY', entryNumber: 1,
        status: 'DISQUALIFIED', finishPosition: null, prizeWon: 0 }),
    ]))) };
    await create();

    expect(el('played')?.textContent).toContain('2');
    expect(el('cashes')?.textContent).toContain('1');
    expect(el('net')?.textContent).toContain('0');
    expect(all('history-finish').map(e => e.textContent!.trim())).toEqual(['2nd of 12', 'Out · place pending', 'Disqualified']);
    expect(all('history-row')[1].textContent).toContain('entry 2');
  });

  it('says so when there is nothing yet', async () => {
    api = { history: jest.fn().mockReturnValue(of(record([]))) };
    await create();
    expect(el('history-empty')).not.toBeNull();
  });

  it('says why the record could not be had, and tries again', async () => {
    api = { history: jest.fn().mockReturnValue(throwError(() => new HttpErrorResponse({ status: 500, error: { message: 'Down' } }))) };
    await create();
    expect(el('history-error')?.textContent).toContain('Down');
    api.history.mockReturnValue(of(record([entry()])));
    (el('history-error')!.querySelector('button') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(all('history-row').length).toBe(1);
  });
});
