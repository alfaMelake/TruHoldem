import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { HttpErrorResponse } from '@angular/common/http';

import { TournamentCreateComponent } from './tournament-create.component';
import { TournamentService } from '../../services/tournament.service';
import { detail } from '../testing/tournament-fixtures';

describe('TournamentCreateComponent', () => {
  let fixture: ComponentFixture<TournamentCreateComponent>;
  let component: TournamentCreateComponent;
  let api: { create: jest.Mock };

  beforeEach(async () => {
    api = { create: jest.fn().mockReturnValue(of(detail({ id: 'created' }))) };
    await TestBed.configureTestingModule({
      imports: [TournamentCreateComponent],
      providers: [{ provide: TournamentService, useValue: api }],
    }).compileComponents();
    fixture = TestBed.createComponent(TournamentCreateComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('needs a name before it can be submitted', () => {
    expect(component.valid()).toBe(false);
    component.set('name', 'Friday Night');
    expect(component.valid()).toBe(true);
  });

  it('creates a Sit & Go that starts when full, with one table sized to the field', () => {
    const created = jest.fn();
    component.created.subscribe(created);
    component.set('name', 'Quick Six');
    component.submit();

    expect(api.create).toHaveBeenCalledWith(expect.objectContaining({
      name: 'Quick Six',
      type: 'SIT_AND_GO',
      minPlayers: 6,
      maxPlayers: 6,
      seatsPerTable: 6,
      scheduledStartTime: null,
      lateRegistrationLevels: 0,
      rebuyAmount: null,
      bountyAmount: null,
    }));
    expect(created).toHaveBeenCalledWith(expect.objectContaining({ id: 'created' }));
  });

  it('sends rebuy and add-on settings only for a rebuy tournament', () => {
    component.applyPreset(component.presets.find(p => p.apply.type === 'REBUY')!);
    component.set('name', 'Rebuy Madness');
    component.set('startMode', 'scheduled');
    expect(component.valid()).toBe(false);
    component.set('scheduledStart', '2030-01-01T20:00');
    component.submit();

    const request = api.create.mock.calls[0][0];
    expect(request.type).toBe('REBUY');
    expect(request.rebuyAmount).toBe(100);
    expect(request.maxRebuys).toBe(3);
    expect(request.addOnAmount).toBe(100);
    expect(request.scheduledStartTime).toBe(new Date('2030-01-01T20:00').toISOString());
    expect(request.bountyAmount).toBeNull();
  });

  it('shows why the server refused it', () => {
    api.create.mockReturnValue(throwError(() =>
      new HttpErrorResponse({ status: 400, error: { message: 'The start time must be in the future' } })));
    component.set('name', 'Too Late');
    component.submit();
    fixture.detectChanges();

    expect(component.error()).toBe('The start time must be in the future');
    expect(fixture.nativeElement.querySelector('[data-cy="create-error"]').textContent)
      .toContain('The start time must be in the future');
  });
});
