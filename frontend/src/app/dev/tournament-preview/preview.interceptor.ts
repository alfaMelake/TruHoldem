import { HttpInterceptorFn, HttpResponse } from '@angular/common/http';
import { of } from 'rxjs';
import { delay } from 'rxjs/operators';

import {
  PREVIEW_GAME_ID,
  PREVIEW_OTHER_GAME_ID,
  PREVIEW_TOURNAMENT_ID,
  PreviewMove,
  previewDetail,
  previewGame,
  previewMe,
  previewState,
  previewStats,
} from './preview-data';

/** The viewer's moves at the preview table since the page was loaded. */
const moves: PreviewMove[] = [];

/** Pages the preview answers for: the preview route, and the made-up tournament's own pages. */
function onPreviewPage(): boolean {
  const path = window.location.pathname;
  return path.startsWith('/dev/tournament-table') || path.startsWith(`/tournaments/${PREVIEW_TOURNAMENT_ID}`);
}

const PREVIEW_GAMES = [PREVIEW_GAME_ID, PREVIEW_OTHER_GAME_ID];

/**
 * Answers the tournament table page's requests with made-up data while a preview page is
 * open, so the page can be looked at -- and worked on -- without a server or a running
 * tournament. Only registered in development builds (see app.config.ts), and only ever
 * answers for the preview's own ids; everything else goes to the server as usual.
 */
export const tournamentPreviewInterceptor: HttpInterceptorFn = (req, next) => {
  if (!onPreviewPage()) return next(req);
  const path = new URL(req.url, window.location.origin).pathname;
  const state = previewState(window.location.search);
  const reply = (body: unknown) => of(new HttpResponse({ status: 200, body })).pipe(delay(120));

  if (path === `/api/v1/tournaments/${PREVIEW_TOURNAMENT_ID}`) return reply(previewDetail(state));
  if (path === `/api/v1/tournaments/${PREVIEW_TOURNAMENT_ID}/me`) return reply(previewMe(state));
  if (path.startsWith(`/api/v1/tournaments/${PREVIEW_TOURNAMENT_ID}/`)) return reply({});

  const table = path.match(/^\/api\/v1\/poker\/tables\/([^/]+)(\/.*)?$/);
  if (table && PREVIEW_GAMES.includes(table[1])) {
    if (!table[2]) return reply(previewGame(state, table[1], table[1] === PREVIEW_GAME_ID ? moves : []));
    return reply(req.method === 'GET' ? [] : {});
  }

  const action = path.match(/^\/api\/v1\/poker\/game\/([^/]+)\/player\/[^/]+\/action$/);
  if (action && PREVIEW_GAMES.includes(action[1])) {
    const body = req.body as { action?: string; amount?: number } | null;
    if (action[1] === PREVIEW_GAME_ID && body?.action) moves.push({ action: body.action, amount: body.amount ?? 0 });
    return reply(previewGame(state, action[1], moves));
  }

  const stats = path.match(/^\/api\/stats\/player\/([^/]+)\/summary$/);
  if (stats) return reply(previewStats(decodeURIComponent(stats[1])));

  return next(req);
};
