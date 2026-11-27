import { Injectable, inject, signal, computed } from '@angular/core';
import { BehaviorSubject, Subject } from 'rxjs';
import { TournamentMessage } from '../model/tournament';
import { AuthService } from './auth.service';
import { Game } from '../model/game';
import { environment } from '../../environments/environment';

// The service previously relied on SockJS/Stomp being present as globals from
// <script> tags. Nothing ever loaded them, so connect() threw "SockJS is not
// defined" and the whole real-time layer was dead. @stomp/stompjs is a proper
// dependency and talks to the backend's native /ws endpoint, so no SockJS shim
// is needed.
import { Client, IFrame, StompSubscription } from '@stomp/stompjs';





export enum ConnectionState {
  DISCONNECTED = 'DISCONNECTED',
  CONNECTING = 'CONNECTING',
  CONNECTED = 'CONNECTED',
  RECONNECTING = 'RECONNECTING',
  ERROR = 'ERROR'
}

export interface GameUpdateMessage {
  /**
   * The table the message came from: the feed it arrived on, stamped by this service.
   * Several tables can be open at once, and every message names its own.
   */
  tableId?: string;
  type: string;
  /**
   * The backend's WebSocketGameUpdateMessage record names this field `game`.
   * It is normalised to `gameState` on arrival so consumers have one shape to
   * read; both are populated for safety.
   */
  gameState: Game | null;
  game?: Game | null;
  action?: PlayerActionMessage | null;
  /** On a PLAYER_ACTION, who did what. */
  payload?: PlayerActionMessage | null;
  message: string;
  timestamp?: number;
  /** The table's own count of its broadcasts, one up each time. */
  sequenceNumber?: number | null;
  /**
   * Which run of numbers `sequenceNumber` belongs to. It changes when the server starts
   * counting again from one -- a restart -- so a low number then is news, not a replay.
   */
  sequenceEpoch?: string | null;
  /** Missed while the connection was down, and caught up on after it came back. */
  replayed?: boolean;
}

export interface PlayerActionMessage {
  playerId: string;
  playerName?: string;
  action: string;
  amount: number;
  remainingChips?: number;
  currentBet?: number;
}

export interface ReconnectRequest {
  gameId: string;
  lastEventSequence: number;
  lastKnownPhase: string | null;
  disconnectedAt: string;
}

export interface GameStateSnapshot {
  success: boolean;
  error?: string;
  game: Game | null;
  currentPlayerId?: string;
  missedEvents: GameUpdateMessage[];
  lastEventSequence: number;
  serverTime: string;
  sessionId?: string;
}




/** One open table's feed: its two subscriptions and where its event sequence has got to. */
interface TableFeed {
  gameId: string;
  /** The table's shared topic, which every watcher receives. */
  shared: StompSubscription | null;
  /** The player's own queue for this table, which carries their hole cards. */
  own: StompSubscription | null;
  lastSequence: number;
  /** The run of numbers {@link lastSequence} counts in, once the server has named one. */
  epoch: string | null;
  lastPhase: string | null;
}

const RECONNECT_CONFIG = {
  INITIAL_DELAY_MS: 1000,      
  MAX_DELAY_MS: 30000,         
  MULTIPLIER: 2,               
  MAX_ATTEMPTS: 10,            
  JITTER_FACTOR: 0.2           
};




@Injectable({
  providedIn: 'root'
})
export class WebSocketService {
  private readonly authService = inject(AuthService);
  
  
  private readonly WEBSOCKET_URL = environment.wsUrl || 'http://localhost:8080/ws';
  
  
  private stompClient: Client | null = null;

  /**
   * One feed per open table -- a player can have several open at once -- each with its
   * shared topic, its private queue (where the player's own cards arrive), and its own
   * place in that table's event sequence.
   */
  private readonly tableFeeds = new Map<string, TableFeed>();
  private userQueueSubscription: StompSubscription | null = null;
  private stateRecoverySubscription: StompSubscription | null = null;

