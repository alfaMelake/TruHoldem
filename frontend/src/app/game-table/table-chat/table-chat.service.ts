import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { Injectable, OnDestroy, computed, inject, signal } from '@angular/core';
import { Subject, Subscription } from 'rxjs';
import { StompSubscription } from '@stomp/stompjs';

import { environment } from '../../../environments/environment';
import { ownErrors } from '../../interceptors/own-errors';
import { WebSocketService } from '../../services/websocket.service';

/** Longest message the server accepts, in characters. */
export const CHAT_MAX_LENGTH = 300;

/** What the chat says to somebody watching the table rather than sitting at it. */
const SEATED_ONLY = 'Only players seated at this table can use its chat.';

/** How many messages a page of history holds. */
const HISTORY_PAGE = 50;

/** A message as the server sends it. */
export interface ChatMessageDto {
  id: string;
  tableId: string;
  senderPlayerId: string;
  senderName: string;
  content: string;
  clientId: string | null;
  sentAt: string;
}

/**
 * A message in the conversation. Our own sends appear at once as `pending`, become
 * `sent` when the server has stored them, and `failed` -- never shown as sent -- if it
 * refused or could not be reached.
 */
export interface ChatMessage {
  /** The server's id; absent until a send is stored. */
  id: string | null;
  /** Our id for a message we sent, which the server echoes back. */
  clientId: string | null;
  senderPlayerId: string;
  senderName: string;
  content: string;
  sentAt: string;
  status: 'sent' | 'pending' | 'failed';
  error?: string;
}

/** A line somebody at the table has just said, for the bubble over their seat. */
export interface SpokenLine {
  playerId: string;
  text: string;
}

/**
 * One table's chat: the conversation, whether the panel is open, and what has arrived
 * unread while it was shut.
 *
 * <p>Messages arrive on the player's own WebSocket queue for the table, which the server
 * only feeds to accounts seated there; history comes from the REST endpoint, read on
 * start and again after every reconnect to fill whatever was missed while the connection
 * was down. Everything is keyed by message id, so the same message arriving both ways --
 * or twice after a reconnect -- is shown once.
 *
 * <p>Nothing here touches the game. A chat failure stays in the chat.
 */
@Injectable()
export class TableChatService implements OnDestroy {
  private readonly http = inject(HttpClient);
  private readonly websocket = inject(WebSocketService);

  private tableId: string | null = null;
  private feed: StompSubscription | null = null;
  private connection: Subscription | null = null;
  /** Incremented per table, so a late answer for a table we have left is ignored. */
  private session = 0;

  private readonly _messages = signal<ChatMessage[]>([]);
  readonly messages = this._messages.asReadonly();

  readonly isOpen = signal(false);
  /** What there is to see in the shut panel: news, and sends of our own that failed. */
  readonly unread = signal(0);

  /** The viewer's seat, which is how their own messages are told apart. */
  readonly viewerPlayerId = signal<string | null>(null);

  /** The table has said the viewer holds no seat there: they are watching. */
  private spectating = false;

  /** The live feed is up. While it is not, the panel says so; sending still works. */
  readonly connected = signal(false);

  /** Set when the viewer cannot use this table's chat at all (not seated). */
  readonly unavailable = signal<string | null>(null);

  readonly hasOlder = signal(true);
  readonly loadingOlder = signal(false);

  readonly hasMessages = computed(() => this._messages().length > 0);

  /**
   * Each message as it is said: our own the moment it is sent, everybody else's as it
   * arrives live. History is not news and is not repeated here.
   */
  private readonly _spoken = new Subject<SpokenLine>();
  readonly spoken$ = this._spoken.asObservable();

  /** Joins a table's chat, leaving any other first. */
  start(tableId: string): void {
    if (this.tableId === tableId) return;
    this.stop();
    this.tableId = tableId;
    const session = ++this.session;

    // History does not wait for the live feed: it is there even if the socket is not.
    // It does wait for a seat, the only thing that may read it.
    if (this.viewerPlayerId()) {
      this.loadLatest(tableId, session);
    } else if (this.spectating) {
      this.unavailable.set(SEATED_ONLY);
    }
    let first = true;

    this.connection = this.websocket.connectionStatus$.subscribe(up => {
      this.connected.set(up);
      if (!up) {
        this.feed = null;
        first = false;
        return;
      }
      if (session !== this.session) return;
      this.attachFeed(tableId);
      // Anything said while the connection was down is fetched, not lost.
      if (!first && this.viewerPlayerId()) this.loadLatest(tableId, session);
      first = false;
    });
  }

