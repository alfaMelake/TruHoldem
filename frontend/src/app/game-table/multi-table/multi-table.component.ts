import { NgFor, NgIf } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  OnInit,
  computed,
  effect,
  inject,
  signal,
  untracked,
  viewChild,
  viewChildren,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router } from '@angular/router';

import { Card } from '../../model/card';
import { ErrorHandlerService } from '../../services/error-handler.service';
import { MAX_OPEN_TABLES, OpenTable, OpenTablesService, TableTabState } from '../../services/open-tables.service';
import { TableSummary } from '../../services/table.service';
import { UiStateService } from '../../services/ui-state.service';
import { IconComponent } from '../../shared/icon/icon.component';
import { PlayingCardComponent } from '../../shared/playing-card/playing-card.component';
import { TablesComponent } from '../../tables/tables.component';
import { GameTableComponent } from '../game-table.component';

/** A horizontal swipe has to travel this far, mostly sideways, to change tables. */
const SWIPE_MIN_PX = 60;
const SWIPE_MAX_MS = 700;

/** How long a notice in the header stays up. */
const NOTICE_MS = 3500;

const LIMIT_NOTICE = `You can have ${MAX_OPEN_TABLES} tables open at once. Close one to open another.`;

/** The countdown drawn round a tab while the player is on the clock there. */
interface TurnRing {
  /** The table and its deadline: a new deadline is a new ring. */
  key: string;
  /** The whole turn, in ms. */
  total: number;
  /** Negative: how far into the turn the ring starts. */
  delay: number;
}

/**
 * Every table the player has open, one tab each, under one header.
 *
 * <p>Each open table is a live {@link GameTableComponent}, kept running and connected
 * whether or not it is the one on screen: switching tabs only changes which is shown.
 * Nothing about a table -- its seat, its cards, its turn, its chat -- is touched by
 * looking at another one.
 */