  /**
   * The tournament feed this client follows, if any: a destination rather than a live
   * subscription, so it can be re-attached every time the socket comes back.
   */
  private tournamentTopic: string | null = null;
  private tournamentSubscription: StompSubscription | null = null;

  
  
  
  
  
  readonly connectionState = signal<ConnectionState>(ConnectionState.DISCONNECTED);
  readonly currentGameId = signal<string | null>(null);
  readonly lastEventSequence = signal<number>(0);
  readonly reconnectAttemptsRemaining = signal<number>(RECONNECT_CONFIG.MAX_ATTEMPTS);
  
  
  readonly isConnected = computed(() => this.connectionState() === ConnectionState.CONNECTED);
  readonly isReconnecting = computed(() => this.connectionState() === ConnectionState.RECONNECTING);

  
  
  
  
  
  private connectionStatusSubject = new BehaviorSubject<boolean>(false);
  public connectionStatus$ = this.connectionStatusSubject.asObservable();

  
  private gameUpdatesSubject = new Subject<GameUpdateMessage>();
  public gameUpdates$ = this.gameUpdatesSubject.asObservable();

  /**
   * Updates addressed to this player alone, and the only ones carrying their hole cards.
   *
   * Kept separate from {@link gameUpdates$} because the two are applied differently: a
   * shared broadcast has to be merged over the cards already held, while a private view
   * is authoritative and replaces them.
   */
  private privateGameUpdatesSubject = new Subject<GameUpdateMessage>();
  public privateGameUpdates$ = this.privateGameUpdatesSubject.asObservable();

  
  /**
   * A table whose feed has skipped: broadcasts went missing between two that arrived, or
   * the server started counting afresh. The update that showed it is delivered as usual
   * -- each carries the whole table -- but anything animating from the old one is out of
   * date. Emits the table's id.
   */
  private resyncSubject = new Subject<string>();
  public resyncs$ = this.resyncSubject.asObservable();

  private stateSnapshotSubject = new Subject<GameStateSnapshot>();
  public stateSnapshot$ = this.stateSnapshotSubject.asObservable();

  
  private errorSubject = new Subject<string>();
  public errors$ = this.errorSubject.asObservable();

  /** Tournament events: levels, breaks, eliminations, table moves, results. */
  private tournamentUpdatesSubject = new Subject<TournamentMessage>();
  public tournamentUpdates$ = this.tournamentUpdatesSubject.asObservable();

  /**
   * Notices for the signed-in player alone -- registered, started, moved to another table,
   * out, offered a rebuy, a result -- from `/user/queue/tournament`. Subscribed whenever the
   * socket is up, so they arrive wherever the player is in the app.
   */
  private tournamentNoticesSubject = new Subject<TournamentMessage>();
  public tournamentNotices$ = this.tournamentNoticesSubject.asObservable();
  private tournamentNoticeSubscription: StompSubscription | null = null;

  
  
  
  
  private reconnectAttempts = 0;
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null;
  private disconnectedAt: Date | null = null;
  private lastKnownPhase: string | null = null;

  constructor() {
    
    this.authService.isAuthenticated$.subscribe(isAuth => {
      if (isAuth && this.connectionState() === ConnectionState.DISCONNECTED) {
        this.connect();
      } else if (!isAuth && this.connectionState() !== ConnectionState.DISCONNECTED) {
        this.disconnect();
      }
    });

    // The network is back, or the player is: either is a reason not to wait.
    window.addEventListener('online', () => this.reconnectNow());
    document.addEventListener('visibilitychange', () => {
      if (document.visibilityState === 'visible') this.reconnectNow();
    });
  }

  
  
  

  
  /**
   * Absolute ws:// URL for the STOMP broker.
   *
   * environment.wsUrl is a relative path ('/ws') so the Angular dev-server proxy can
   * forward it, but brokerURL needs a full URL. Derived from the page origin, which
   * keeps it correct behind the dev proxy and in production alike.
   */
  private resolveBrokerUrl(): string {
    const configured = this.WEBSOCKET_URL;
    if (configured.startsWith('ws://') || configured.startsWith('wss://')) {
      return configured;
    }
    const scheme = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
    const path = configured.startsWith('/') ? configured : `/${configured}`;
    return `${scheme}//${window.location.host}${path}`;
  }