  /**
   * Who is viewing: their seat, null for somebody watching, or undefined while the table
   * has not said yet.
   *
   * <p>Only a seat may read a table's chat, so a spectator is told as much without the
   * server being asked -- asking only earns a refusal -- and the history is fetched the
   * moment they sit down rather than at the next reconnect.
   */
  setViewer(playerId: string | null | undefined): void {
    if (playerId === undefined) return;
    const before = this.viewerPlayerId();
    this.spectating = playerId === null;
    this.viewerPlayerId.set(playerId);
    if (!playerId) {
      this.unavailable.set(SEATED_ONLY);
      return;
    }
    if (playerId !== before) {
      this.unavailable.set(null);
      if (this.tableId) this.loadLatest(this.tableId, this.session);
    }
  }

  /** Leaves the table's chat: no more messages arrive, and nothing is kept. */
  stop(): void {
    this.session++;
    this.detachFeed();
    this.connection?.unsubscribe();
    this.connection = null;
    this.tableId = null;
    this._messages.set([]);
    this.unread.set(0);
    this.unavailable.set(null);
    this.hasOlder.set(true);
    this.isOpen.set(false);
  }

  ngOnDestroy(): void {
    this.stop();
  }

  open(): void {
    this.isOpen.set(true);
    this.unread.set(0);
  }

  close(): void {
    this.isOpen.set(false);
  }

  toggle(): void {
    if (this.isOpen()) this.close();
    else this.open();
  }

  isMine(message: ChatMessage): boolean {
    return message.status !== 'sent' || message.senderPlayerId === this.viewerPlayerId();
  }

  /** Sends a message, showing it at once and confirming it when the server has it. */
  send(text: string): boolean {
    const content = text.replace(/\s+/g, ' ').trim();
    const tableId = this.tableId;
    if (!content || content.length > CHAT_MAX_LENGTH || !tableId) return false;

    const clientId = newClientId();
    this._messages.update(list => [...list, {
      id: null,
      clientId,
      senderPlayerId: this.viewerPlayerId() ?? '',
      senderName: '',
      content,
      sentAt: new Date().toISOString(),
      status: 'pending',
    }]);
    const me = this.viewerPlayerId();
    if (me) this._spoken.next({ playerId: me, text: content });
    this.post(tableId, content, clientId);
    return true;
  }

  /** Sends a failed message again, under the same id so it cannot be stored twice. */
  retry(message: ChatMessage): void {
    const tableId = this.tableId;
    if (!tableId || message.status !== 'failed' || !message.clientId) return;
    this.updateByClientId(message.clientId, m => ({ ...m, status: 'pending', error: undefined }));
    this.post(tableId, message.content, message.clientId);
  }

  /** Fetches the page of history before the oldest message shown. */
  loadOlder(): void {
    const tableId = this.tableId;
    const oldest = this._messages().find(m => m.status === 'sent');
    if (!tableId || !oldest || !this.hasOlder() || this.loadingOlder()) return;

    const session = this.session;
    this.loadingOlder.set(true);
    const params = new HttpParams().set('before', oldest.sentAt).set('limit', HISTORY_PAGE);
    this.http.get<ChatMessageDto[]>(this.url(tableId), { params, ...ownErrors() }).subscribe({
      next: page => {
        if (session !== this.session) return;
        this.loadingOlder.set(false);
        this.hasOlder.set(page.length >= HISTORY_PAGE);
        this.merge(page, false);
      },
      error: () => {
        if (session === this.session) this.loadingOlder.set(false);
      },
    });
  }

  // ------------------------------------------------------------------ plumbing --

  private url(tableId: string): string {
    return `${environment.apiUrl}/v1/poker/tables/${tableId}/chat`;
  }

