import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { UrlTree, provideRouter } from '@angular/router';

import { ScreenService } from '../services/screen.service';
import { lobbyGuard } from './lobby.guard';

describe('lobbyGuard', () => {
  const visit = (phone: boolean) => {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: ScreenService, useValue: { phone: signal(phone) } }],
    });
    return TestBed.runInInjectionContext(() => lobbyGuard({} as never, {} as never));
  };

  it('lets a phone choose a game', () => {
    expect(visit(true)).toBe(true);
  });

  it('takes anything wider straight to the tables', () => {
    expect((visit(false) as UrlTree).toString()).toBe('/tables');
  });
});
