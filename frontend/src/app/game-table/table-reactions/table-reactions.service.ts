import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, OnDestroy, inject, signal } from '@angular/core';
import { Subject, Subscription } from 'rxjs';
import { StompSubscription } from '@stomp/stompjs';

import { environment } from '../../../environments/environment';
import { ownErrors } from '../../interceptors/own-errors';
import { GameSettingsService } from '../../services/game-settings.service';
import { WebSocketService } from '../../services/websocket.service';
import { TableChatService } from '../table-chat/table-chat.service';
import {
  EmoteId,
  ReactionKind,
  TableReactionDto,
  ThrowableId,
  animatedSrc,
  isEmote,
  isThrowable,
  stillSrc,
} from './reactions';

/** How long an emote plays on its seat. */
export const EMOTE_MS = 3200;

/** A chat bubble's time over the seat: long enough to read, longer for a longer line. */
export function bubbleMs(text: string): number {
  return Math.min(8000, Math.max(4000, 2500 + text.length * 70));
}

/** Longest a bubble shows; the rest of the line is in the chat panel. */
const BUBBLE_CHARS = 90;

/** A breather between one's own sends, on top of the server's limit. */
const SEND_GAP_MS = 900;

/** What a seat is saying, over its picture. A new line gets a new key, which replays the pop-in. */
export interface SeatBubble {
  key: number;
  text: string;
  /** How long it shows, which its fade-out is timed by. */
  ms: number;
}

/** The emote on a seat. `src` starts as the still and becomes the animation once loaded. */
export interface SeatEmote {
  key: number;
  item: EmoteId;
  src: string;
}

/** Something on its way from one seat to another. */
export interface Flight {
  key: number;
  item: ThrowableId;
  fromPlayerId: string;
  targetPlayerId: string;
}

/**
 * One table's emotes, throwables and chat bubbles.
 *
 * <p>An emote or a throw is played here the moment it is sent, then posted; the server
 * plays it on every other screen at the table from its reactions topic, and our own echo
 * is recognised by its client id and skipped. Chat lines come from the table's chat,
 * which already knows who said what.
 *
 * <p>Nothing here touches the game, and nothing is kept: a reaction missed while the
 * connection was down is simply missed.
 */
@Injectable()
export class TableReactionsService implements OnDestroy {
  private readonly http = inject(HttpClient);
  private readonly websocket = inject(WebSocketService);
  private readonly settings = inject(GameSettingsService);
  private readonly chat = inject(TableChatService);

  private tableId: string | null = null;
  private feed: StompSubscription | null = null;
  private connection: Subscription | null = null;
  private readonly chatLines: Subscription;

  /** The viewer's seat; null for somebody watching, who can see but not send. */
  readonly viewerPlayerId = signal<string | null>(null);

  private readonly _bubbles = signal<ReadonlyMap<string, SeatBubble>>(new Map());
  readonly bubbles = this._bubbles.asReadonly();

  private readonly _emotes = signal<ReadonlyMap<string, SeatEmote>>(new Map());
  readonly emotes = this._emotes.asReadonly();

  /** Throws to play, for the layer that draws them. */
  private readonly _flights = new Subject<Flight>();
  readonly flights$ = this._flights.asObservable();

  /** A short note for the sender when a send was refused. */
  readonly notice = signal<string | null>(null);

  /** Waiting out the gap between one's own sends. */
  readonly cooling = signal(false);

  private nextKey = 1;
  private readonly sentByMe = new Set<string>();
  private readonly timers = new Map<string, ReturnType<typeof setTimeout>>();
  private coolTimer: ReturnType<typeof setTimeout> | null = null;
  private noticeTimer: ReturnType<typeof setTimeout> | null = null;

  constructor() {
    this.chatLines = this.chat.spoken$.subscribe(line => this.say(line.playerId, line.text));
  }

  /** Follows a table's reactions, leaving any other first. */
  start(tableId: string): void {
    if (this.tableId === tableId) return;
    this.stop();
    this.tableId = tableId;
    this.connection = this.websocket.connectionStatus$.subscribe(up => {
      if (!up) {
        this.feed = null;
        return;
      }
      if (this.tableId === tableId) this.attachFeed(tableId);
    });
  }

  stop(): void {
    this.detachFeed();
    this.connection?.unsubscribe();
    this.connection = null;
    this.tableId = null;
    for (const timer of this.timers.values()) clearTimeout(timer);
    this.timers.clear();
    this._bubbles.set(new Map());
    this._emotes.set(new Map());
  }

  ngOnDestroy(): void {
    this.stop();
    this.chatLines.unsubscribe();
    if (this.coolTimer) clearTimeout(this.coolTimer);
    if (this.noticeTimer) clearTimeout(this.noticeTimer);
  }

  /** Whether the viewer can send at all: only a seated player can. */
  canSend(): boolean {
    return !!this.viewerPlayerId() && !!this.tableId;
  }

  /** Shows an emote on the viewer's own seat, here at once and on every other screen after. */
  emote(item: EmoteId): void {
    const me = this.viewerPlayerId();
    if (!me || !this.ready()) return;
    this.showEmote(me, item);
    this.post('EMOTE', item, null);
  }

