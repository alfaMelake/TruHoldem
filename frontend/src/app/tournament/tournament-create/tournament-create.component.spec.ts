import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { HttpErrorResponse } from '@angular/common/http';

import { TournamentCreateComponent } from './tournament-create.component';
import { TournamentFormComponent } from '../tournament-form/tournament-form.component';
import { TournamentService } from '../../services/tournament.service';
import { detail } from '../testing/tournament-fixtures';
import { By } from '@angular/platform-browser';

describe('TournamentCreateComponent', () => {
  let fixture: ComponentFixture<TournamentCreateComponent>;
  let component: TournamentCreateComponent;
  let api: { create: jest.Mock; update: jest.Mock };

  const form = (): TournamentFormComponent =>
    fixture.debugElement.query(By.directive(TournamentFormComponent)).componentInstance;

  beforeEach(async () => {
    api = {
      create: jest.fn().mockReturnValue(of(detail({ id: 'created' }))),
      update: jest.fn().mockReturnValue(of(detail({ id: 'tournament-1', name: 'Renamed' }))),
    };
    await TestBed.configureTestingModule({
      imports: [TournamentCreateComponent],
      providers: [{ provide: TournamentService, useValue: api }],
    }).compileComponents();
    fixture = TestBed.createComponent(TournamentCreateComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('creates a Sit & Go that starts when full, with one table sized to the field', () => {
    const created = jest.fn();
    component.created.subscribe(created);
    form().set('name', 'Quick Six');
    form().submit();

    expect(api.create).toHaveBeenCalledWith(expect.objectContaining({
      name: 'Quick Six',
      type: 'SIT_AND_GO',
      minPlayers: 6,
      maxPlayers: 6,
      seatsPerTable: 6,
      scheduledStartTime: null,
      lateRegistrationLevels: 0,
      rebuyAmount: null,
    }));
    expect(created).toHaveBeenCalledWith(expect.objectContaining({ id: 'created' }));
  });

  it('saves changes to an existing tournament instead of creating one', () => {
    fixture.componentRef.setInput('editing', detail({ id: 'tournament-1', type: 'FREEZEOUT', name: 'Sunday Cup' }));
    fixture.detectChanges();
    const saved = jest.fn();
    component.saved.subscribe(saved);

    expect(form().model().name).toBe('Sunday Cup');
    form().set('name', 'Renamed');
    form().submit();

    expect(api.create).not.toHaveBeenCalled();
    expect(api.update).toHaveBeenCalledWith('tournament-1', expect.objectContaining({ name: 'Renamed', type: 'FREEZEOUT' }));
    expect(saved).toHaveBeenCalledWith(expect.objectContaining({ name: 'Renamed' }));
    expect(fixture.nativeElement.textContent).toContain('Edit tournament');
  });

  it('shows why the server refused it', () => {
    api.create.mockReturnValue(throwError(() =>
      new HttpErrorResponse({ status: 400, error: { message: 'The start time must be in the future' } })));
    form().set('name', 'Too Late');
    form().submit();
    fixture.detectChanges();

    expect(component.error()).toBe('The start time must be in the future');
    expect(fixture.nativeElement.querySelector('[data-cy="create-error"]').textContent)
      .toContain('The start time must be in the future');
  });

  it('offers nine seats a table at most', () => {
    form().applyPreset(form().presets.find(p => p.apply.type === 'FREEZEOUT')!);
    fixture.detectChanges();
    const options = [...fixture.nativeElement.querySelectorAll('[data-cy="seats-select"] option')]
      .map((o: HTMLOptionElement) => o.textContent!.trim());
    expect(options).toContain('9 (full ring)');
    expect(options.some(o => o.startsWith('10'))).toBe(false);
  });
});