  connect(): void {
    if (this.connectionState() === ConnectionState.CONNECTED ||
        this.connectionState() === ConnectionState.CONNECTING) {
      return;
    }

    const token = this.authService.getToken();
    if (!token) {
      console.warn('[WebSocket] Cannot connect: No authentication token');
      this.connectionState.set(ConnectionState.ERROR);
      return;
    }

    this.connectionState.set(ConnectionState.CONNECTING);

    // The server takes a connection with a sign-in that has run out for nobody's: the
    // table's feed would arrive, and the player's own cards never would.
    if (this.authService.tokenExpired()) {
      this.authService.refreshToken().subscribe({
        next: () => {
          this.connectionState.set(ConnectionState.DISCONNECTED);
          this.connect();
        },
        error: (error: unknown) => this.handleConnectionError(error),
      });
      return;
    }

    console.log(`[WebSocket] Connecting to ${this.WEBSOCKET_URL}`);

    // A failed connection is retried with a new client, and the old one does not go
    // quietly: its socket closing later would report the new connection lost -- dropping
    // every table's subscriptions while still connected, so the page hears nothing more
    // until it is reloaded. Only the current client speaks for the connection, and the
    // old one is shut down before it is replaced.
    this.retireClient();

    try {
      const client: Client = new Client({
        brokerURL: this.resolveBrokerUrl(),
        connectHeaders: { Authorization: `Bearer ${token}` },
        // The library reconnects on its own; this service also has its own
        // backoff, so leave the built-in one off to avoid two competing loops.
        reconnectDelay: 0,
        heartbeatIncoming: 10000,
        heartbeatOutgoing: 10000,
        debug: environment.production ? () => undefined : (msg: string) => console.debug('[STOMP]', msg),
        onConnect: (frame: IFrame) => { if (client === this.stompClient) this.onConnected(frame); },
        onStompError: (frame: IFrame) => { if (client === this.stompClient) this.onConnectionError(frame); },
        onWebSocketError: (event: Event) => { if (client === this.stompClient) this.onConnectionError(event); },
        onWebSocketClose: () => { if (client === this.stompClient) this.onDisconnected(); },
      });

      this.stompClient = client;
      client.activate();

    } catch (error: unknown) {
      console.error('[WebSocket] Failed to create connection:', error);
      this.handleConnectionError(error);
    }
  }

  /** Lets go of the client in hand, if any, closing its socket if it still has one. */
  private retireClient(): void {
    const old = this.stompClient;
    if (!old) return;
    this.stompClient = null;
    try {
      void old.deactivate();
    } catch (e) {
      console.warn('[WebSocket] Error closing the previous connection:', e);
    }
  }


  disconnect(): void {
    this.cancelReconnectTimer();
    
    if (this.stompClient) {
      try {
        
        this.cleanupSubscriptions();
        this.detachTournamentSubscription();
        this.detachTournamentNotices();
        
        if (this.stompClient.connected) {
          void this.stompClient.deactivate();
          console.log('[WebSocket] Disconnected gracefully');
        }
      } catch (e) {
        console.warn('[WebSocket] Error during disconnect:', e);
      }
      
      this.stompClient = null;
    }

    this.connectionState.set(ConnectionState.DISCONNECTED);
    this.connectionStatusSubject.next(false);
    this.currentGameId.set(null);
    this.resetReconnectState();
  }

  
  forceReconnect(): void {
    console.log('[WebSocket] Force reconnect requested');
    this.resetReconnectState();
    this.disconnect();
    setTimeout(() => this.connect(), 100);
  }

  
  
  

  /**
   * Subscribes to one destination on the live connection, for a feature that manages its
   * own subscription (table chat). Returns null when not connected. A dropped connection
   * takes the subscription with it, so callers subscribe again whenever
   * {@link connectionStatus$} reports the connection back.
   */
  subscribeToDestination(destination: string, onMessage: (body: string) => void): StompSubscription | null {
    if (!this.stompClient?.connected) {
      return null;
    }
    return this.stompClient.subscribe(destination, (message: { body: string }) => onMessage(message.body));
  }

  private onConnected(frame: unknown): void {
    console.log('[WebSocket] Connected successfully:', frame);
    
    this.connectionState.set(ConnectionState.CONNECTED);
    this.connectionStatusSubject.next(true);
    this.resetReconnectState();
    this.attachTournamentSubscription();
    this.attachTournamentNotices();

    
    if (this.disconnectedAt) {
      for (const gameId of this.tableFeeds.keys()) {
        this.requestStateRecovery(gameId);
      }
    }
  }

