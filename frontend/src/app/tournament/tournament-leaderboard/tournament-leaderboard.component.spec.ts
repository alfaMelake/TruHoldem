import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TournamentLeaderboardComponent } from './tournament-leaderboard.component';
import { standing } from '../testing/tournament-fixtures';

describe('TournamentLeaderboardComponent', () => {
  let fixture: ComponentFixture<TournamentLeaderboardComponent>;
  let component: TournamentLeaderboardComponent;

  const players = [
    standing(1, { playerId: 'a', playerName: 'Alice', chips: 5000 }),
    standing(2, { playerId: 'b', playerName: 'Bob', chips: 3000 }),
    standing(3, { playerId: 'c', playerName: 'Carol', status: 'AWAITING_REBUY', chips: 0 }),
    standing(4, { playerId: 'd', playerName: 'Dave', status: 'ELIMINATED', chips: 0, finishPosition: 4, prizeWon: 0 }),
    standing(5, { playerId: 'e', playerName: 'Eve', status: 'ELIMINATED', chips: 0, finishPosition: 3, prizeWon: 120 }),
  ];

  beforeEach(async () => {
    await TestBed.configureTestingModule({ imports: [TournamentLeaderboardComponent] }).compileComponents();
    fixture = TestBed.createComponent(TournamentLeaderboardComponent);
    component = fixture.componentInstance;
    fixture.componentRef.setInput('players', players);
    fixture.componentRef.setInput('myPlayerId', 'b');
    fixture.detectChanges();
  });

  const row = (rank: number): HTMLElement =>
    fixture.nativeElement.querySelector(`[data-cy="leaderboard-player-${rank}"]`);

  it('counts the players still in, including those deciding on a rebuy', () => {
    expect(component.active().length).toBe(3);
    expect(fixture.nativeElement.querySelector('[data-cy="players-remaining"]').textContent).toContain('3/5');
  });

  it('shows stacks for players still in and places for players out', () => {
    expect(row(1).textContent).toContain('5,000');
    expect(row(4).textContent).toContain('4th');
    expect(row(4).textContent).toContain('Out');
    expect(row(5).textContent).toContain('3rd');
    expect(row(5).textContent).toContain('+120');
    expect(row(3).textContent).toContain('rebuying');
  });

  it('marks the viewer', () => {
    expect(row(2).classList).toContain('me');
    expect(row(2).textContent).toContain('You');
  });

  it('keeps the viewer in view when the compact list is cut short', () => {
    const many = Array.from({ length: 20 }, (_, i) => standing(i + 1, { playerId: `p${i + 1}` }));
    fixture.componentRef.setInput('players', many);
    fixture.componentRef.setInput('myPlayerId', 'p18');
    fixture.componentRef.setInput('compact', true);
    fixture.detectChanges();

    const shown = component.displayed().map(p => p.playerId);
    expect(shown.length).toBe(13);
    expect(shown).toContain('p18');
  });
});
