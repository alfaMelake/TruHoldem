import { CanActivateFn, Router } from '@angular/router';
import { inject } from '@angular/core';
import { OpenTablesService } from '../services/open-tables.service';

/**
 * A game is always a seat at a server-side table, so the route needs to say which one.
 *
 * <p>There is no local game to fall back on: seats, cards and turn order all live on the
 * server and belong to a signed-in account. Without a table to open, the only sensible
 * destination is the lobby, where you pick one.
 */
export const gameGuard: CanActivateFn = (route) => {
  const router = inject(Router);

  // A table to open, or tables this player already had open to come back to.
  if (route.queryParamMap.get('tableId') || inject(OpenTablesService).hasSaved()) {
    return true;
  }

  return router.createUrlTree(['/lobby']);
};


export const replayGuard: CanActivateFn = (route) => {
  const router = inject(Router);
  const handId = route.paramMap.get('handId');

  if (handId && handId.length > 0) {
    return true;
  }

  
  return router.createUrlTree(['/history']);
};