  /** Throws something from the viewer's seat at another. */
  throwAt(targetPlayerId: string, item: ThrowableId): void {
    const me = this.viewerPlayerId();
    if (!me || targetPlayerId === me || !this.ready()) return;
    this._flights.next({ key: this.nextKey++, item, fromPlayerId: me, targetPlayerId });
    this.post('THROW', item, targetPlayerId);
  }

  /** Puts a line of chat over a seat, replacing whatever it was saying before. */
  say(playerId: string, text: string): void {
    if (!playerId || !this.shows(playerId)) return;
    const line = text.length > BUBBLE_CHARS ? text.slice(0, BUBBLE_CHARS - 1).trimEnd() + '…' : text;
    const key = this.nextKey++;
    const ms = bubbleMs(line);
    this._bubbles.update(map => new Map(map).set(playerId, { key, text: line, ms }));
    this.expire(`bubble:${playerId}`, ms, () =>
      this._bubbles.update(map => (map.get(playerId)?.key === key ? without(map, playerId) : map)));
  }

  // ------------------------------------------------------------------ plumbing --

  /** Whether to play something from `playerId`: always our own, others' if the viewer wants them. */
  private shows(playerId: string): boolean {
    return playerId === this.viewerPlayerId() || this.settings.showReactions();
  }

  private showEmote(playerId: string, item: EmoteId): void {
    if (!this.shows(playerId)) return;
    const key = this.nextKey++;
    this._emotes.update(map => new Map(map).set(playerId, { key, item, src: stillSrc(item) }));
    // The still shows at once; the animation takes over as soon as it has loaded.
    preload(animatedSrc(item), () =>
      this._emotes.update(map => {
        const current = map.get(playerId);
        return current?.key === key ? new Map(map).set(playerId, { ...current, src: animatedSrc(item) }) : map;
      }));
    this.expire(`emote:${playerId}`, EMOTE_MS, () =>
      this._emotes.update(map => (map.get(playerId)?.key === key ? without(map, playerId) : map)));
  }

  /** A reaction from the table. Our own has been played already. */
  private receive(reaction: TableReactionDto): void {
    if (reaction.clientId && this.sentByMe.delete(reaction.clientId)) return;
    if (!this.settings.showReactions()) return;

    if (reaction.kind === 'EMOTE' && isEmote(reaction.item)) {
      this.showEmote(reaction.fromPlayerId, reaction.item);
    } else if (reaction.kind === 'THROW' && isThrowable(reaction.item) && reaction.targetPlayerId
      && this.settings.allowThrowables()) {
      this._flights.next({
        key: this.nextKey++,
        item: reaction.item,
        fromPlayerId: reaction.fromPlayerId,
        targetPlayerId: reaction.targetPlayerId,
      });
    }
  }

  /** Holds the next send back for a moment, so a tap-happy thumb does not hit the server's limit. */
  private ready(): boolean {
    if (this.cooling()) return false;
    this.cooling.set(true);
    this.coolTimer = setTimeout(() => this.cooling.set(false), SEND_GAP_MS);
    return true;
  }

  private post(kind: ReactionKind, item: string, targetPlayerId: string | null): void {
    const tableId = this.tableId;
    if (!tableId) return;
    const clientId = newClientId();
    this.sentByMe.add(clientId);
    this.http.post<TableReactionDto>(this.url(tableId), { kind, item, targetPlayerId, clientId }, ownErrors()).subscribe({
      error: (err: HttpErrorResponse) => {
        this.sentByMe.delete(clientId);
        this.tell(err.status === 429
          ? 'Easy there. Wait a moment before the next one.'
          : 'Not sent: the table did not get it.');
      },
    });
    // An echo that never comes back is not kept for ever.
    setTimeout(() => this.sentByMe.delete(clientId), 30_000);
  }

  private tell(message: string): void {
    this.notice.set(message);
    if (this.noticeTimer) clearTimeout(this.noticeTimer);
    this.noticeTimer = setTimeout(() => this.notice.set(null), 3000);
  }

  private url(tableId: string): string {
    return `${environment.apiUrl}/v1/poker/tables/${tableId}/reactions`;
  }

  private attachFeed(tableId: string): void {
    this.detachFeed();
    this.feed = this.websocket.subscribeToDestination(`/topic/game/${tableId}/reactions`, body => {
      try {
        const reaction = JSON.parse(body) as TableReactionDto;
        if (reaction.tableId === tableId) this.receive(reaction);
      } catch {
        // Not a reaction; nothing to play.
      }
    });
  }

  private detachFeed(): void {
    try {
      this.feed?.unsubscribe();
    } catch {
      // The connection it belonged to is already gone.
    }
    this.feed = null;
  }

  private expire(slot: string, ms: number, done: () => void): void {
    const previous = this.timers.get(slot);
    if (previous) clearTimeout(previous);
    this.timers.set(slot, setTimeout(() => {
      this.timers.delete(slot);
      done();
    }, ms));
  }
}

function without<V>(map: ReadonlyMap<string, V>, key: string): ReadonlyMap<string, V> {
  const next = new Map(map);
  next.delete(key);
  return next;
}

/** Loads an image into the browser's cache, then says so. */
function preload(src: string, loaded: () => void): void {
  if (typeof Image === 'undefined') return;
  const image = new Image();
  image.onload = loaded;
  image.src = src;
}

function newClientId(): string {
  const random = globalThis.crypto?.randomUUID?.();
  if (random) return random;
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 12)}`;
}
