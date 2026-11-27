import { Injectable, inject } from '@angular/core';
import { Observable, share } from 'rxjs';

import { TournamentMessage, ordinal } from '../model/tournament';
import { ErrorHandlerService } from './error-handler.service';
import { WebSocketService } from './websocket.service';

export type NoticeTone = 'info' | 'success' | 'warning';

/** What a player is told about one notice, and how loudly. */
export interface NoticeText {
  text: string;
  tone: NoticeTone;
}

/**
 * The signed-in player's own tournament notices -- registered, started, moved, out, a rebuy
 * on offer, a result -- shown as a toast wherever they are in the app. The server sends them
 * to the player's private queue after the change they describe has been saved.
 *
 * <p>Pages that care about a notice (the tournament page following a move to another table)
 * listen to {@link notices$} as well; the toast is shown here, once.
 */
@Injectable({ providedIn: 'root' })
export class TournamentNoticesService {
  private readonly ws = inject(WebSocketService);
  private readonly toasts = inject(ErrorHandlerService);

  readonly notices$: Observable<TournamentMessage> = this.ws.tournamentNotices$.pipe(share());

  private started = false;

  /** Starts showing notices as toasts. Called once, by the app shell. */
  start(): void {
    if (this.started) return;
    this.started = true;
    this.notices$.subscribe(notice => {
      const said = describeNotice(notice);
      if (!said) return;
      if (said.tone === 'success') this.toasts.addSuccess(said.text);
      else if (said.tone === 'warning') this.toasts.addWarning(said.text);
      else this.toasts.addInfo(said.text);
    });
  }
}

/** The words for a notice, or null for one with nothing to say to the player. */
export function describeNotice(notice: TournamentMessage): NoticeText | null {
  const d = notice.data ?? {};
  const name = String(d['tournamentName'] ?? 'the tournament');
  const table = d['toTableNumber'] ?? d['tableNumber'];
  const reason = d['reason'] ? `: ${String(d['reason'])}` : '.';
  switch (notice.type) {
    case 'REGISTERED':
      return { text: `You're registered for ${name}.`, tone: 'success' };
    case 'REGISTERED_FROM_WAITLIST':
      return { text: `A seat opened up: you're registered for ${name}.`, tone: 'success' };
    case 'WAITLIST_CLOSED':
      return { text: `${name} has started without a seat for you; the waiting list is closed.`, tone: 'info' };
    case 'REMOVED_BY_ADMIN':
      return { text: `You were removed from ${name}${reason}`, tone: 'warning' };
    case 'TOURNAMENT_STARTED':
      return { text: `${name} has started. You're at table ${table}.`, tone: 'info' };
    case 'SEATED':
      return { text: `You're seated at table ${table} in ${name}.`, tone: 'info' };
    case 'MOVED':
      return d['finalTable']
        ? { text: `Final table of ${name}! Seats were redrawn: you're at table ${table}.`, tone: 'success' }
        : { text: `${name}: you've been moved from table ${d['fromTableNumber']} to table ${table}.`, tone: 'info' };
    case 'REBUY_OFFERED':
      return { text: `Out of chips in ${name}: rebuy within ${d['secondsLeft']}s to stay in.`, tone: 'warning' };
    case 'BUSTED': {
      let text = `You're out of ${name}.`;
      if (d['canReenter']) text += ' You can re-enter while late registration is open.';
      else if (d['placePending']) text += ' Your place is settled when late registration closes.';
      return { text, tone: 'warning' };
    }
    case 'YOUR_RESULT': {
      if (d['disqualified']) return { text: `Your entry in ${name} was disqualified.`, tone: 'warning' };
      const prize = Number(d['prize'] ?? 0);
      const place = ordinal(Number(d['position']));
      return prize > 0
        ? { text: `You finished ${place} in ${name} and won ${prize.toLocaleString()} chips.`, tone: 'success' }
        : { text: `You finished ${place} in ${name}.`, tone: 'info' };
    }
    case 'DISQUALIFIED':
      return { text: `You were disqualified from ${name}${reason}`, tone: 'warning' };
    case 'TOURNAMENT_CANCELLED':
      return { text: `${name} was cancelled${reason}`, tone: 'warning' };
    default:
      return null;
  }
}