  private onDisconnected(): void {
    console.log('[WebSocket] Connection lost');
    // The subscriptions went with the connection; the tables re-subscribe when it is back.
    for (const feed of this.tableFeeds.values()) {
      feed.shared = null;
      feed.own = null;
    }
    this.userQueueSubscription = null;
    this.stateRecoverySubscription = null;

    this.disconnectedAt = new Date();
    this.connectionStatusSubject.next(false);
    
    
    if (this.authService.isAuthenticated()) {
      this.connectionState.set(ConnectionState.RECONNECTING);
      this.scheduleReconnect();
    } else {
      this.connectionState.set(ConnectionState.DISCONNECTED);
    }
  }

  private onConnectionError(error: unknown): void {
    console.error('[WebSocket] Connection error:', error);
    this.handleConnectionError(error);
  }

  
  
  

  private scheduleReconnect(): void {
    // Never given up on while somebody is signed in: a table left open through a long
    // outage would otherwise stay deaf until it was reloaded, with turns going by unseen.
    this.reconnectAttempts++;
    this.reconnectAttemptsRemaining.set(Math.max(0, RECONNECT_CONFIG.MAX_ATTEMPTS - this.reconnectAttempts));
    if (this.reconnectAttempts === RECONNECT_CONFIG.MAX_ATTEMPTS) {
      this.errorSubject.next('Connection lost. Still trying to reconnect.');
    }

    const delay = this.calculateBackoffDelay();
    console.log(`[WebSocket] Reconnecting in ${delay}ms (attempt ${this.reconnectAttempts})`);

    this.cancelReconnectTimer();
    this.reconnectTimer = setTimeout(() => {
      if (this.connectionState() === ConnectionState.RECONNECTING) {
        this.connect();
      }
    }, delay);
  }

  
  private calculateBackoffDelay(): number {
    const exponentialDelay = RECONNECT_CONFIG.INITIAL_DELAY_MS * 
      Math.pow(RECONNECT_CONFIG.MULTIPLIER, this.reconnectAttempts - 1);
    
    const cappedDelay = Math.min(exponentialDelay, RECONNECT_CONFIG.MAX_DELAY_MS);
    
    
    const jitter = cappedDelay * RECONNECT_CONFIG.JITTER_FACTOR * (Math.random() * 2 - 1);
    
    return Math.round(cappedDelay + jitter);
  }

  /** Tries at once, rather than when the next attempt is due. */
  private reconnectNow(): void {
    if (this.connectionState() !== ConnectionState.RECONNECTING || !this.reconnectTimer) return;
    this.cancelReconnectTimer();
    this.connect();
  }

  private cancelReconnectTimer(): void {
    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
  }

  private resetReconnectState(): void {
    this.reconnectAttempts = 0;
    this.reconnectAttemptsRemaining.set(RECONNECT_CONFIG.MAX_ATTEMPTS);
    this.cancelReconnectTimer();
  }

  
  
  

  
  /**
   * Follows one table, alongside any others already followed. Following a table that is
   * already followed replaces its feed rather than adding a second one, so a table that
   * re-subscribes after a reconnect never receives each message twice.
   */
  subscribeToGame(gameId: string): void {
    if (this.connectionState() !== ConnectionState.CONNECTED || !this.stompClient) {
      console.warn('[WebSocket] Cannot subscribe: Not connected');
      return;
    }

    const existing = this.tableFeeds.get(gameId);
    if (existing) {
      this.detachFeed(existing);
    }
    const feed: TableFeed = existing ?? { gameId, shared: null, own: null, lastSequence: 0, epoch: null, lastPhase: null };
    this.tableFeeds.set(gameId, feed);
    this.currentGameId.set(gameId);
    console.log(`[WebSocket] Subscribing to game: ${gameId}`);

    feed.shared = this.stompClient.subscribe(
      `/topic/game/${gameId}`,
      (message: { body: string }) => this.handleGameUpdate(feed, message)
    );

    // The server addresses one of these to each seated player. It is where our own two
    // cards arrive -- the shared topic above never carries them, for anyone.
    feed.own = this.stompClient.subscribe(
      `/user/queue/game/${gameId}`,
      (message: { body: string }) => this.handlePrivateGameUpdate(feed, message)
    );

    // The account-wide queues serve every table, so they are subscribed once.
    if (!this.userQueueSubscription) {
      this.userQueueSubscription = this.stompClient.subscribe(
        '/user/queue/messages',
        (message: { body: string }) => this.handleUserMessage(message)
      );
    }
    if (!this.stateRecoverySubscription) {
      this.stateRecoverySubscription = this.stompClient.subscribe(
        '/user/queue/state',
        (message: { body: string }) => this.handleStateRecovery(message)
      );
    }
  }

