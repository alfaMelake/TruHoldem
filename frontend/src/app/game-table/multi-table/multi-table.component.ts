import { DecimalPipe, NgFor, NgIf } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  Injector,
  OnInit,
  afterNextRender,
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
import { catchError, map, of } from 'rxjs';

import { Card } from '../../model/card';
import { Game } from '../../model/game';
import { ErrorHandlerService } from '../../services/error-handler.service';
import { MAX_OPEN_TABLES, OpenTable, OpenTablesService, TableTabState } from '../../services/open-tables.service';
import { MyTable, TableService, TableSummary } from '../../services/table.service';
import { UiStateService } from '../../services/ui-state.service';
import { GameSettingsService } from '../../services/game-settings.service';
import {
  TableSettingsSection,
  TableSettingsSheetComponent,
} from '../table-settings-sheet/table-settings-sheet.component';
import { IconComponent } from '../../shared/icon/icon.component';
import { TableMenuIconComponent } from './table-menu-icon.component';
import { ToBodyDirective } from '../../shared/to-body.directive';
import { LoadingScreenComponent } from '../../shared/loading-screen/loading-screen.component';
import { PlayingCardComponent } from '../../shared/playing-card/playing-card.component';
import { TablesComponent } from '../../tables/tables.component';
import { BuyInDialogComponent } from '../buy-in-dialog/buy-in-dialog.component';
import { GameTableComponent, TURN_FINAL_SECONDS } from '../game-table.component';

/** A horizontal swipe has to travel this far, mostly sideways, to change tables. */
const SWIPE_MIN_PX = 60;
const SWIPE_MAX_MS = 700;

/** How long a notice in the header stays up. */
const NOTICE_MS = 3500;

const LIMIT_NOTICE = `You can have ${MAX_OPEN_TABLES} tables open at once. Close one to open another.`;

const NO_QUICK_SEAT_NOTICE = 'No table has a free seat right now. Open the lobby to watch one.';

/** How far a re-sent deadline may move and still be the same turn's. */
const RING_JITTER_MS = 500;

/** The Plus button's dropdown, and how close it may come to the edges of the screen. */
const ADD_MENU_WIDTH = 200;
const ADD_MENU_MARGIN = 8;

/** Stakes as a tab has room for them: "500 / 1000" as "500/1K". */
const shortStakes = (stakes: string): string =>
  stakes
    .replace(/\s*\/\s*/, '/')
    .replace(/\d+/g, digits => {
      const amount = Number(digits);
      if (amount >= 1_000_000) return `${+(amount / 1_000_000).toFixed(2)}M`;
      return amount >= 1000 ? `${+(amount / 1000).toFixed(2)}K` : digits;
    });

/**
 * The countdown drawn round a tab while the player is on the clock there, in the same two
 * stages as the nameplate's: the first part of the turn in purple, then the last
 * {@link TURN_FINAL_SECONDS} in red, each draining the ring from end to end. A straddle
 * decision is all one purple stage.
 */
