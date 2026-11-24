import { HttpErrorResponse, HttpHandlerFn, HttpEvent, HttpInterceptorFn, HttpRequest } from '@angular/common/http';
import { inject } from '@angular/core';
import { Observable, throwError } from 'rxjs';
import { catchError, switchMap } from 'rxjs/operators';

import { AuthService } from '../services/auth.service';
import { ErrorHandlerService } from '../services/error-handler.service';
import { OWN_ERRORS } from './own-errors';

/**
 * Sends the sign-in with every request, renews it when it has run out, and reports the
 * failures nobody else will.
 *
 * <p>A request refused for want of a valid sign-in is sent once more when that has been
 * renewed. When it cannot be, the session is over and {@link AuthService} says so; the
 * request fails with the refusal it first met. The sign-in addresses themselves are left
 * out of this: renewing a sign-in in order to sign out would go round for ever.
 */
export const authInterceptor: HttpInterceptorFn = (
  request: HttpRequest<unknown>,
  next: HttpHandlerFn
): Observable<HttpEvent<unknown>> => {
  const auth = inject(AuthService);
  const errors = inject(ErrorHandlerService);

  const send = () => next(withToken(request, auth));
  const renewable = !request.url.includes('/auth/');

  return send().pipe(
    catchError((error: HttpErrorResponse) =>
      error.status === 401 && renewable && auth.getToken()
        ? auth.refreshToken().pipe(catchError(() => throwError(() => error)), switchMap(send))
        : throwError(() => error)
    ),
    catchError((error: HttpErrorResponse) => {
      if (!request.context.get(OWN_ERRORS)) {
        report(error, errors);
      }
      return throwError(() => error);
    })
  );
};

function withToken(request: HttpRequest<unknown>, auth: AuthService): HttpRequest<unknown> {
  const token = auth.getToken();
  return token && !request.headers.has('Authorization')
    ? request.clone({ setHeaders: { Authorization: `Bearer ${token}` } })
    : request;
}

function report(error: HttpErrorResponse, errors: ErrorHandlerService): void {
  switch (error.status) {
    case 401:
      // Nobody is signed in: the page says so, or the session has just been said to be over.
      break;
    case 400:
      reportBadRequest(error, errors);
      break;
    case 403:
      errors.addError('Access Denied', 'You do not have permission to access this resource');
      break;
    case 404:
      errors.addError('Not Found', 'The requested resource was not found');
      break;
    case 409:
      errors.addError('Conflict', 'The request conflicts with current state of the resource');
      break;
    case 422:
      if (error.error?.validationErrors) {
        errors.handleValidationErrors(error.error.validationErrors);
      } else {
        errors.addError('Validation Error', 'Please check your input and try again');
      }
      break;
    case 500:
      errors.addError('Server Error', 'An internal server error occurred. Please try again later.');
      break;
    case 503:
      errors.addError('Service Unavailable', 'The service is temporarily unavailable. Please try again later.');
      break;
    default:
      if (error.status === 0 || error.status >= 400) {
        errors.handleHttpError(error);
      }
      break;
  }
}

function reportBadRequest(error: HttpErrorResponse, errors: ErrorHandlerService): void {
  if (error.error?.errors) {
    errors.handleValidationErrors(error.error.errors);
  } else {
    errors.addError('Bad Request', error.error?.message || 'The request was invalid');
  }
}