  /** The tables currently followed. */
  followedTables(): string[] {
    return [...this.tableFeeds.keys()];
  }

  
  /**
   * Follows one tournament's events, or the lobby's (`'lobby'`), until told otherwise.
   *
   * Safe to call before the socket is up: the feed is attached as soon as it connects,
   * and again after every reconnect -- including the one a table page causes when it
   * tears its own connection down.
   */
  subscribeToTournament(tournamentId: string | 'lobby'): void {
    this.tournamentTopic = this.topicFor(tournamentId);
    this.attachTournamentSubscription();
    if (this.connectionState() === ConnectionState.DISCONNECTED || this.connectionState() === ConnectionState.ERROR) {
      this.connect();
    }
  }

  /**
   * Stops following a tournament feed. Given an id, only stops if that is still the feed
   * being followed -- a page tearing down must not cancel the feed the next page has
   * just asked for.
   */
  unsubscribeFromTournament(tournamentId?: string | 'lobby'): void {
    if (tournamentId !== undefined && this.tournamentTopic !== this.topicFor(tournamentId)) {
      return;
    }
    this.tournamentTopic = null;
    this.detachTournamentSubscription();
  }

  private topicFor(tournamentId: string | 'lobby'): string {
    return tournamentId === 'lobby' ? '/topic/tournaments/lobby' : `/topic/tournament/${tournamentId}`;
  }

  private attachTournamentSubscription(): void {
    this.detachTournamentSubscription();
    if (!this.tournamentTopic || !this.stompClient || this.connectionState() !== ConnectionState.CONNECTED) {
      return;
    }
    this.tournamentSubscription = this.stompClient.subscribe(
      this.tournamentTopic,
      (message: { body: string }) => {
        try {
          this.tournamentUpdatesSubject.next(JSON.parse(message.body) as TournamentMessage);
        } catch (error) {
          console.error('[WebSocket] Failed to parse tournament update:', error);
        }
      }
    );
  }

  private attachTournamentNotices(): void {
    this.detachTournamentNotices();
    if (!this.stompClient || this.connectionState() !== ConnectionState.CONNECTED) {
      return;
    }
    this.tournamentNoticeSubscription = this.stompClient.subscribe(
      '/user/queue/tournament',
      (message: { body: string }) => {
        try {
          this.tournamentNoticesSubject.next(JSON.parse(message.body) as TournamentMessage);
        } catch (error) {
          console.error('[WebSocket] Failed to parse tournament notice:', error);
        }
      }
    );
  }

  private detachTournamentNotices(): void {
    if (this.tournamentNoticeSubscription) {
      try { this.tournamentNoticeSubscription.unsubscribe(); } catch { /* ignore unsubscribe errors */ }
      this.tournamentNoticeSubscription = null;
    }
  }

  private detachTournamentSubscription(): void {
    if (this.tournamentSubscription) {
      try { this.tournamentSubscription.unsubscribe(); } catch { /* ignore unsubscribe errors */ }
      this.tournamentSubscription = null;
    }
  }

  /**
   * Stops following one table, leaving the others open; with no table named, stops
   * following every table.
   */
  unsubscribeFromGame(gameId?: string): void {
    const feeds = gameId === undefined
      ? [...this.tableFeeds.values()]
      : [this.tableFeeds.get(gameId)].filter((f): f is TableFeed => !!f);
    for (const feed of feeds) {
      this.detachFeed(feed);
      this.tableFeeds.delete(feed.gameId);
    }
    if (this.tableFeeds.size === 0) {
      this.detachAccountQueues();
      this.currentGameId.set(null);
      this.lastEventSequence.set(0);
      this.lastKnownPhase = null;
    } else if (gameId !== undefined && this.currentGameId() === gameId) {
      this.currentGameId.set([...this.tableFeeds.keys()].at(-1) ?? null);
    }
    console.log('[WebSocket] Unsubscribed from game', gameId ?? '(all)');
  }

