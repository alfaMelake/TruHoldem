import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TournamentCardComponent } from './tournament-card.component';
import { summary } from '../testing/tournament-fixtures';
import { TournamentSummary } from '../../model/tournament';

describe('TournamentCardComponent', () => {
  let fixture: ComponentFixture<TournamentCardComponent>;
  let component: TournamentCardComponent;

  const render = (overrides: Partial<TournamentSummary> = {}) => {
    fixture.componentRef.setInput('tournament', summary(overrides));
    fixture.detectChanges();
  };

  const el = (cy: string): HTMLElement | null =>
    fixture.nativeElement.querySelector(`[data-cy="${cy}"]`);

  beforeEach(async () => {
    await TestBed.configureTestingModule({ imports: [TournamentCardComponent] }).compileComponents();
    fixture = TestBed.createComponent(TournamentCardComponent);
    component = fixture.componentInstance;
    render();
  });

  it('shows the name, buy-in and field', () => {
    expect(fixture.nativeElement.textContent).toContain('Sunday Cup');
    expect(el('player-count')?.textContent).toContain('4/9');
    expect(el('status-badge')?.textContent).toContain('Registering');
  });

  it('offers registration while open and not full', () => {
    expect(el('register-btn')).not.toBeNull();
    render({ registeredPlayers: 9 });
    expect(el('register-btn')).toBeNull();
  });

  it('offers registration during late registration', () => {
    render({ status: 'LATE_REGISTRATION', lateRegistrationOpen: true });
    expect(el('register-btn')).not.toBeNull();
  });

  it('shows players left and the level once running', () => {
    render({ status: 'RUNNING', playersRemaining: 3, registeredPlayers: 6, currentLevel: 4, smallBlind: 50, bigBlind: 100 });
    expect(el('player-count')?.textContent).toContain('3/6');
    expect(fixture.nativeElement.textContent).toContain('Level 4');
    expect(fixture.nativeElement.textContent).toContain('50/100');
    expect(el('register-btn')).toBeNull();
  });

  it('emits when registering or opening details', () => {
    const register = jest.fn();
    const details = jest.fn();
    component.register.subscribe(register);
    component.viewDetails.subscribe(details);

    el('register-btn')!.click();
    el('details-btn')!.click();

    expect(register).toHaveBeenCalledWith(expect.objectContaining({ id: 'tournament-1' }));
    expect(details).toHaveBeenCalledTimes(1);
  });
});