@Component({
  selector: 'app-multi-table',
  standalone: true,
  imports: [NgFor, NgIf, IconComponent, PlayingCardComponent, GameTableComponent, TablesComponent],
  templateUrl: './multi-table.component.html',
  styleUrls: ['./multi-table.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(document:keydown.escape)': 'closeMenus()',
    '(document:click)': 'onDocumentClick($event)',
  },
})
export class MultiTableComponent implements OnInit {
  protected readonly open = inject(OpenTablesService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly uiState = inject(UiStateService);
  private readonly errorHandler = inject(ErrorHandlerService);
  private readonly destroyRef = inject(DestroyRef);

  private readonly views = viewChildren(GameTableComponent);
  private readonly strip = viewChild<ElementRef<HTMLElement>>('strip');

  readonly maxTables = MAX_OPEN_TABLES;

  readonly menuOpen = signal(false);
  readonly pickerOpen = signal(false);
  readonly notice = signal<string | null>(null);
  private noticeTimer: ReturnType<typeof setTimeout> | null = null;

  readonly soundEnabled = this.uiState.soundEnabled;

  /** The table view on screen. */
  private readonly activeView = computed(() =>
    this.views().find(view => view.tableId() === this.open.activeId()) ?? null);

  private readonly activeState = computed(() => {
    const id = this.open.activeId();
    return id ? this.open.states().get(id) ?? null : null;
  });

  /** Ids of the open tables, for the lobby to mark. */
  readonly openIds = computed(() => this.open.tables().map(t => t.id));

  /** Leave or just close: what the menu offers for the table on screen. */
  readonly activeSeated = computed(() => !!this.activeState()?.seated);

  constructor() {
    // The address follows the table on screen, so a refresh comes back to it.
    effect(() => {
      const id = this.open.activeId();
      untracked(() => {
        if (id && this.route.snapshot.queryParamMap.get('tableId') !== id) {
          this.router.navigate([], { relativeTo: this.route, queryParams: { tableId: id }, replaceUrl: true });
        }
        this.scrollActiveTabIntoView();
      });
    });
  }

  ngOnInit(): void {
    this.open.restore();

    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      const id = params.get('tableId');
      if (id && this.open.open(id, params.get('tableName') ?? '') === 'full') {
        this.showNotice(LIMIT_NOTICE);
        // Back to the table that was on screen; nothing was closed to make room.
        const active = this.open.activeId();
        if (active) {
          this.router.navigate([], { relativeTo: this.route, queryParams: { tableId: active }, replaceUrl: true });
        }
      }
      if (this.open.count() === 0) {
        this.router.navigate(['/tables']);
      }
    });
  }

  // ------------------------------------------------------------------- tabs --

  activate(table: OpenTable): void {
    this.open.activate(table.id);
  }

  stateOf(table: OpenTable): TableTabState | null {
    return this.open.states().get(table.id) ?? null;
  }

  cardsOf(table: OpenTable): Card[] {
    return this.stateOf(table)?.heroCards ?? [];
  }

  /** The tab's own words, when it has no cards to show: the stakes, or the name. */
  labelOf(table: OpenTable): string {
    return this.stateOf(table)?.stakes || table.name.slice(0, 6) || 'Table';
  }

  titleOf(table: OpenTable): string {
    const state = this.stateOf(table);
    const name = state?.name || table.name || 'Table';
    return state?.stakes ? `${name} · ${state.stakes}` : name;
  }

  /** The tab as a screen reader hears it: the table, then what is happening there. */
  ariaOf(table: OpenTable): string {
    const state = this.stateOf(table);
    const parts = [this.titleOf(table)];
    if (state?.heroTurn) parts.push('your turn');
    if (state?.folded) parts.push('folded');
    if ((state?.unreadChat ?? 0) > 0) parts.push(`${state!.unreadChat} unread messages`);
    return parts.join(', ');
  }

  // --------------------------------------------------------------- turn rings --
  // Each ring is a CSS animation lasting the whole turn, started part-way through by
  // however much of it had gone when the server's figure arrived -- so it shows the
  // server's clock, runs without a timer of its own, and keeps running on a tab nobody
  // is looking at. A new deadline from the server (a new turn, a reset, an extension)
  // is a new ring.

  /** Rings already drawn, by table and deadline, so redrawing never restarts one. */
  private readonly ringCache = new Map<string, TurnRing>();

  private readonly rings = computed(() => {
    const now = Date.now();
    const rings = new Map<string, TurnRing>();
    for (const [id, state] of this.open.states()) {
      if (!state.heroTurn || !state.turnEndsAt || !state.turnSeconds) continue;
      // A deadline re-sent with a few milliseconds' jitter is the same deadline.
      const key = `${id}:${Math.round(state.turnEndsAt / 250)}`;
      let ring = this.ringCache.get(key);
      if (!ring) {
        const total = state.turnSeconds * 1000;
        const left = Math.min(total, Math.max(0, state.turnEndsAt - now));
        ring = { key, total, delay: -(total - left) };
        this.ringCache.set(key, ring);
      }
      rings.set(id, ring);
    }
    // Forget rings no longer drawn.
    const live = new Set([...rings.values()].map(r => r.key));
    for (const key of this.ringCache.keys()) {
      if (!live.has(key)) this.ringCache.delete(key);
    }
    return rings;
  });

  ringsOf(table: OpenTable): TurnRing[] {
    const ring = this.rings().get(table.id);
    return ring ? [ring] : [];
  }

  trackByRing(_index: number, ring: TurnRing): string {
    return ring.key;
  }

  trackById(_index: number, table: OpenTable): string {
    return table.id;
  }

  trackByCard(_index: number, card: Card): string {
    return `${card.suit}-${card.value}`;
  }

  private scrollActiveTabIntoView(): void {
    // After the tab strip has rendered the change.
    setTimeout(() => {
      const active = this.strip()?.nativeElement.querySelector<HTMLElement>('.mt-tab.is-active');
      active?.scrollIntoView({ block: 'nearest', inline: 'nearest' });
    });
  }

  // ------------------------------------------------------------------ swipe --
  // Sideways swipes on the felt move between tables. Only the felt: the chat board,
  // the action dock, sliders and dialogs all have gestures of their own.

  private swipeStart: { x: number; y: number; at: number } | null = null;

  onTouchStart(event: TouchEvent): void {
    const target = event.target as Element | null;
    const onFelt = !!target?.closest('.table-stage');
    const ownGesture = !!target?.closest('app-table-chat, input, .modal-backdrop, .away-screen, .keypad');
    if (!onFelt || ownGesture || event.touches.length !== 1 || this.open.count() < 2) {
      this.swipeStart = null;
      return;
    }
    const touch = event.touches[0];
    this.swipeStart = { x: touch.clientX, y: touch.clientY, at: Date.now() };
  }

  onTouchEnd(event: TouchEvent): void {
    const start = this.swipeStart;
    this.swipeStart = null;
    const touch = event.changedTouches[0];
    if (!start || !touch) return;

    const dx = touch.clientX - start.x;
    const dy = touch.clientY - start.y;
    if (Math.abs(dx) < SWIPE_MIN_PX || Math.abs(dx) < Math.abs(dy) * 1.5 || Date.now() - start.at > SWIPE_MAX_MS) {
      return;
    }
    // Swiping left brings in the next table, as turning a page does.
    this.open.step(dx < 0 ? 1 : -1);
  }

  // ------------------------------------------------------------- open/close --

  /** The plus button: the lobby, over the tables, so they keep playing meanwhile. */
  addTable(): void {
    this.closeMenus();
    if (this.open.isFull()) {
      this.showNotice(LIMIT_NOTICE);
      return;
    }
    this.pickerOpen.set(true);
  }

  closePicker(): void {
    this.pickerOpen.set(false);
  }

  openPicked(table: TableSummary): void {
    this.pickerOpen.set(false);
    if (this.open.open(table.id, table.name) === 'full') {
      this.showNotice(LIMIT_NOTICE);
    }
  }

  /** A table has finished with its tab: the player left it, or it was removed. */
  onTableClosed(table: OpenTable, reason: string | null): void {
    this.open.close(table.id);
    if (reason) {
      this.errorHandler.addInfo(reason);
    }
    if (this.open.count() === 0) {
      this.router.navigate(['/tables']);
    }
  }

  // ------------------------------------------------------------------- menu --

  toggleMenu(): void {
    this.menuOpen.update(open => !open);
  }

  closeMenus(): void {
    this.menuOpen.set(false);
  }

  onDocumentClick(event: MouseEvent): void {
    if (this.menuOpen() && !(event.target as Element | null)?.closest('.mt-menu')) {
      this.closeMenus();
    }
  }

  toggleSound(): void {
    this.uiState.toggleSound();
  }

  goToLobby(): void {
    this.closeMenus();
    this.router.navigate(['/tables']);
  }

  /**
   * Closes the table on screen. Seated, that is leaving it -- which asks first in the
   * middle of a hand, since leaving folds it. Watching, the tab just goes.
   */
  closeActiveTable(): void {
    this.closeMenus();
    this.activeView()?.askToLeave();
  }

  /** The Add Stack button: chips for the table on screen, by its own rules. */
  addStack(): void {
    this.closeMenus();
    this.activeView()?.openAddStack();
  }

  private showNotice(message: string): void {
    this.notice.set(message);
    if (this.noticeTimer) clearTimeout(this.noticeTimer);
    this.noticeTimer = setTimeout(() => this.notice.set(null), NOTICE_MS);
  }
}
