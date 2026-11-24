import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';

import { TournamentListComponent } from './tournament-list.component';
import { ScreenService } from '../../services/screen.service';
import { TournamentStore } from '../../store/tournament.store';
import { FakeTournamentStore } from '../testing/fake-tournament-store';
import { detail, summary } from '../testing/tournament-fixtures';

describe('TournamentListComponent', () => {
  let fixture: ComponentFixture<TournamentListComponent>;
  let component: TournamentListComponent;
  let store: FakeTournamentStore;
  let router: Router;
  const phone = signal(false);

  const el = (cy: string): HTMLElement | null =>
    fixture.nativeElement.querySelector(`[data-cy="${cy}"]`);

  beforeEach(async () => {
    phone.set(false);
    store = new FakeTournamentStore();
    await TestBed.configureTestingModule({
      imports: [TournamentListComponent],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ScreenService, useValue: { phone } },
      ],
    })
      .overrideComponent(TournamentListComponent, {
        set: { providers: [{ provide: TournamentStore, useValue: store }] },
      })
      .compileComponents();

    router = TestBed.inject(Router);
    jest.spyOn(router, 'navigate').mockResolvedValue(true);
    fixture = TestBed.createComponent(TournamentListComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('loads the list and follows the lobby feed', () => {
    expect(store.loadTournaments).toHaveBeenCalled();
    expect(store.followLobby).toHaveBeenCalled();
  });

  it('has a bar with the way back to the games on a phone, in place of its heading', () => {
    expect(el('page-back-btn')).toBeNull();
    expect(el('list-title')?.textContent).toBe('Tournaments');

    phone.set(true);
    fixture.detectChanges();
    expect(el('list-title')).toBeNull();
    expect(fixture.nativeElement.querySelector('.bar-heading').textContent).toBe('Tournaments');

    const navigateByUrl = jest.spyOn(router, 'navigateByUrl').mockResolvedValue(true);
    el('page-back-btn')!.click();
    expect(navigateByUrl).toHaveBeenCalledWith('/lobby', { replaceUrl: false });
  });

  it('shows open and running tournaments in their own sections', () => {
    store.tournaments$.next([summary({ id: 'a' }), summary({ id: 'b', status: 'RUNNING' })]);
    store.openTournaments$.next([summary({ id: 'a', name: 'Open One' })]);
    store.runningTournaments$.next([summary({ id: 'b', name: 'Live One', status: 'RUNNING' })]);
    fixture.detectChanges();

    expect(el('open-tournaments-section')?.textContent).toContain('Open One');
    expect(el('running-tournaments-section')?.textContent).toContain('Live One');
  });

  it('shows the error with a way to retry', () => {
    store.error$.next('Server down');
    fixture.detectChanges();

    expect(el('error-message')?.textContent).toContain('Server down');
    el('retry-btn')!.click();
    expect(store.clearError).toHaveBeenCalled();
    expect(store.loadTournaments).toHaveBeenCalledTimes(2);
  });

  it('opens the create form, and goes to a tournament once it is created', () => {
    el('create-tournament-btn')!.click();
    fixture.detectChanges();
    expect(el('create-tournament')).not.toBeNull();

    component.onCreated(detail({ id: 'new-one' }));
    fixture.detectChanges();
    expect(el('create-tournament')).toBeNull();
    expect(router.navigate).toHaveBeenCalledWith(['/tournaments', 'new-one']);
  });

  it('stops following the lobby when the page goes', () => {
    fixture.destroy();
    expect(store.stopFollowing).toHaveBeenCalled();
  });
});
