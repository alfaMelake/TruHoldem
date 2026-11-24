import { Location } from '@angular/common';
import { Router } from '@angular/router';

/**
 * Up to a page from one below it. Going back, when that is where the player came from, so
 * that the phone's own back button does not bring them down here again; otherwise going
 * there.
 */
export function goUp(router: Router, location: Location, url: string, replaceUrl = false): void {
  const arrival = router.lastSuccessfulNavigation;
  // Arriving by the back or forward button says nothing about what is behind this page.
  const steppedIn = arrival?.trigger === 'imperative' && !arrival.extras.replaceUrl;
  if (steppedIn && arrival.previousNavigation?.finalUrl?.toString() === url) {
    location.back();
    return;
  }
  router.navigateByUrl(url, { replaceUrl });
}
