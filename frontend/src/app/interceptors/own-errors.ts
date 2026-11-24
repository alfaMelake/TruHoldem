import { HttpContext, HttpContextToken } from '@angular/common/http';

/** Set on a request whose caller says for itself what went wrong, or has no need to. */
export const OWN_ERRORS = new HttpContextToken<boolean>(() => false);

/** Request options for such a caller: no message is put over the page as well. */
export function ownErrors(): { context: HttpContext } {
  return { context: new HttpContext().set(OWN_ERRORS, true) };
}
