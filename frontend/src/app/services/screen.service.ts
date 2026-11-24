import { Injectable, signal } from '@angular/core';

/**
 * What the app calls a phone: narrow, or turned on its side. The same as the phone
 * footer's media query in the shell's stylesheet.
 */
export const PHONE_QUERY = '(max-width: 680px), (max-height: 500px) and (orientation: landscape)';

/**
 * Which kind of screen this is, for pages that are built differently on a phone rather
 * than only laid out differently there. What styles alone can do belongs in a stylesheet.
 */
@Injectable({ providedIn: 'root' })
export class ScreenService {
  private readonly query = typeof matchMedia === 'function' ? matchMedia(PHONE_QUERY) : null;

  private readonly _phone = signal(this.query?.matches ?? false);

  /** A phone, as it is now: a window made narrow counts too. */
  readonly phone = this._phone.asReadonly();

  constructor() {
    this.query?.addEventListener?.('change', event => this._phone.set(event.matches));
  }
}