interface TurnRing {
  /** The table and its deadline: a new deadline is a new ring. */
  key: string;
  /** The purple stage, in ms; 0 for a turn no longer than the red one. */
  first: number;
  /** The red stage, in ms; 0 for a straddle decision. */
  last: number;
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
/** The pages under Settings in the table menu, in the reference's order. */
const TABLE_SETTINGS: readonly { cy: string; name: string; section: TableSettingsSection }[] = [
  { cy: 'setting-skins', name: "Table's Skins", section: 'themes' },
  { cy: 'setting-shortcuts', name: 'Shortcut Buttons Settings', section: 'rates' },
  { cy: 'setting-sound', name: 'Sound Settings', section: 'sound' },
  { cy: 'setting-chat', name: 'Chat Settings', section: 'chat' },
  { cy: 'setting-auto-rebuy', name: 'Auto Buy-In And Auto Rebuy', section: 'buyin' },
];

@Component({
  selector: 'app-multi-table',
  standalone: true,
  imports: [NgFor, NgIf, DecimalPipe, IconComponent, TableMenuIconComponent, ToBodyDirective, PlayingCardComponent, GameTableComponent, TablesComponent,
    BuyInDialogComponent, LoadingScreenComponent, TableSettingsSheetComponent],
  templateUrl: './multi-table.component.html',
  styleUrls: ['./multi-table.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(document:keydown.escape)': 'closeAll()',
    '(document:click)': 'onDocumentClick($event)',
  },
})
export class MultiTableComponent implements OnInit {
  protected readonly open = inject(OpenTablesService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly tableService = inject(TableService);
  private readonly uiState = inject(UiStateService);
  private readonly gameSettings = inject(GameSettingsService);
  private readonly errorHandler = inject(ErrorHandlerService);
  private readonly destroyRef = inject(DestroyRef);

  private readonly views = viewChildren(GameTableComponent);
  private readonly strip = viewChild<ElementRef<HTMLElement>>('strip');
  private readonly bar = viewChild<ElementRef<HTMLElement>>('bar');
  private readonly menuBack = viewChild<ElementRef<HTMLElement>>('menuBack');
  private readonly injector = inject(Injector);

  /**
   * This page is the first the browser has loaded -- a refresh, or a link opened from
   * outside -- rather than one reached from inside the app. Read before the navigation
   * that created it has finished, which is the only moment it can be told apart.
   */
  private readonly pageLoad = !this.router.navigated;

  readonly maxTables = MAX_OPEN_TABLES;

  readonly menuOpen = signal(false);

  /** Which page of the menu is showing: its own list, or Settings in its place. */
  readonly menuPage = signal<'main' | 'settings'>('main');

  /** What Settings lists, each to have a page of its own later. */
  readonly settings = TABLE_SETTINGS;

  /** The Settings sheet, open on a page, and which page of the menu its arrow goes back to. */
  readonly settingsSheet = signal<{ section: TableSettingsSection; from: 'main' | 'settings' } | null>(null);

  readonly addMenuOpen = signal(false);
  /** Where the Plus dropdown sits along the header, in px from its left edge. */
  readonly addMenuLeft = signal(0);
  readonly addMenuWidth = ADD_MENU_WIDTH;
  readonly pickerOpen = signal(false);
  readonly infoOpen = signal(false);
  readonly notice = signal<string | null>(null);
  private noticeTimer: ReturnType<typeof setTimeout> | null = null;

  /** Working out which tables to put back after a reload. */
  readonly restoring = signal(false);

  /** Quick Join is asking the server for a table. */
  readonly quickJoinBusy = signal(false);

  /** The table Quick Join found, while its buy-in is open. */
  readonly quickJoinTable = signal<TableSummary | null>(null);

  readonly soundEnabled = this.uiState.soundEnabled;

  /** The table view on screen. */
  private readonly activeView = computed(() =>
    this.views().find(view => view.tableId() === this.open.activeId()) ?? null);

  /** The tables are being put back, or the one on screen is still on its way. */
  readonly loading = computed(() =>
    this.restoring() || (this.open.activeId() !== null && (this.activeView()?.opening() ?? true)));

  private readonly activeState = computed(() => {
    const id = this.open.activeId();
    return id ? this.open.states().get(id) ?? null : null;
  });

  /** Ids of the open tables, for the lobby to mark. */
  readonly openIds = computed(() => this.open.tables().map(t => t.id));

  /** Leave or just close: what the menu offers for the table on screen. */
  readonly activeSeated = computed(() => !!this.activeState()?.seated);

  /** The menu's Stand Up: only from a seat at the table on screen. */
  readonly canStandUp = computed(() => this.activeView()?.canStandUp() ?? false);

  /** The menu's Add Money To Table: as the Add Stack button, and not with a full stack. */
  readonly canAddMoney = computed(() => this.activeView()?.canAddMoney() ?? false);

  /** The particulars of the table on screen, for the information panel: always that table's. */
  readonly activeInfo = computed(() => this.activeView()?.tableInfo() ?? null);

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
    if (this.open.restored) {
      this.followAddress(null);
      return;
    }

    // The first visit to the tables since the page loaded: put back the ones the player
    // is seated at -- asking the server which those are -- and none they were only
    // watching. A seat survives a reload; watching does not.
    this.restoring.set(true);
    this.tableService.myTables()
      .pipe(
        map((tables: MyTable[]) => new Set(tables.map(t => t.id)) as ReadonlySet<string>),
        catchError(() => of(null)),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe(seatedIds => {
        this.open.restoreSeated(seatedIds);
        this.restoring.set(false);

        // A reload of a table being watched comes back out of it. Anything else in the
        // address -- a table chosen in the lobby a moment ago, or one the server could not
        // be asked about -- is opened as normal.
        const named = this.route.snapshot.queryParamMap.get('tableId');
        const watchedBeforeReload = this.pageLoad && !!named && !!seatedIds && !seatedIds.has(named);
        this.followAddress(watchedBeforeReload ? named : null);
      });
  }

  /**
   * Opens the table the address names, and goes to the lobby when nothing is left open.
   *
   * @param skip a table not to open when the address first names it: the one a reload
   *   has just taken the player out of watching
   */
  private followAddress(skip: string | null): void {
    let first = true;
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      const id = params.get('tableId');
      const skipped = first && id !== null && id === skip;
      first = false;
      if (id && !skipped && this.open.open(id, params.get('tableName') ?? '') === 'full') {
        this.showNotice(LIMIT_NOTICE);
        // Back to the table that was on screen; nothing was closed to make room.
        const active = this.open.activeId();
        if (active) {
          this.router.navigate([], { relativeTo: this.route, queryParams: { tableId: active }, replaceUrl: true });
        }
      }
      // Nothing open: the lobby. Otherwise the address is moved to the table on screen --
      // off the skipped one, say -- by the effect that keeps the two in step.
      if (this.open.count() === 0) {
        this.router.navigate(['/tables'], { replaceUrl: skipped });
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

  /** The tab's own words: the stakes, or the name until they are known. */
  labelOf(table: OpenTable): string {
    const stakes = this.stateOf(table)?.stakes;
    return (stakes && shortStakes(stakes)) || table.name.slice(0, 6) || 'Table';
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

  /** The ring drawn at each table, and the deadline it was drawn for, so redrawing never restarts one. */
  private readonly ringCache = new Map<string, TurnRing & { endsAt: number }>();

  private readonly rings = computed(() => {
    const now = Date.now();
    const rings = new Map<string, TurnRing>();
    for (const [id, state] of this.open.states()) {
      if (!state.heroTurn || !state.turnEndsAt || !state.turnSeconds) continue;
      let ring = this.ringCache.get(id);
      // Every update re-anchors the deadline to this browser's clock, so the same deadline
      // comes back a few milliseconds either way: that is the same ring. Anything further
      // off is a new turn, a reset or an extension, and a new ring.
      if (!ring || Math.abs(ring.endsAt - state.turnEndsAt) > RING_JITTER_MS) {
        const total = state.turnSeconds * 1000;
        const left = Math.min(total, Math.max(0, state.turnEndsAt - now));
        const last = state.straddle ? 0 : Math.min(TURN_FINAL_SECONDS * 1000, total);
        ring = {
          key: `${id}:${state.turnEndsAt}`,
          first: total - last,
          last,
          delay: -(total - left),
          endsAt: state.turnEndsAt,
        };
        this.ringCache.set(id, ring);
      }
      rings.set(id, ring);
    }
    // Forget rings no longer drawn.
    for (const id of this.ringCache.keys()) {
      if (!rings.has(id)) this.ringCache.delete(id);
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

  // ------------------------------------------------------------ plus button --

  /**
   * The plus button: Quick Join or the lobby, from a dropdown held inside the screen.
   * At the table limit it says so instead, with nothing closed to make room.
   */
  toggleAddMenu(button: HTMLElement): void {
    if (this.addMenuOpen()) {
      this.addMenuOpen.set(false);
      return;
    }
    this.closeMenus();
    this.infoOpen.set(false);
    if (this.open.isFull()) {
      this.showNotice(LIMIT_NOTICE);
      return;
    }
    const bar = this.bar()?.nativeElement.getBoundingClientRect();
    const plus = button.getBoundingClientRect();
    if (bar) {
      const centred = plus.left - bar.left + plus.width / 2 - ADD_MENU_WIDTH / 2;
      const furthest = Math.max(ADD_MENU_MARGIN, bar.width - ADD_MENU_WIDTH - ADD_MENU_MARGIN);
      this.addMenuLeft.set(Math.min(Math.max(centred, ADD_MENU_MARGIN), furthest));
    }
    this.addMenuOpen.set(true);
  }

  /** The lobby, over the tables, so they keep playing meanwhile. */
  openLobby(): void {
    this.addMenuOpen.set(false);
    if (this.open.isFull()) {
      this.showNotice(LIMIT_NOTICE);
      return;
    }
    this.pickerOpen.set(true);
  }

  /**
   * Quick Join: the server picks a table like the one on screen with a free seat, and
   * the buy-in opens for it. Nobody is seated until the buy-in is confirmed, and then
   * by the same seating every other way in uses.
   */
  quickJoin(): void {
    this.addMenuOpen.set(false);
    if (this.quickJoinBusy()) return;
    this.quickJoinBusy.set(true);
    this.tableService.quickJoin(this.open.activeId())
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: table => {
          this.quickJoinBusy.set(false);
          if (!table) {
            this.showNotice(NO_QUICK_SEAT_NOTICE);
          } else if (this.open.isFull() && !this.open.tables().some(t => t.id === table.id)) {
            this.showNotice(LIMIT_NOTICE);
          } else {
            this.quickJoinTable.set(table);
          }
        },
        error: () => {
          this.quickJoinBusy.set(false);
          this.showNotice('Quick Join could not reach the server. Please try again.');
        },
      });
  }

  closeQuickJoin(): void {
    this.quickJoinTable.set(null);
  }

  /** Seated by Quick Join: the table opens on screen, the player in their seat. */
  onQuickJoined(table: TableSummary, view: Game): void {
    this.quickJoinTable.set(null);
    this.showSeatedTable(table, view);
  }

  closePicker(): void {
    this.pickerOpen.set(false);
  }

  /** A table clicked in the lobby: opened to watch. */
  openPicked(table: TableSummary): void {
    this.pickerOpen.set(false);
    if (this.open.open(table.id, table.name) === 'full') {
      this.showNotice(LIMIT_NOTICE);
    }
  }

  /** Seated from the lobby's Join Table: the table opens on screen, the player in their seat. */
  onPickerJoined(event: { table: TableSummary; view: Game }): void {
    this.pickerOpen.set(false);
    this.showSeatedTable(event.table, event.view);
  }

  private showSeatedTable(table: TableSummary, view: Game): void {
    const already = this.views().find(v => v.tableId() === table.id);
    if (this.open.open(table.id, table.name) === 'full') {
      this.showNotice(LIMIT_NOTICE);
      return;
    }
    // A table that was open already, being watched, takes the seat now rather than when
    // its next update arrives. A newly opened one loads seated.
    already?.adoptSeat(view);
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

  // --------------------------------------------------------------- info panel --

  toggleInfo(): void {
    this.closeMenus();
    this.infoOpen.update(open => !open);
  }

  closeInfo(): void {
    this.infoOpen.set(false);
  }

  // ------------------------------------------------------------------- menu --

  toggleMenu(): void {
    const opening = !this.menuOpen();
    this.addMenuOpen.set(false);
    if (opening) this.infoOpen.set(false);
    // The menu always opens on its own list.
    this.menuPage.set('main');
    this.menuOpen.set(opening);
  }

  closeMenus(): void {
    this.menuOpen.set(false);
    this.menuPage.set('main');
    this.addMenuOpen.set(false);
  }

  /** Escape: every popup the header has open. */
  closeAll(): void {
    this.closeMenus();
    this.infoOpen.set(false);
  }

  onDocumentClick(event: MouseEvent): void {
    const target = event.target as Element | null;
    // The menu closes on its scrim or an item that does something; a faded item does nothing.
    // The Settings sheet's arrow opens the menu as it is pressed: that press is not outside it.
    if (this.menuOpen() && !target?.closest('.mt-menu, .mt-drawer, .mt-scrim, .ts-backdrop')) {
      this.menuOpen.set(false);
      this.menuPage.set('main');
    }
    if (this.addMenuOpen() && !target?.closest('.mt-add-menu, .mt-plus')) {
      this.addMenuOpen.set(false);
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
    this.closeAll();
    this.activeView()?.openAddStack();
  }

  // -------------------------------------------------------------- the menu --

  /**
   * Stand Up: out of the seat, still at the table to watch -- once the table has asked and
   * been told yes. Nothing without a seat.
   */
  standUp(): void {
    if (!this.canStandUp()) return;
    this.closeMenus();
    this.activeView()?.askToStandUp();
  }

  /** Leave Game: asks first from a seat, then closes the table; watching, just closes it. */
  leaveGame(): void {
    if (!this.open.activeId()) return;
    this.closeMenus();
    this.activeView()?.leaveGame();
  }

  /** Add Money To Table: the Add Stack button's job. Nothing with the stack already full. */
  addMoney(): void {
    if (!this.canAddMoney()) return;
    this.addStack();
  }

  /** Replay: kept in the menu; what it opens is still to come. */
  replay(): void {
    // Not wired yet.
  }

  /** Table Settings: the Settings sheet, on its Table settings page. */
  openTableSettings(): void {
    this.closeMenus();
    this.settingsSheet.set({ section: 'table', from: 'main' });
  }

  /** Settings: its own page in the menu, in place of the list, with the way back on top. */
  openSettings(): void {
    this.menuPage.set('settings');
    // The item pressed has gone with the list: the keyboard goes to the way back.
    afterNextRender(() => this.menuBack()?.nativeElement.focus(), { injector: this.injector });
  }

  /** The arrow at the top of Settings: back to the menu's own list. */
  closeSettings(): void {
    this.menuPage.set('main');
  }

  /** One of Settings' items: the Settings sheet, on the page that item names. */
  openSetting(section: TableSettingsSection): void {
    this.closeMenus();
    this.settingsSheet.set({ section, from: 'settings' });
  }

  closeSettingsSheet(): void {
    this.settingsSheet.set(null);
  }

  /** The sheet's arrow: back to the menu, on the page the sheet was opened from. */
  backFromSettingsSheet(): void {
    const from = this.settingsSheet()?.from ?? 'settings';
    this.settingsSheet.set(null);
    this.infoOpen.set(false);
    this.addMenuOpen.set(false);
    this.menuPage.set(from);
    this.menuOpen.set(true);
  }

  // ------------------------------------------------------ the turn on screen --

  /** Tables already brought on screen for the turn they are on; a table leaves when its turn does. */
  private readonly turnsShown = new Set<string>();

  /**
   * Show Table On Your Turn: with several tables open, the one where it is the player's
   * turn comes on screen -- unless they are deciding on the one in front of them, when it
   * waits until that is done. Each turn is shown once: a player who looks elsewhere while
   * a table waits on them is left to.
   */
  private readonly showTurnTable = effect(() => {
    const states = this.open.states();
    const activeId = this.open.activeId();
    const wanted = this.gameSettings.showTableOnTurn();
    untracked(() => {
      for (const id of [...this.turnsShown]) {
        if (!states.get(id)?.heroTurn) this.turnsShown.delete(id);
      }
      if (activeId && states.get(activeId)?.heroTurn) {
        this.turnsShown.add(activeId);
        return;
      }
      if (!wanted) return;
      const next = [...states.entries()]
        .filter(([id, state]) => state.heroTurn && !this.turnsShown.has(id))
        .sort(([, a], [, b]) => (a.turnEndsAt ?? Infinity) - (b.turnEndsAt ?? Infinity))[0];
      if (!next) return;
      this.turnsShown.add(next[0]);
      this.open.activate(next[0]);
    });
  });

  private showNotice(message: string): void {
    this.notice.set(message);
    if (this.noticeTimer) clearTimeout(this.noticeTimer);
    this.noticeTimer = setTimeout(() => this.notice.set(null), NOTICE_MS);
  }
}