  private detachFeed(feed: TableFeed): void {
    for (const subscription of [feed.shared, feed.own]) {
      try { subscription?.unsubscribe(); } catch { /* the connection it belonged to may be gone */ }
    }
    feed.shared = null;
    feed.own = null;
  }

  private cleanupSubscriptions(): void {
    for (const feed of this.tableFeeds.values()) {
      this.detachFeed(feed);
    }
    this.detachAccountQueues();
  }

  private detachAccountQueues(): void {
    if (this.userQueueSubscription) {
      try { this.userQueueSubscription.unsubscribe(); } catch { /* ignore unsubscribe errors */ }
      this.userQueueSubscription = null;
    }
    if (this.stateRecoverySubscription) {
      try { this.stateRecoverySubscription.unsubscribe(); } catch { /* ignore unsubscribe errors */ }
      this.stateRecoverySubscription = null;
    }
  }

  
  
  

  private handleGameUpdate(feed: TableFeed, message: { body: string }): void {
    try {
      const gameUpdate: GameUpdateMessage = JSON.parse(message.body);
      gameUpdate.tableId = feed.gameId;

      // The wire format calls it `game`; normalise before anything reads it.
      if (!gameUpdate.gameState && gameUpdate.game) {
        gameUpdate.gameState = gameUpdate.game;
      }

      // Each table numbers its own events: one table's sequence says nothing about another's.
      let skipped = false;
      const sequence = gameUpdate.sequenceNumber;
      if (sequence !== undefined && sequence !== null) {
        const epoch = gameUpdate.sequenceEpoch ?? null;
        if (feed.epoch !== null && epoch !== feed.epoch) {
          // The server is counting again from the start: whatever came before is gone.
          feed.lastSequence = 0;
          skipped = true;
        }
        feed.epoch = epoch;
        if (feed.lastSequence > 0 && sequence <= feed.lastSequence) {
          console.warn('[WebSocket] Ignoring out-of-order event:', sequence, '<=', feed.lastSequence);
          return;
        }
        skipped ||= feed.lastSequence > 0 && sequence > feed.lastSequence + 1;
        feed.lastSequence = sequence;
        this.lastEventSequence.set(sequence);
      }

      if (gameUpdate.gameState?.phase) {
        feed.lastPhase = gameUpdate.gameState.phase;
        this.lastKnownPhase = gameUpdate.gameState.phase;
      }

      this.gameUpdatesSubject.next(gameUpdate);
      if (skipped) this.resyncSubject.next(feed.gameId);
    } catch (error: unknown) {
      console.error('[WebSocket] Error parsing game update:', error);
      this.errorSubject.next('Failed to parse game update');
    }
  }

  /**
   * Handles the per-player view delivered to `/user/queue/game/{id}`.
   *
   * Deliberately skips the sequence-number gate applied to broadcasts: these messages
   * are numbered on their own destination, and dropping one would leave the player
   * looking at a hand whose cards never arrived.
   */
  private handlePrivateGameUpdate(feed: TableFeed, message: { body: string }): void {
    try {
      const update: GameUpdateMessage = JSON.parse(message.body);
      update.tableId = feed.gameId;

      if (!update.gameState && update.game) {
        update.gameState = update.game;
      }

      if (update.gameState?.phase) {
        feed.lastPhase = update.gameState.phase;
        this.lastKnownPhase = update.gameState.phase;
      }

      this.privateGameUpdatesSubject.next(update);
    } catch (error: unknown) {
      console.error('[WebSocket] Error parsing private game update:', error);
      this.errorSubject.next('Failed to parse private game update');
    }
  }

  private handleUserMessage(message: { body: string }): void {
    try {
      const userMessage = JSON.parse(message.body);
      console.log('[WebSocket] Received personal message:', userMessage);
    } catch (error: unknown) {
      console.error('[WebSocket] Error parsing personal message:', error);
    }
  }

