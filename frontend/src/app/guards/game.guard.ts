import { CanActivateFn, Router } from '@angular/router';
import { inject } from '@angular/core';
import { AuthService } from '../services/auth.service';
import { OpenTablesService } from '../services/open-tables.service';

/**
 * A game is always a seat at a server-side table, so the route needs to say which one.
 *
 * <p>There is no local game to fall back on: seats, cards and turn order all live on the
 * server and belong to a signed-in account. Without a table to open, the only sensible
 * destination is the lobby, where you pick one; with nobody signed in there is nothing to
 * be shown of a table at all.
 */
export const gameGuard: CanActivateFn = (route) => {
  const router = inject(Router);

  if (!inject(AuthService).isAuthenticated()) {
    return router.createUrlTree(['/auth/login']);
  }

  // A table to open, or tables this player already had open to come back to.
  if (route.queryParamMap.get('tableId') || inject(OpenTablesService).hasSaved()) {
    return true;
  }

  return router.createUrlTree(['/lobby']);
};


export const replayGuard: CanActivateFn = (route) => {
  const router = inject(Router);
  const handId = route.paramMap.get('handId');

  if (!inject(AuthService).isAuthenticated()) {
    return router.createUrlTree(['/auth/login']);
  }

  if (handId && handId.length > 0) {
    return true;
  }

  
  return router.createUrlTree(['/history']);
};
