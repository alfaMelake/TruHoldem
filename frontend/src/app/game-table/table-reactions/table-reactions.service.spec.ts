import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { BehaviorSubject, Subject } from 'rxjs';

import { GameSettingsService } from '../../services/game-settings.service';
import { WebSocketService } from '../../services/websocket.service';
import { SpokenLine, TableChatService } from '../table-chat/table-chat.service';
import { TableReactionDto } from './reactions';
import { EMOTE_MS, Flight, TableReactionsService, bubbleMs } from './table-reactions.service';

describe('TableReactionsService', () => {
  let reactions: TableReactionsService;
  let http: HttpTestingController;
  let feeds: Record<string, (body: string) => void>;
  let spoken: Subject<SpokenLine>;
  let showReactions: ReturnType<typeof signal<boolean>>;
  let allowThrowables: ReturnType<typeof signal<boolean>>;
  let flights: Flight[];

  const url = (tableId: string) => `/api/v1/poker/tables/${tableId}/reactions`;
  const feed = () => feeds['/topic/game/t1/reactions'];

  const dto = (overrides: Partial<TableReactionDto> = {}): TableReactionDto => ({
    id: 'r1',
    tableId: 't1',
    kind: 'EMOTE',
    item: 'laugh',
    fromPlayerId: 'rival-seat',
    fromName: 'rival',
    targetPlayerId: null,
    clientId: null,
    sentAt: '2026-11-21T10:00:00Z',
    ...overrides,
  });

  beforeEach(() => {
    jest.useFakeTimers();
    feeds = {};
    spoken = new Subject<SpokenLine>();
    showReactions = signal(true);
    allowThrowables = signal(true);
    const websocket = {
      connectionStatus$: new BehaviorSubject<boolean>(true).asObservable(),
      subscribeToDestination: (destination: string, handler: (body: string) => void) => {
        feeds[destination] = handler;
        return { unsubscribe: () => delete feeds[destination] };
      },
    };

    TestBed.configureTestingModule({
      imports: [HttpClientTestingModule],
      providers: [
        TableReactionsService,
        { provide: WebSocketService, useValue: websocket },
        { provide: TableChatService, useValue: { spoken$: spoken.asObservable() } },
        { provide: GameSettingsService, useValue: { showReactions, allowThrowables } },
      ],
    });
    reactions = TestBed.inject(TableReactionsService);
    reactions.viewerPlayerId.set('my-seat');
    reactions.start('t1');
    http = TestBed.inject(HttpTestingController);
    flights = [];
    reactions.flights$.subscribe(flight => flights.push(flight));
  });

  afterEach(() => {
    http.verify();
    reactions.ngOnDestroy();
    jest.useRealTimers();
  });

  describe('chat bubbles', () => {
    it('puts what a seat says in chat over that seat', () => {
      spoken.next({ playerId: 'rival-seat', text: 'nice hand' });

      expect(reactions.bubbles().get('rival-seat')?.text).toBe('nice hand');
    });

    it('replaces the line a seat is showing with its next one, which then gets its full time', () => {
      reactions.say('rival-seat', 'first');
      const first = reactions.bubbles().get('rival-seat')!;
      jest.advanceTimersByTime(first.ms - 100);

      reactions.say('rival-seat', 'second');
      const second = reactions.bubbles().get('rival-seat')!;
      expect(second.text).toBe('second');
      expect(second.key).not.toBe(first.key);

      // The first line's time running out does not take the second one down.
      jest.advanceTimersByTime(200);
      expect(reactions.bubbles().get('rival-seat')?.text).toBe('second');

      jest.advanceTimersByTime(second.ms);
      expect(reactions.bubbles().has('rival-seat')).toBe(false);
    });

    it('keeps each seat to its own line', () => {
      reactions.say('rival-seat', 'hi');
      reactions.say('my-seat', 'hey');

      expect(reactions.bubbles().get('rival-seat')?.text).toBe('hi');
      expect(reactions.bubbles().get('my-seat')?.text).toBe('hey');
    });

    it('shortens a long line, leaving the rest to the chat panel', () => {
      reactions.say('rival-seat', 'x'.repeat(200));

      const text = reactions.bubbles().get('rival-seat')!.text;
      expect(text.length).toBe(90);
      expect(text.endsWith('…')).toBe(true);
    });

    it('shows a longer line for longer, within bounds', () => {
      expect(bubbleMs('ok')).toBe(4000);
      expect(bubbleMs('a'.repeat(40))).toBeGreaterThan(4000);
      expect(bubbleMs('a'.repeat(500))).toBe(8000);
    });

    it("hides other players' lines when reactions are turned off, but not the viewer's own", () => {
      showReactions.set(false);

      reactions.say('rival-seat', 'hi');
      reactions.say('my-seat', 'hey');

      expect(reactions.bubbles().has('rival-seat')).toBe(false);
      expect(reactions.bubbles().get('my-seat')?.text).toBe('hey');
    });
  });

  describe('emotes', () => {
    it('plays on the sender\'s seat at once, posts it, and skips its own echo', () => {
      reactions.emote('laugh');

      const shown = reactions.emotes().get('my-seat')!;
      expect(shown.item).toBe('laugh');
      const req = http.expectOne(req => req.url === url('t1') && req.method === 'POST');
      expect(req.request.body).toEqual(expect.objectContaining({ kind: 'EMOTE', item: 'laugh', targetPlayerId: null }));
      req.flush(dto({ fromPlayerId: 'my-seat', clientId: req.request.body.clientId }));

      feed()(JSON.stringify(dto({ fromPlayerId: 'my-seat', clientId: req.request.body.clientId })));
      expect(reactions.emotes().get('my-seat')?.key).toBe(shown.key);
    });

    it("plays another player's emote from the table feed, for as long as an emote lasts", () => {
      feed()(JSON.stringify(dto({ item: 'cool' })));

      expect(reactions.emotes().get('rival-seat')?.item).toBe('cool');
      jest.advanceTimersByTime(EMOTE_MS);
      expect(reactions.emotes().has('rival-seat')).toBe(false);
    });

    it('ignores what it does not know, and what was sent to another table', () => {
      feed()(JSON.stringify(dto({ item: 'not-an-emote' })));
      feed()(JSON.stringify(dto({ tableId: 't2' })));
      feed()('not json');

      expect(reactions.emotes().size).toBe(0);
    });

    it('lets nobody send who is only watching', () => {
      reactions.viewerPlayerId.set(null);

      reactions.emote('laugh');

      expect(reactions.canSend()).toBe(false);
      expect(reactions.emotes().size).toBe(0);
      http.expectNone(url('t1'));
    });

    it('holds back a second send made straight after the first', () => {
      reactions.emote('laugh');
      reactions.emote('cry');
      http.expectOne(url('t1')).flush(dto());

      expect(reactions.emotes().get('my-seat')?.item).toBe('laugh');

      jest.advanceTimersByTime(1000);
      reactions.emote('cry');
      http.expectOne(url('t1')).flush(dto());
      expect(reactions.emotes().get('my-seat')?.item).toBe('cry');
    });

    it('tells the sender when the server says to slow down', () => {
      reactions.emote('laugh');
      http.expectOne(url('t1')).flush({}, { status: 429, statusText: 'Too Many Requests' });

      expect(reactions.notice()).toContain('Wait a moment');
      jest.advanceTimersByTime(3000);
      expect(reactions.notice()).toBeNull();
    });
  });

  describe('throwables', () => {
    it('flies from the viewer at the target at once, and posts the throw', () => {
      reactions.throwAt('rival-seat', 'poop');

      expect(flights).toEqual([expect.objectContaining({ item: 'poop', fromPlayerId: 'my-seat', targetPlayerId: 'rival-seat' })]);
      const req = http.expectOne(url('t1'));
      expect(req.request.body).toEqual(expect.objectContaining({ kind: 'THROW', item: 'poop', targetPlayerId: 'rival-seat' }));
      req.flush(dto());
    });

    it('cannot be thrown at the viewer\'s own seat', () => {
      reactions.throwAt('my-seat', 'tomato');

      expect(flights).toEqual([]);
      http.expectNone(url('t1'));
    });

    it("plays another player's throw from the table feed", () => {
      feed()(JSON.stringify(dto({ kind: 'THROW', item: 'egg', fromPlayerId: 'rival-seat', targetPlayerId: 'my-seat' })));

      expect(flights).toEqual([expect.objectContaining({ item: 'egg', fromPlayerId: 'rival-seat', targetPlayerId: 'my-seat' })]);
    });

    it('plays no throws, and still emotes, with Allow Throwables unticked', () => {
      allowThrowables.set(false);

      feed()(JSON.stringify(dto({ kind: 'THROW', item: 'egg', fromPlayerId: 'rival-seat', targetPlayerId: 'my-seat' })));
      feed()(JSON.stringify(dto({ item: 'laugh' })));

      expect(flights).toEqual([]);
      expect(reactions.emotes().size).toBe(1);
    });

    it('plays nothing from others when reactions are turned off', () => {
      showReactions.set(false);

      feed()(JSON.stringify(dto({ kind: 'THROW', item: 'egg', targetPlayerId: 'my-seat' })));
      feed()(JSON.stringify(dto({ item: 'laugh' })));

      expect(flights).toEqual([]);
      expect(reactions.emotes().size).toBe(0);
    });
  });

  it('clears everything showing on leaving the table', () => {
    reactions.say('rival-seat', 'bye');
    feed()(JSON.stringify(dto()));

    reactions.stop();

    expect(reactions.bubbles().size).toBe(0);
    expect(reactions.emotes().size).toBe(0);
    expect(feeds['/topic/game/t1/reactions']).toBeUndefined();
  });
});