  private attachFeed(tableId: string): void {
    this.detachFeed();
    this.feed = this.websocket.subscribeToDestination(`/user/queue/chat/${tableId}`, body => {
      try {
        const message = JSON.parse(body) as ChatMessageDto;
        if (message.tableId !== tableId) return;
        // Our own sends from this page replace their pending copy and are not news here;
        // one sent from another device of ours is.
        for (const said of this.merge([message], true)) {
          this._spoken.next({ playerId: said.senderPlayerId, text: said.content });
        }
      } catch {
        // Not a chat message; nothing to show.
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

  private loadLatest(tableId: string, session: number): void {
    const params = new HttpParams().set('limit', HISTORY_PAGE);
    this.http.get<ChatMessageDto[]>(this.url(tableId), { params, ...ownErrors() }).subscribe({
      next: page => {
        if (session !== this.session) return;
        this.unavailable.set(null);
        if (!this.hasMessages()) this.hasOlder.set(page.length >= HISTORY_PAGE);
        // The first load is history, not news; later ones fill a gap and may be news.
        this.merge(page, this.hasMessages());
      },
      error: (err: HttpErrorResponse) => {
        if (session !== this.session) return;
        if (err.status === 403) {
          this.unavailable.set(SEATED_ONLY);
        }
      },
    });
  }

  private post(tableId: string, content: string, clientId: string): void {
    const session = this.session;
    this.http.post<ChatMessageDto>(this.url(tableId), { content, clientId }, ownErrors()).subscribe({
      next: saved => {
        if (session === this.session) this.merge([saved], false);
      },
      error: (err: HttpErrorResponse) => {
        if (session !== this.session) return;
        this.updateByClientId(clientId, m => ({ ...m, status: 'failed', error: failureReason(err) }));
        // Sending shuts the panel, so a failure would otherwise pass unseen.
        if (!this.isOpen()) this.unread.update(n => n + 1);
      },
    });
  }

  /**
   * Adds server messages, once each, in time order. A message we sent replaces its
   * pending copy. `live` marks messages that are news, which count as unread while the
   * panel is shut -- unless they are our own.
   *
   * @returns the messages that were new, not counting our own sends coming back
   */
  private merge(incoming: ChatMessageDto[], live: boolean): ChatMessageDto[] {
    if (incoming.length === 0) return [];
    let added = 0;
    const fresh: ChatMessageDto[] = [];

    this._messages.update(current => {
      const list = [...current];
      for (const dto of incoming) {
        if (list.some(m => m.id === dto.id)) continue;
        const message: ChatMessage = {
          id: dto.id,
          clientId: dto.clientId,
          senderPlayerId: dto.senderPlayerId,
          senderName: dto.senderName,
          content: dto.content,
          sentAt: dto.sentAt,
          status: 'sent',
        };
        const pending = dto.clientId ? list.findIndex(m => m.id === null && m.clientId === dto.clientId) : -1;
        if (pending >= 0) {
          list[pending] = message;
          continue;
        }
        list.push(message);
        fresh.push(dto);
        if (live && dto.senderPlayerId !== this.viewerPlayerId()) added++;
      }
      // Stored messages in server time order; anything still pending stays at the end.
      const sent = list.filter(m => m.status === 'sent').sort((a, b) => Date.parse(a.sentAt) - Date.parse(b.sentAt));
      return [...sent, ...list.filter(m => m.status !== 'sent')];
    });

    if (added > 0 && !this.isOpen()) {
      this.unread.update(n => n + added);
    }
    return fresh;
  }

  private updateByClientId(clientId: string, change: (m: ChatMessage) => ChatMessage): void {
    this._messages.update(list => list.map(m => (m.clientId === clientId && m.id === null ? change(m) : m)));
  }
}

function failureReason(err: HttpErrorResponse): string {
  if (err.status === 0) return 'Not sent: no connection.';
  if (err.status === 429) return 'Not sent: slow down a little.';
  if (err.status === 403) return 'Not sent: only seated players can chat.';
  return err.error?.message ? `Not sent: ${err.error.message}` : 'Not sent.';
}

/** A random id for a send, made of the characters the server accepts. */
function newClientId(): string {
  const random = globalThis.crypto?.randomUUID?.();
  if (random) return random;
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 12)}`;
}
