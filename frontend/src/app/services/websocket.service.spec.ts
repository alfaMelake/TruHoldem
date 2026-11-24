import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { BehaviorSubject, Subject, of } from 'rxjs';

import { AuthService } from './auth.service';
import { GameUpdateMessage, WebSocketService } from './websocket.service';

/**
 * A stand-in for `@stomp/stompjs`'s Client.
 *
 * The service builds a real Client in `connect()`, so the module is mocked at the
 * boundary rather than the service being handed a fake. `activate()` does not connect by
 * itself here -- tests drive the lifecycle explicitly through `simulateConnect()`, which
 * is what makes the subscribe assertions deterministic.
 */
class FakeStompClient {
  static latest: FakeStompClient | null = null;

  connected = false;
  activate = jest.fn(() => undefined);
  deactivate = jest.fn(() => Promise.resolve());
  publish = jest.fn();

  /** destination -> the handler the service registered for it. */
  readonly handlers = new Map<string, (message: { body: string }) => void>();
  readonly unsubscribes = new Map<string, jest.Mock>();

  subscribe = jest.fn((destination: string, callback: (message: { body: string }) => void) => {
    this.handlers.set(destination, callback);
    const unsubscribe = jest.fn();
    this.unsubscribes.set(destination, unsubscribe);
    return { id: destination, unsubscribe };
  });

  constructor(public readonly config: Record<string, (arg?: unknown) => void>) {
    FakeStompClient.latest = this;
  }

  simulateConnect(): void {
    this.connected = true;
    this.config['onConnect']?.({ headers: {} });
  }

  simulateStompError(): void {
    this.config['onStompError']?.({ headers: {}, body: 'boom' });
  }

  /** Delivers a message on a destination as the broker would. */
  deliver(destination: string, payload: unknown): void {
    const handler = this.handlers.get(destination);
    if (!handler) {
      throw new Error(`Nothing subscribed to ${destination}`);
    }
    handler({ body: typeof payload === 'string' ? payload : JSON.stringify(payload) });
  }
}

jest.mock('@stomp/stompjs', () => ({
  Client: jest.fn().mockImplementation((config: Record<string, () => void>) =>
    new FakeStompClient(config)
  ),
}));

