import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { TableChatComponent } from './table-chat.component';
import { ChatMessage, TableChatService } from './table-chat.service';

/** The chat as the table holds it: the board, the button that opens it, and the felt. */
@Component({
  standalone: true,
  imports: [TableChatComponent],
  template: `
    <div class="felt"></div>
    <app-table-chat></app-table-chat>
    <button type="button" class="chat-toggle"><span class="icon"></span></button>
  `,
})
class TableStubComponent {}

describe('TableChatComponent', () => {
  let fixture: ComponentFixture<TableStubComponent>;
  let page: HTMLElement;
  let isOpen: ReturnType<typeof signal<boolean>>;
  let sent: string[];
  let accepts: boolean;

  const find = <T extends HTMLElement>(selector: string) => page.querySelector<T>(selector)!;
  const input = () => find<HTMLInputElement>('[data-cy="chat-input"]');

  const press = (target: EventTarget) => {
    target.dispatchEvent(new Event('pointerdown', { bubbles: true, composed: true }));
    fixture.detectChanges();
  };

  const type = (text: string) => {
    input().value = text;
    input().dispatchEvent(new Event('input'));
    fixture.detectChanges();
  };

  const failed: ChatMessage = {
    id: null, clientId: 'c1', senderPlayerId: 'me', senderName: '', content: 'lost',
    sentAt: '2026-11-23T10:00:00Z', status: 'failed', error: 'Not sent.',
  };

  beforeEach(() => {
    isOpen = signal(true);
    sent = [];
    accepts = true;
    const chat = {
      isOpen,
      messages: signal<ChatMessage[]>([failed]),
      connected: signal(true),
      unavailable: signal<string | null>(null),
      loadingOlder: signal(false),
      hasOlder: signal(false),
      hasMessages: signal(true),
      isMine: () => true,
      retry: jest.fn(),
      close: () => isOpen.set(false),
      send: (text: string) => {
        if (accepts) sent.push(text);
        return accepts;
      },
    };

    TestBed.configureTestingModule({
      imports: [TableStubComponent],
      providers: [{ provide: TableChatService, useValue: chat }],
    });
    fixture = TestBed.createComponent(TableStubComponent);
    page = fixture.nativeElement;
    document.body.appendChild(page);
    fixture.detectChanges();
  });

  afterEach(() => page.remove());

  describe('touching the page', () => {
    it('is put away by a touch on the felt, or anywhere else off the board', () => {
      press(find('.felt'));
      expect(isOpen()).toBe(false);

      isOpen.set(true);
      press(document.body);
      expect(isOpen()).toBe(false);
    });

    it('stays for a touch anywhere on the board', () => {
      press(input());
      press(find('[data-cy="chat-messages"]'));
      press(find('[data-cy="chat-retry"]'));
      press(find('.chat-title'));
      expect(isOpen()).toBe(true);
    });

    it('leaves its own button to open and shut it', () => {
      press(find('.chat-toggle .icon'));
      expect(isOpen()).toBe(true);
    });

    it('keeps what was being typed', () => {
      type('half a thou');
      press(find('.felt'));
      isOpen.set(true);
      fixture.detectChanges();
      expect(input().value).toBe('half a thou');
    });

    it('lets go of the message box, so a phone puts its keyboard away', () => {
      input().focus();
      expect(document.activeElement).toBe(input());
      press(find('.felt'));
      expect(document.activeElement).not.toBe(input());
    });
  });

  describe('sending', () => {
    const submit = () => {
      find<HTMLFormElement>('form').dispatchEvent(new Event('submit', { cancelable: true }));
      fixture.detectChanges();
    };

    it('puts the board away once the message is sent, with the box emptied', () => {
      type('nice hand');
      submit();
      expect(sent).toEqual(['nice hand']);
      expect(isOpen()).toBe(false);
      expect(input().value).toBe('');
    });

    it('puts it away for Enter as for the send button', () => {
      type('gg');
      input().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', cancelable: true }));
      fixture.detectChanges();
      expect(sent).toEqual(['gg']);
      expect(isOpen()).toBe(false);
    });

    it('stays, with the text kept, when there was nothing that could be sent', () => {
      accepts = false;
      type('   ');
      submit();
      expect(isOpen()).toBe(true);
      expect(input().value).toBe('   ');
    });

    it('stays while a failed message is being sent again', () => {
      find('[data-cy="chat-retry"]').click();
      fixture.detectChanges();
      expect(isOpen()).toBe(true);
    });
  });
});
