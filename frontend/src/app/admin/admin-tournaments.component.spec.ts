import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { AdminTournamentsComponent } from './admin-tournaments.component';
import { AdminTournamentService } from '../services/admin-tournament.service';
import { summary } from '../tournament/testing/tournament-fixtures';

describe('AdminTournamentsComponent', () => {
  let fixture: ComponentFixture<AdminTournamentsComponent>;

  beforeEach(async () => {
    const api = {
      overview: jest.fn().mockReturnValue(of({
        counts: { REGISTERING: 2, RUNNING: 1, COMPLETED: 5 },
        scheduled: [summary({ id: 'a', name: 'Friday Freezeout' }), summary({ id: 'b', name: 'Sunday Cup' })],
        inProgress: [summary({ id: 'c', name: 'Live One', status: 'RUNNING' })],
        completed: [],
        cancelled: [],
      })),
    };
    await TestBed.configureTestingModule({
      imports: [AdminTournamentsComponent],
      providers: [provideRouter([]), { provide: AdminTournamentService, useValue: api }],
    }).compileComponents();
    fixture = TestBed.createComponent(AdminTournamentsComponent);
    fixture.detectChanges();
  });

  afterEach(() => fixture.destroy());

  const el = (cy: string): HTMLElement | null => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`);

  it('counts the tournaments in each state, a missing state as none', () => {
    expect(el('count-REGISTERING')?.textContent).toContain('2');
    expect(el('count-RUNNING')?.textContent).toContain('1');
    expect(el('count-PAUSED')?.textContent).toContain('0');
  });

  it('lists each group, every row a link to the tournament', () => {
    const scheduled = el('admin-section-scheduled')!;
    expect(scheduled.querySelectorAll('[data-cy="admin-tournament-row"]').length).toBe(2);
    expect(el('admin-section-in-progress')!.textContent).toContain('Live One');
    expect(el('admin-section-completed')!.textContent).toContain('None.');
    const link = scheduled.querySelector('[data-cy="admin-tournament-row"]') as HTMLAnchorElement;
    expect(link.getAttribute('href')).toContain('/a');
    expect(el('admin-new-tournament')).not.toBeNull();
  });
});
