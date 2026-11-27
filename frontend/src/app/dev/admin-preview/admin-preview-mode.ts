import { environment } from '../../../environments/environment';

/**
 * The admin dashboard's preview mode: the real admin pages, answered with sample data held in
 * the browser, so they can be opened and worked on without an administrator's account or a
 * server. Development builds only -- in a production build this is always off -- and only
 * for the browser tab that turned it on (/dev/admin). The server checks the ADMIN role on
 * every real request whatever this says.
 */
const KEY = 'truholdem.admin-preview';

export function isAdminPreview(): boolean {
  if (environment.production) return false;
  try {
    return sessionStorage.getItem(KEY) === '1';
  } catch {
    return false;
  }
}

export function startAdminPreview(): void {
  if (environment.production) return;
  try {
    sessionStorage.setItem(KEY, '1');
  } catch {
    // No session storage: the preview cannot be turned on in this browser.
  }
}

export function stopAdminPreview(): void {
  try {
    sessionStorage.removeItem(KEY);
  } catch {
    // Nothing to clear.
  }
}
