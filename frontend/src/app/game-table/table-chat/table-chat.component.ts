import { NgFor, NgIf } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  afterRenderEffect,
  computed,
  effect,
  inject,
  signal,
  untracked,
  viewChild,
} from '@angular/core';

import { IconComponent } from '../../shared/icon/icon.component';
import { CHAT_MAX_LENGTH, ChatMessage, TableChatService } from './table-chat.service';

/** Within this many pixels of the end, the reader counts as following the conversation. */
const AT_BOTTOM_PX = 32;

/** Within this many pixels of the top, older history is fetched. */
const NEAR_TOP_PX = 40;

/**
 * The table's chat board. An overlay on the felt: on a phone it slides in from the left
 * over half the table, on a wide screen it rises from the bottom as a floating panel.
 * Either way it is drawn over the table and never moves or resizes it.
 *
 * It is there to be glanced at: sending a message puts it away, and so does a touch
 * anywhere else on the page.
 */
@Component({
  selector: 'app-table-chat',
  standalone: true,
  imports: [NgFor, NgIf, IconComponent],
  templateUrl: './table-chat.component.html',
  styleUrls: ['./table-chat.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '[class.is-open]': 'chat.isOpen()',
    '[attr.inert]': 'chat.isOpen() ? null : ""',
    '[attr.aria-hidden]': 'chat.isOpen() ? null : "true"',
    '(document:pointerdown)': 'onDocumentPointerDown($event)',
  },
})
export class TableChatComponent {
  protected readonly chat = inject(TableChatService);

  readonly maxLength = CHAT_MAX_LENGTH;

  private readonly host: HTMLElement = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly scroller = viewChild<ElementRef<HTMLElement>>('scroller');
  private readonly input = viewChild<ElementRef<HTMLInputElement>>('input');

  readonly draft = signal('');
  readonly remaining = computed(() => CHAT_MAX_LENGTH - this.draft().length);

  /** The reader has scrolled up into older messages. */
  private readonly following = signal(true);

  /** New messages arrived below while the reader was up in the history. */
  readonly newBelow = signal(false);

  private lastCount = 0;
  private lastNewestKey: string | null = null;
  /** Height of the list before older messages were put above, to keep the view still. */
  private heightBeforeOlder: number | null = null;

  constructor() {
    // After each render: keep the reader where they were, or at the newest message.
    afterRenderEffect(() => {
      const messages = this.chat.messages();
      const open = this.chat.isOpen();
      untracked(() => this.afterMessagesRendered(messages, open));
    });

    // Put away, however it was, it lets go of the message box, and a phone's keyboard
    // goes with it.
    effect(() => {
      if (!this.chat.isOpen()) this.input()?.nativeElement.blur();
    });
  }

  private afterMessagesRendered(messages: readonly ChatMessage[], open: boolean): void {
    const el = this.scroller()?.nativeElement;
    if (!el) return;

    const newest = messages[messages.length - 1];
    const newestKey = newest ? newest.id ?? newest.clientId : null;
    const grewAtEnd = newestKey !== this.lastNewestKey;

    if (this.heightBeforeOlder !== null) {
      // Older history went in above: hold the reader's place.
      el.scrollTop += el.scrollHeight - this.heightBeforeOlder;
      this.heightBeforeOlder = null;
    } else if (open && (this.following() || (grewAtEnd && newest && this.chat.isMine(newest)))) {
      el.scrollTop = el.scrollHeight;
      this.newBelow.set(false);
    } else if (grewAtEnd && messages.length > this.lastCount) {
      this.newBelow.set(true);
    }

    this.lastCount = messages.length;
    this.lastNewestKey = newestKey;
  }

  onScroll(): void {
    const el = this.scroller()?.nativeElement;
    if (!el) return;
    const atBottom = el.scrollHeight - el.scrollTop - el.clientHeight < AT_BOTTOM_PX;
    this.following.set(atBottom);
    if (atBottom) this.newBelow.set(false);

    if (el.scrollTop < NEAR_TOP_PX && this.chat.hasOlder() && !this.chat.loadingOlder()) {
      this.heightBeforeOlder = el.scrollHeight;
      this.chat.loadOlder();
    }
  }

  jumpToNewest(): void {
    const el = this.scroller()?.nativeElement;
    if (!el) return;
    el.scrollTop = el.scrollHeight;
    this.following.set(true);
    this.newBelow.set(false);
  }

  setDraft(value: string): void {
    this.draft.set(value.slice(0, CHAT_MAX_LENGTH));
  }

  /** Sends what is typed and puts the board away; what cannot be sent leaves it as it is. */
  send(): void {
    if (this.chat.send(this.draft())) {
      this.draft.set('');
      this.following.set(true);
      this.close();
    }
  }

  /**
   * A touch anywhere off the board puts it away. The chat button is left to its own
   * click, which would otherwise open again what this had just shut.
   *
   * On the press rather than the click: an iPhone sends no click for a tap on plain felt,
   * and text dragged out of the message box would end in one off the board.
   */
  onDocumentPointerDown(event: Event): void {
    if (!this.chat.isOpen()) return;
    const target = event.target as Element | null;
    if (this.host.contains(target) || target?.closest('.chat-toggle')) return;
    this.close();
  }

  onKeydown(event: KeyboardEvent): void {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      this.send();
    } else if (event.key === 'Escape') {
      this.chat.close();
    }
  }

  close(): void {
    this.chat.close();
  }

  isMine(message: ChatMessage): boolean {
    return this.chat.isMine(message);
  }

  /** "10:42 PM", in the viewer's own clock style. */
  time(message: ChatMessage): string {
    const date = new Date(message.sentAt);
    return Number.isNaN(date.getTime())
      ? ''
      : date.toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
  }

  retry(message: ChatMessage): void {
    this.chat.retry(message);
  }

  trackByMessage(index: number, message: ChatMessage): string {
    return message.clientId ?? message.id ?? String(index);
  }
}
