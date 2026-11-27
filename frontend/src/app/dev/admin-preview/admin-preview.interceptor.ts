import { HttpErrorResponse, HttpInterceptorFn, HttpResponse } from '@angular/common/http';
import { of, throwError } from 'rxjs';
import { delay, mergeMap } from 'rxjs/operators';

import { CreateTournamentRequest } from '../../model/tournament';
import {
  PreviewRefusal,
  previewAct,
  previewAdminDetail,
  previewAudit,
  previewCreate,
  previewEvents,
  previewOverview,
} from './admin-preview-data';
import { isAdminPreview } from './admin-preview-mode';

const BASE = '/api/v1/admin/tournaments';

/**
 * Answers the administration API from sample data while the admin preview is on (see
 * admin-preview-mode.ts), so the admin dashboard can be opened and worked on without an
 * administrator's account or a server. Development builds only; everything else goes to the
 * server as usual.
 */
export const adminPreviewInterceptor: HttpInterceptorFn = (req, next) => {
  if (!isAdminPreview()) return next(req);
  const url = new URL(req.url, window.location.origin);
  if (!url.pathname.startsWith(BASE)) return next(req);

  const rest = url.pathname.slice(BASE.length);
  const body = (req.body ?? null) as Record<string, unknown> | null;
  const answer = (status: number, payload: unknown = null) =>
    of(new HttpResponse({ status, body: payload, url: req.url })).pipe(delay(150));

  try {
    if (req.method === 'GET') {
      if (rest === '' || rest === '/') return answer(200, previewOverview());
      if (rest === '/audit') return answer(200, previewAudit());
      const events = rest.match(/^\/([^/]+)\/events$/);
      if (events) return answer(200, previewEvents(events[1], Number(url.searchParams.get('after') ?? 0)));
      const one = rest.match(/^\/([^/]+)$/);
      if (one) return answer(200, previewAdminDetail(one[1]));
    }
    if (req.method === 'POST' && (rest === '' || rest === '/')) {
      return answer(201, previewCreate(body as unknown as CreateTournamentRequest));
    }
    const target = rest.match(/^\/([^/]+)(.*)$/);
    if (target) {
      previewAct(req.method, target[1], target[2], body);
      return answer(204);
    }
    return answer(404, { message: 'Not found' });
  } catch (error) {
    const refusal = error instanceof PreviewRefusal ? error : new PreviewRefusal(500, String(error));
    return of(null).pipe(
      delay(150),
      mergeMap(() => throwError(() => new HttpErrorResponse({
        status: refusal.status, error: { message: refusal.message }, url: req.url,
      }))),
    );
  }
};
