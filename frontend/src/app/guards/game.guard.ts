import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { PlayerService } from '../services/player.service';


export const gameGuard: CanActivateFn = (route) => {
  const playerService = inject(PlayerService);
  const router = inject(Router);

  // Opening a multiplayer table you have already joined: the seats live on the
  // server, so there is nothing to set up locally and the setup lobby would be
  // the wrong destination.
  if (route.queryParamMap.get('tableId')) {
    return true;
  }

  const hasPlayers = playerService.getPlayers().length >= 2;

  if (hasPlayers) {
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
