import { CanActivateFn, Router } from '@angular/router';
import { inject } from '@angular/core';
import { ScreenService } from '../services/screen.service';

/**
 * The lobby is a choice of games on a phone. Anywhere wider the games are tabs over the
 * tables, so the lobby is the tables.
 */
export const lobbyGuard: CanActivateFn = () =>
  inject(ScreenService).phone() || inject(Router).createUrlTree(['/tables']);
