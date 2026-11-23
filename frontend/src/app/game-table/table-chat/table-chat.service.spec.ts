import { TestBed } from '@angular/core/testing';
import { HttpClientTestingModule, HttpTestingController } from '@angular/common/http/testing';
import { BehaviorSubject } from 'rxjs';

import { WebSocketService } from '../../services/websocket.service';
import { ChatMessageDto, TableChatService } from './table-chat.service';

describe('TableChatService', () => {
  let chat: TableChatService;
  let http: HttpTestingController;
  let connection: BehaviorSubject<boolean>;
  let feeds: Record<string, (body: string) => void>;
  let unsubscribed: string[];

  const url = (tableId: string) => `/api/v1/poker/tables/${tableId}/chat`;

  const dto = (overrides: Partial<ChatMessageDto> = {}): ChatMessageDto => ({
    id: 'm1',
    tableId: 't1',
    senderPlayerId: 'rival-seat',
    senderName: 'rival',
    content: 'nice hand',
    clientId: null,
    sentAt: '2026-10-31T10:00:00Z',
    ...overrides,
  });

  /** Joins table t1 and answers its history request. */
  const join = (history: ChatMessageDto[] = []) => {
    chat.start('t1');
    http.expectOne(req => req.url === url('t1') && req.method === 'GET').flush(history);
  };

  beforeEach(() => {
    connection = new BehaviorSubject<boolean>(true);
    feeds = {};
    unsubscribed = [];
    const websocket = {
      connectionStatus$: connection.asObservable(),
      subscribeToDestination: (destination: string, handler: (body: string) => void) => {
        feeds[destination] = handler;
        return { unsubscribe: () => unsubscribed.push(destination) };
      },
    };

    TestBed.configureTestingModule({
      imports: [HttpClientTestingModule],
      providers: [TableChatService, { provide: WebSocketService, useValue: websocket }],
    });
    chat = TestBed.inject(TableChatService);
    chat.viewerPlayerId.set('my-seat');
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('loads recent history on joining, without counting it as unread', () => {
    join([dto({ id: 'a' }), dto({ id: 'b', sentAt: '2026-10-31T10:01:00Z' })]);

    expect(chat.messages().map(m => m.id)).toEqual(['a', 'b']);
    expect(chat.unread()).toBe(0);
  });

  it('receives live messages on its own table queue, once each', () => {
    join();
    const feed = feeds['/user/queue/chat/t1'];
    expect(feed).toBeDefined();

    feed(JSON.stringify(dto({ id: 'x' })));
    feed(JSON.stringify(dto({ id: 'x' })));

    expect(chat.messages().length).toBe(1);
    expect(chat.unread()).toBe(1);
  });

  it('ignores a message for another table', () => {
    join();
    feeds['/user/queue/chat/t1'](JSON.stringify(dto({ id: 'y', tableId: 't2' })));
    expect(chat.messages().length).toBe(0);
  });

  it('counts no unread while open, nor for our own messages', () => {
    join();
    const feed = feeds['/user/queue/chat/t1'];
    feed(JSON.stringify(dto({ id: 'mine', senderPlayerId: 'my-seat' })));
    expect(chat.unread()).toBe(0);

    chat.open();
    feed(JSON.stringify(dto({ id: 'theirs' })));
    expect(chat.unread()).toBe(0);
  });

  it('clears the unread count when opened', () => {
    join();
    feeds['/user/queue/chat/t1'](JSON.stringify(dto({ id: 'z' })));
    expect(chat.unread()).toBe(1);

    chat.open();
    expect(chat.unread()).toBe(0);
  });

  it('shows a send at once and confirms it when stored, without a duplicate from the feed', () => {
    join();
    expect(chat.send('  hello   table ')).toBe(true);

    const pending = chat.messages()[0];
    expect(pending.status).toBe('pending');
    expect(pending.content).toBe('hello table');

    const req = http.expectOne(req => req.url === url('t1') && req.method === 'POST');
    expect(req.request.body.content).toBe('hello table');
    const stored = dto({ id: 's1', senderPlayerId: 'my-seat', content: 'hello table', clientId: req.request.body.clientId });

    // The feed can beat the HTTP answer; both must end up as one message.
    feeds['/user/queue/chat/t1'](JSON.stringify(stored));
    req.flush(stored);

    expect(chat.messages().length).toBe(1);
    expect(chat.messages()[0]).toEqual(expect.objectContaining({ id: 's1', status: 'sent' }));
  });

  it('marks a refused send as failed rather than sent, and retries it under the same id', () => {
    join();
    chat.send('spam');
    const first = http.expectOne(req => req.method === 'POST');
    const clientId = first.request.body.clientId;
    first.flush({ message: 'slow down' }, { status: 429, statusText: 'Too Many Requests' });

    const failed = chat.messages()[0];
    expect(failed.status).toBe('failed');
    expect(failed.error).toContain('slow down');

    chat.retry(failed);
    const second = http.expectOne(req => req.method === 'POST');
    expect(second.request.body.clientId).toBe(clientId);
    second.flush(dto({ id: 'ok', senderPlayerId: 'my-seat', content: 'spam', clientId }));
    expect(chat.messages()[0].status).toBe('sent');
  });

  it('points at the shut panel when a send fails, and not when it is open to be seen', () => {
    join();
    const refuse = () => http.expectOne(req => req.method === 'POST').error(new ProgressEvent('error'));

    chat.send('lost');
    refuse();
    expect(chat.unread()).toBe(1);

    chat.open();
    expect(chat.unread()).toBe(0);
    chat.send('lost too');
    refuse();
    expect(chat.unread()).toBe(0);
  });

  it('refuses empty and overlong messages', () => {
    join();
    expect(chat.send('   ')).toBe(false);
    expect(chat.send('x'.repeat(301))).toBe(false);
    expect(chat.messages().length).toBe(0);
  });

  it('fills the gap after a reconnect without duplicating what it already had', () => {
    join([dto({ id: 'a' })]);
    connection.next(false);
    expect(chat.connected()).toBe(false);

    connection.next(true);
    http.expectOne(req => req.method === 'GET')
      .flush([dto({ id: 'a' }), dto({ id: 'b', sentAt: '2026-10-31T10:05:00Z' })]);

    expect(chat.messages().map(m => m.id)).toEqual(['a', 'b']);
    expect(chat.unread()).toBe(1);
  });

  it('leaves the old room when moving to another table', () => {
    join([dto({ id: 'a' })]);
    chat.start('t2');
    http.expectOne(req => req.url === url('t2')).flush([]);

    expect(unsubscribed).toContain('/user/queue/chat/t1');
    expect(feeds['/user/queue/chat/t2']).toBeDefined();
    expect(chat.messages().length).toBe(0);
  });

  it('says so when the server refuses the viewer', () => {
    chat.start('t1');
    http.expectOne(req => req.method === 'GET').flush({}, { status: 403, statusText: 'Forbidden' });
    expect(chat.unavailable()).toContain('seated');
  });

  it('tells a spectator the chat is for seated players without asking the server', () => {
    chat.setViewer(null);
    chat.start('t1');

    // No request: a spectator asking for the history only earns a refusal (and an error).
    http.expectNone(req => req.url === url('t1'));
    expect(chat.unavailable()).toContain('seated');
  });

  it('loads the history the moment a spectator sits down', () => {
    chat.setViewer(null);
    chat.start('t1');
    http.expectNone(req => req.url === url('t1'));

    chat.setViewer('my-seat');
    http.expectOne(req => req.url === url('t1') && req.method === 'GET').flush([dto({ id: 'a' })]);

    expect(chat.unavailable()).toBeNull();
    expect(chat.messages().map(m => m.id)).toEqual(['a']);

    // The same seat reported again is not a reason to fetch it again.
    chat.setViewer('my-seat');
    chat.setViewer(undefined);
    http.expectNone(req => req.url === url('t1'));
  });
});