  private handleStateRecovery(message: { body: string }): void {
    try {
      const snapshot: GameStateSnapshot = JSON.parse(message.body);
      console.log('[WebSocket] State recovery received:', snapshot);
      
      if (snapshot.success) {
        
        this.lastEventSequence.set(snapshot.lastEventSequence);
        
        
        const tableId = snapshot.game?.id;
        for (const event of snapshot.missedEvents) {
          this.gameUpdatesSubject.next({ ...event, tableId: event.tableId ?? tableId, replayed: true });
        }
        
        
        this.stateSnapshotSubject.next(snapshot);
      } else {
        console.error('[WebSocket] State recovery failed:', snapshot.error);
        this.errorSubject.next(snapshot.error || 'State recovery failed');
      }
      
      
      this.disconnectedAt = null;
      
    } catch (error: unknown) {
      console.error('[WebSocket] Error parsing state recovery:', error);
      this.errorSubject.next('Failed to parse state recovery');
    }
  }

  
  
  

  
  private requestStateRecovery(gameId: string): void {
    if (!this.stompClient || this.connectionState() !== ConnectionState.CONNECTED) {
      console.warn('[WebSocket] Cannot request state recovery: Not connected');
      return;
    }

    const feed = this.tableFeeds.get(gameId);
    const request: ReconnectRequest = {
      gameId: gameId,
      lastEventSequence: feed?.lastSequence ?? this.lastEventSequence(),
      lastKnownPhase: feed?.lastPhase ?? this.lastKnownPhase,
      disconnectedAt: this.disconnectedAt?.toISOString() || new Date().toISOString()
    };

    console.log('[WebSocket] Requesting state recovery:', request);

    try {
      this.stompClient.publish({
        destination: '/app/reconnect',
        body: JSON.stringify(request),
      });
    } catch (error: unknown) {
      console.error('[WebSocket] Failed to request state recovery:', error);
      this.errorSubject.next('Failed to request state recovery');
    }
  }

  
  
  

  
  sendPlayerAction(action: PlayerActionMessage): void {
    if (this.connectionState() !== ConnectionState.CONNECTED || !this.stompClient) {
      console.warn('[WebSocket] Cannot send action: Not connected');
      return;
    }

    const gameId = this.currentGameId();
    if (!gameId) {
      console.warn('[WebSocket] Cannot send action: No game selected');
      return;
    }

    try {
      this.stompClient.publish({
        destination: `/app/game/${gameId}/action`,
        body: JSON.stringify(action),
      });
      console.log('[WebSocket] Player action sent:', action);
    } catch (error: unknown) {
      console.error('[WebSocket] Failed to send player action:', error);
      this.errorSubject.next('Failed to send player action');
    }
  }

  
  joinGame(playerName: string): void {
    if (this.connectionState() !== ConnectionState.CONNECTED || !this.stompClient) {
      console.warn('[WebSocket] Cannot join game: Not connected');
      return;
    }

    const gameId = this.currentGameId();
    if (!gameId) {
      console.warn('[WebSocket] Cannot join game: No game selected');
      return;
    }

    try {
      this.stompClient.publish({
        destination: `/app/game/${gameId}/join`,
        body: JSON.stringify(playerName),
      });
      console.log('[WebSocket] Joined game:', gameId);
    } catch (error: unknown) {
      console.error('[WebSocket] Failed to join game:', error);
      this.errorSubject.next('Failed to join game');
    }
  }

  
  leaveGame(playerName: string): void {
    if (this.connectionState() !== ConnectionState.CONNECTED || !this.stompClient) {
      return;
    }

    const gameId = this.currentGameId();
    if (!gameId) {
      return;
    }

    try {
      this.stompClient.publish({
        destination: `/app/game/${gameId}/leave`,
        body: JSON.stringify(playerName),
      });
      console.log('[WebSocket] Left game:', gameId);
    } catch (error: unknown) {
      console.error('[WebSocket] Failed to leave game:', error);
    } finally {
      this.unsubscribeFromGame();
    }
  }

  
  
  

  private handleConnectionError(error: unknown): void {
    this.connectionStatusSubject.next(false);
    
    let errorMessage = 'WebSocket connection failed';
    if (error && typeof error === 'object' && error !== null && 'message' in error) {
      errorMessage += ': ' + (error as { message: string }).message;
    }
    
    this.errorSubject.next(errorMessage);

    
    if (this.authService.isAuthenticated()) {
      this.connectionState.set(ConnectionState.RECONNECTING);
      this.scheduleReconnect();
    } else {
      this.connectionState.set(ConnectionState.ERROR);
    }
  }

  
  
  

  
  getCurrentGameId(): string | null {
    return this.currentGameId();
  }

  
  getConnectionState(): ConnectionState {
    return this.connectionState();
  }
}