describe('WebSocketService', () => {
  let service: WebSocketService;
  let isAuthenticatedSubject: BehaviorSubject<boolean>;

  const GAME_ID = 'game-123';
  const PUBLIC_TOPIC = `/topic/game/${GAME_ID}`;
  const PRIVATE_QUEUE = `/user/queue/game/${GAME_ID}`;

  /** Brings the service to CONNECTED and returns the client it built. */
  const connect = (): FakeStompClient => {
    service.connect();
    const client = FakeStompClient.latest as FakeStompClient;
    client.simulateConnect();
    return client;
  };

  beforeEach(() => {
    jest.clearAllMocks();
    FakeStompClient.latest = null;

    isAuthenticatedSubject = new BehaviorSubject<boolean>(false);

    const authServiceMock: Partial<AuthService> = {
      isAuthenticated$: isAuthenticatedSubject.asObservable(),
      getToken: jest.fn().mockReturnValue('test-token'),
      isAuthenticated: jest.fn().mockReturnValue(true),
      tokenExpired: jest.fn().mockReturnValue(false),
      refreshToken: jest.fn().mockReturnValue(of(null)),
    };

    TestBed.configureTestingModule({
      providers: [
        WebSocketService,
        { provide: AuthService, useValue: authServiceMock },
      ],
    });

    service = TestBed.inject(WebSocketService);
  });

  afterEach(() => {
    service.disconnect();
  });

  describe('connection management', () => {
    it('should be created', () => {
      expect(service).toBeTruthy();
    });

    it('should not be connected initially', () => {
      expect(service.isConnected()).toBe(false);
    });

    it('should return null gameId initially', () => {
      expect(service.getCurrentGameId()).toBeNull();
    });

    it('should carry the auth token on the connect frame', () => {
      const client = connect();

      expect(client.activate).toHaveBeenCalled();
      expect(client.config['connectHeaders']).toEqual({
        Authorization: 'Bearer test-token',
      });
    });

    it('should report connected once the broker answers', () => {
      connect();

      expect(service.isConnected()).toBe(true);
    });

    it('should publish connection status', fakeAsync(() => {
      const statuses: boolean[] = [];
      service.connectionStatus$.subscribe(s => statuses.push(s));

      connect();
      tick();

      expect(statuses).toContain(true);
    }));

    it('should not connect without a token', () => {
      (TestBed.inject(AuthService).getToken as jest.Mock).mockReturnValue(null);

      service.connect();

      expect(FakeStompClient.latest).toBeNull();
      expect(service.isConnected()).toBe(false);
    });

    it('should renew a sign-in that has run out before connecting with it', () => {
      const auth = TestBed.inject(AuthService);
      const renewed = new Subject<void>();
      (auth.tokenExpired as jest.Mock).mockReturnValue(true);
      (auth.refreshToken as jest.Mock).mockReturnValue(renewed);

      service.connect();
      expect(FakeStompClient.latest).toBeNull();

      (auth.tokenExpired as jest.Mock).mockReturnValue(false);
      (auth.getToken as jest.Mock).mockReturnValue('new-token');
      renewed.next();
      expect((FakeStompClient.latest as FakeStompClient).config['connectHeaders'] as unknown)
        .toEqual({ Authorization: 'Bearer new-token' });
    });

    it('should go on trying to reconnect, however long it takes', fakeAsync(() => {
      const first = connect();
      first.connected = false;
      first.config['onWebSocketClose']();

      // Each attempt fails as soon as it is made.
      for (let attempt = 0; attempt < 15; attempt++) {
        const before = FakeStompClient.latest;
        tick(40_000);
        expect(FakeStompClient.latest).not.toBe(before);
        (FakeStompClient.latest as FakeStompClient).config['onWebSocketClose']();
      }

      tick(40_000);
      (FakeStompClient.latest as FakeStompClient).simulateConnect();
      expect(service.isConnected()).toBe(true);
      service.disconnect();
    }));

    it('should try at once when the network, or the player, comes back', fakeAsync(() => {
      const drop = (client: FakeStompClient) => {
        client.connected = false;
        client.config['onWebSocketClose']();
      };
      const first = connect();
      drop(first);
      window.dispatchEvent(new Event('online'));
      const second = FakeStompClient.latest as FakeStompClient;
      expect(second).not.toBe(first);

      drop(second);
      document.dispatchEvent(new Event('visibilitychange'));
      const third = FakeStompClient.latest as FakeStompClient;
      expect(third).not.toBe(second);

      // Connected, there is nothing to hurry.
      third.simulateConnect();
      window.dispatchEvent(new Event('online'));
      expect(FakeStompClient.latest).toBe(third);
      service.disconnect();
    }));

    it('should disconnect properly', () => {
      const client = connect();

      service.disconnect();

      expect(client.deactivate).toHaveBeenCalled();
      expect(service.isConnected()).toBe(false);
    });

    it('should surface a broker error', fakeAsync(() => {
      const errors: string[] = [];
      service.errors$.subscribe(e => errors.push(e));

      const client = connect();
      client.simulateStompError();
      tick();

      expect(errors.length).toBeGreaterThan(0);
    }));
  });

  describe('game subscription', () => {
    it('should subscribe to the shared table topic', () => {
      const client = connect();

      service.subscribeToGame(GAME_ID);

      expect(client.subscribe).toHaveBeenCalledWith(PUBLIC_TOPIC, expect.any(Function));
      expect(service.getCurrentGameId()).toBe(GAME_ID);
    });

    it('should also subscribe to its own private queue', () => {
      // This is the destination the player's own hole cards arrive on. Without it a
      // client would see the table but never its own cards.
      const client = connect();

      service.subscribeToGame(GAME_ID);

      expect(client.subscribe).toHaveBeenCalledWith(PRIVATE_QUEUE, expect.any(Function));
    });

    it('should emit broadcasts on gameUpdates$', fakeAsync(() => {
      const client = connect();
      service.subscribeToGame(GAME_ID);

      const received: GameUpdateMessage[] = [];
      service.gameUpdates$.subscribe(u => received.push(u));

      client.deliver(PUBLIC_TOPIC, {
        type: 'GAME_STATE',
        game: { handNumber: 1, players: [] },
        message: 'Game state updated',
      });
      tick();

      expect(received.length).toBe(1);
      // The wire format calls it `game`; consumers read `gameState`.
      expect(received[0].gameState).toBeTruthy();
    }));

    it('should emit private views on their own stream, not the shared one', fakeAsync(() => {
      const client = connect();
      service.subscribeToGame(GAME_ID);

      const broadcasts: GameUpdateMessage[] = [];
      const privates: GameUpdateMessage[] = [];
      service.gameUpdates$.subscribe(u => broadcasts.push(u));
      service.privateGameUpdates$.subscribe(u => privates.push(u));

      client.deliver(PRIVATE_QUEUE, {
        type: 'PRIVATE_STATE',
        game: {
          handNumber: 1,
          players: [{ id: 'p1', hand: [{ suit: 'HEARTS', value: 'ACE' }] }],
        },
        message: 'Game state updated',
      });
      tick();

      expect(privates.length).toBe(1);
      expect(privates[0].gameState?.players[0].hand.length).toBe(1);
      expect(broadcasts.length).toBe(0);
    }));

    it('should handle invalid JSON in a game update', fakeAsync(() => {
      const client = connect();
      service.subscribeToGame(GAME_ID);

      const errors: string[] = [];
      service.errors$.subscribe(e => errors.push(e));

      client.deliver(PUBLIC_TOPIC, 'not json at all');
      tick();

      expect(errors.length).toBe(1);
    }));

    it('should handle invalid JSON in a private update', fakeAsync(() => {
      const client = connect();
      service.subscribeToGame(GAME_ID);

      const errors: string[] = [];
      service.errors$.subscribe(e => errors.push(e));

      client.deliver(PRIVATE_QUEUE, '{ broken');
      tick();

      expect(errors.length).toBe(1);
    }));

    // Several tables can be open at once, each followed on its own.
    it('should keep following the first table when a second one is opened', () => {
      const client = connect();
      service.subscribeToGame(GAME_ID);

      service.subscribeToGame('game-456');

      expect(client.unsubscribes.get(PUBLIC_TOPIC)).not.toHaveBeenCalled();
      expect(client.unsubscribes.get(PRIVATE_QUEUE)).not.toHaveBeenCalled();
      expect(client.handlers.has('/topic/game/game-456')).toBe(true);
      expect(service.followedTables()).toEqual([GAME_ID, 'game-456']);
    });

    it('should replace a table\'s feed when it subscribes again, so nothing arrives twice', () => {
      const client = connect();
      service.subscribeToGame(GAME_ID);
      const firstUnsubscribe = client.unsubscribes.get(PUBLIC_TOPIC);

      service.subscribeToGame(GAME_ID);

      expect(firstUnsubscribe).toHaveBeenCalledTimes(1);
      expect(client.subscribe.mock.calls.filter(([d]) => d === PUBLIC_TOPIC).length).toBe(2);
      expect(service.followedTables()).toEqual([GAME_ID]);
    });

    it('should stop following one table and leave the others alone', () => {
      const client = connect();
      service.subscribeToGame(GAME_ID);
      service.subscribeToGame('game-456');

      service.unsubscribeFromGame(GAME_ID);

      expect(client.unsubscribes.get(PUBLIC_TOPIC)).toHaveBeenCalled();
      expect(client.unsubscribes.get('/topic/game/game-456')).not.toHaveBeenCalled();
      expect(service.followedTables()).toEqual(['game-456']);
    });

    it('should name the table on every message, and number each table\'s events apart', fakeAsync(() => {
      const client = connect();
      service.subscribeToGame(GAME_ID);
      service.subscribeToGame('game-456');

      const received: GameUpdateMessage[] = [];
      service.gameUpdates$.subscribe(u => received.push(u));

      client.deliver(PUBLIC_TOPIC, { type: 'GAME_STATE', message: 'a', sequenceNumber: 9 });
      // A lower number from another table is that table's own sequence, not a stale event.
      client.deliver('/topic/game/game-456', { type: 'GAME_STATE', message: 'b', sequenceNumber: 1 });
      // A repeat from the first table is.
      client.deliver(PUBLIC_TOPIC, { type: 'GAME_STATE', message: 'c', sequenceNumber: 9 });
      tick();

      expect(received.map(u => [u.tableId, u.message])).toEqual([[GAME_ID, 'a'], ['game-456', 'b']]);
    }));

    it('should deliver an update after a gap, and flag the table for a resync', fakeAsync(() => {
      const client = connect();
      service.subscribeToGame(GAME_ID);
      const received: string[] = [];
      const resyncs: string[] = [];
      service.gameUpdates$.subscribe(u => received.push(u.message));
      service.resyncs$.subscribe(id => resyncs.push(id));

      client.deliver(PUBLIC_TOPIC, { type: 'GAME_STATE', message: 'a', sequenceNumber: 1, sequenceEpoch: 'x' });
      client.deliver(PUBLIC_TOPIC, { type: 'GAME_STATE', message: 'b', sequenceNumber: 2, sequenceEpoch: 'x' });
      expect(resyncs).toEqual([]);
      client.deliver(PUBLIC_TOPIC, { type: 'GAME_STATE', message: 'e', sequenceNumber: 5, sequenceEpoch: 'x' });
      tick();

      expect(received).toEqual(['a', 'b', 'e']);
      expect(resyncs).toEqual([GAME_ID]);
    }));

    it('should take a low number under a new epoch as a fresh start, not a replay', fakeAsync(() => {
      const client = connect();
      service.subscribeToGame(GAME_ID);
      const received: string[] = [];
      const resyncs: string[] = [];
      service.gameUpdates$.subscribe(u => received.push(u.message));
      service.resyncs$.subscribe(id => resyncs.push(id));

      client.deliver(PUBLIC_TOPIC, { type: 'GAME_STATE', message: 'before', sequenceNumber: 40, sequenceEpoch: 'x' });
      // The server restarted and counts from one again.
      client.deliver(PUBLIC_TOPIC, { type: 'GAME_STATE', message: 'after', sequenceNumber: 1, sequenceEpoch: 'y' });
      client.deliver(PUBLIC_TOPIC, { type: 'GAME_STATE', message: 'replay', sequenceNumber: 1, sequenceEpoch: 'y' });
      tick();

      expect(received).toEqual(['before', 'after']);
      expect(resyncs).toEqual([GAME_ID]);
    }));

    it('should pass unnumbered messages through, such as the reply to a subscription', fakeAsync(() => {
      const client = connect();
      service.subscribeToGame(GAME_ID);
      const received: string[] = [];
      service.gameUpdates$.subscribe(u => received.push(u.message));

      client.deliver(PUBLIC_TOPIC, { type: 'GAME_STATE', message: 'a', sequenceNumber: 3, sequenceEpoch: 'x' });
      client.deliver(PUBLIC_TOPIC, { type: 'PRIVATE_STATE', message: 'reply', sequenceNumber: null, sequenceEpoch: null });
      tick();

      expect(received).toEqual(['a', 'reply']);
    }));

    it('should clear the current game on unsubscribe', () => {
      connect();
      service.subscribeToGame(GAME_ID);

      service.unsubscribeFromGame();

      expect(service.getCurrentGameId()).toBeNull();
    });

    it('should not subscribe while disconnected', () => {
      service.subscribeToGame(GAME_ID);

      expect(FakeStompClient.latest).toBeNull();
      expect(service.getCurrentGameId()).toBeNull();
    });
  });

  describe('player actions', () => {
    it('should send a player action to the table', () => {
      const client = connect();
      service.subscribeToGame(GAME_ID);

      service.sendPlayerAction({ playerId: 'p1', action: 'FOLD', amount: 0 });

      expect(client.publish).toHaveBeenCalledWith({
        destination: `/app/game/${GAME_ID}/action`,
        body: JSON.stringify({ playerId: 'p1', action: 'FOLD', amount: 0 }),
      });
    });

    it('should not send an action with no table open', () => {
      const client = connect();

      service.sendPlayerAction({ playerId: 'p1', action: 'FOLD', amount: 0 });

      expect(client.publish).not.toHaveBeenCalled();
    });

    it('should not send an action while disconnected', () => {
      service.sendPlayerAction({ playerId: 'p1', action: 'FOLD', amount: 0 });

      expect(FakeStompClient.latest).toBeNull();
    });

    it('should join a game', () => {
      const client = connect();
      service.subscribeToGame(GAME_ID);

      service.joinGame('Alice');

      expect(client.publish).toHaveBeenCalledWith({
        destination: `/app/game/${GAME_ID}/join`,
        body: JSON.stringify('Alice'),
      });
    });

    it('should leave a game and drop its subscriptions', () => {
      const client = connect();
      service.subscribeToGame(GAME_ID);

      service.leaveGame('Alice');

      expect(client.publish).toHaveBeenCalledWith({
        destination: `/app/game/${GAME_ID}/leave`,
        body: JSON.stringify('Alice'),
      });
      expect(service.getCurrentGameId()).toBeNull();
    });
  });

  describe('signals', () => {
    it('should track the current game id', () => {
      connect();

      service.subscribeToGame(GAME_ID);

      expect(service.getCurrentGameId()).toBe(GAME_ID);
    });

    it('should compute isConnected correctly', () => {
      expect(service.isConnected()).toBe(false);

      connect();

      expect(service.isConnected()).toBe(true);
    });
  });
});
