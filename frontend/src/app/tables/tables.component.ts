import {
  ChangeDetectorRef,
  Component,
  ElementRef,
  OnDestroy,
  OnInit,
  computed,
  inject,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { CommonModule, Location } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router, RouterModule } from '@angular/router';
import { Subject, interval, map, switchMap, takeUntil, startWith, catchError, of, throwError } from 'rxjs';

import { Game } from '../model/game';
import { TableService, TableSummary } from '../services/table.service';
import { AuthService } from '../services/auth.service';
import { ScreenService } from '../services/screen.service';
import { WalletService } from '../services/wallet.service';
import { count } from '../shared/count';
import { describeHttpError } from '../shared/http-error';
import { IconComponent } from '../shared/icon/icon.component';
import { goUp } from '../shared/page-bar/go-up';
import { PageBarComponent } from '../shared/page-bar/page-bar.component';
import {
  BuyInDialogComponent,
  MAX_BUY_IN_BIG_BLINDS,
  MIN_BUY_IN_BIG_BLINDS,
} from '../game-table/buy-in-dialog/buy-in-dialog.component';

/** Which tables the room is showing. Applied in the browser over the polled list. */
export type TableFilter = 'all' | 'open' | 'live' | 'mine';

/** What the tables can be ordered by. */
export type SortKey = 'name' | 'stakes' | 'buyIn' | 'seats' | 'players';

/**
 * Game variants the room advertises.
 *
 * Only No-Limit Hold'em and tournaments exist in the backend. The rest are
 * listed so the room reads as a poker lobby rather than a single-game page, and
 * are explicitly marked as unavailable -- they are not tabs that quietly do
 * nothing when pressed.
 */
export const GAME_TABS = [
  { id: 'tournaments', label: 'Tournaments', icon: 'trophy', route: '/tournaments', available: true },
  { id: 'jackpot', label: 'Jackpot', icon: 'jackpot', route: null, available: false },
  { id: 'holdem', label: "Hold'em", icon: 'cards', route: null, available: true },
  { id: 'omaha', label: 'Omaha', icon: 'omaha', route: null, available: false },
  { id: 'rummy', label: 'Rummy', icon: 'rummy', route: null, available: false },
  { id: 'sitgo', label: 'Sit & Go', icon: 'seat', route: null, available: false },
  { id: 'allin', label: 'All-in or Fold', icon: 'allin', route: null, available: false },
] as const;

/** Stakes offered as filters, matched on the big blind. */
export const STAKES: readonly { value: string; label: string; note: string; band: [number, number] | null }[] = [
  { value: 'any', label: 'All stakes', note: '', band: null },
  { value: 'micro', label: 'Micro', note: 'up to 25', band: [0, 25] },
  { value: 'low', label: 'Low', note: '26-100', band: [26, 100] },
  { value: 'mid', label: 'Mid', note: '101-500', band: [101, 500] },
  { value: 'high', label: 'High', note: 'over 500', band: [501, Number.MAX_SAFE_INTEGER] },
];

/**
 * The poker room: every table that currently exists, who is sitting at it, and a way
 * to take a seat. This is the entry point for playing against other real people.
 *
 * <p>On a phone it is one of the lobby's games rather than the lobby itself: it has a bar
 * with the way back to them, and its filters are a page of their own.
 */
@Component({
  selector: 'app-tables',
  standalone: true,
  imports: [CommonModule, FormsModule, RouterModule, IconComponent, BuyInDialogComponent, PageBarComponent],
  templateUrl: './tables.component.html',
  styleUrls: ['./tables.component.scss'],
})
export class TablesComponent implements OnInit, OnDestroy {
  private readonly tableService = inject(TableService);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly location = inject(Location);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroy$ = new Subject<void>();

  protected readonly wallet = inject(WalletService);

  /** A phone's page, or a wider screen's. */
  readonly phone = inject(ScreenService).phone;

  /**
   * Shown over the open tables, to pick one more: choosing a table hands it to the
   * multi-table page instead of navigating to it.
   */
  readonly picker = input(false, { transform: (value: boolean | undefined) => !!value });

  /**
   * Picker: the tables already open, which are shown rather than opened again.
   *
   * <p>Routed, the lobby has none -- and the router's input binding sets every input the
   * route does not supply to undefined, so the default alone is not enough.
   */
  readonly openIds = input<readonly string[], readonly string[] | undefined>([], {
    transform: ids => ids ?? [],
  });

  /**
   * Phone: the filters are on screen. In the address, so that the phone's own back button
   * leaves them -- except in the picker, which has none of its own.
   */
  readonly filters = input<string | undefined>(undefined);
  private readonly pickerFilters = signal(false);
  readonly filtersOpen = computed(() => (this.picker() ? this.pickerFilters() : this.filters() !== undefined));

  /** Picker: the table chosen, to watch. */
  readonly picked = output<TableSummary>();

  /** Picker: seated through Join Table, and the table as the new seat sees it. */
  readonly joined = output<{ table: TableSummary; view: Game }>();

  readonly tables = signal<TableSummary[]>([]);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly needsSignIn = signal(false);

  /** A passing word about a table -- that it is full, say -- rather than an error. */
  readonly notice = signal<string | null>(null);

  /** The table whose Join Table was pressed, while its buy-in is open. */
  readonly buyInTable = signal<TableSummary | null>(null);

  /** Seat-count options in the size filter. */
  readonly seatOptions = [2, 4, 6, 8, 9];

  // --------------------------------------------------------------- filters --
  // Applied in the browser over the polled list: the lobby endpoint returns every
  // table in one response and takes no query parameters, so narrowing the view
  // here costs nothing and stays instant between polls.

  readonly search = signal('');
  readonly statusFilter = signal<TableFilter>('all');
  readonly stakesFilter = signal<string>('any');

  /** Seat-count filter, matched against a table's maximum seats. */
  readonly seatsFilter = signal<string>('any');

  /** Show tables with no free seat. */
  readonly showFull = signal(true);

  /** Show tables nobody is sitting at. */
  readonly showEmpty = signal(true);

  readonly sortKey = signal<SortKey>('players');
  readonly sortDir = signal<'asc' | 'desc'>('desc');

  /** Phone: the cards go by buy-in, and only which way round is up to the player. */
  readonly buyInDir = signal<'asc' | 'desc'>('asc');

  /** Phone: the search box is in the bar, in place of its heading. */
  readonly searching = signal(false);
  private readonly searchBox = viewChild<ElementRef<HTMLInputElement>>('searchBox');

  readonly totalTables = computed(() => this.tables().length);

  readonly filteredTables = computed(() => {
    const term = this.search().trim().toLowerCase();
    const status = this.statusFilter();
    const band = STAKES.find((stakes) => stakes.value === this.stakesFilter())?.band;

    return this.tables().filter((table) => {
      if (term && !table.name.toLowerCase().includes(term)) {
        const inPlayers = table.playerNames.some((n) =>
          n.toLowerCase().includes(term)
        );
        if (!inPlayers) return false;
      }

      if (status === 'open' && !table.joinable) return false;
      if (status === 'live' && table.status !== 'RUNNING') return false;
      if (status === 'mine' && !this.isSeated(table)) return false;

      if (band && (table.bigBlind < band[0] || table.bigBlind > band[1])) {
        return false;
      }

      const seats = this.seatsFilter();
      if (seats !== 'any' && table.maxSeats !== Number(seats)) return false;

      if (!this.showFull() && table.openSeats === 0) return false;
      if (!this.showEmpty() && table.seatedPlayers === 0) return false;

      return true;
    });
  });

  /** The cards as rendered: filtered, then in the order chosen. */
  readonly visibleTables = computed(() => {
    const key = this.phone() ? 'buyIn' : this.sortKey();
    const dir = (this.phone() ? this.buyInDir() : this.sortDir()) === 'asc' ? 1 : -1;

    return [...this.filteredTables()].sort((a, b) => {
      let diff = 0;
      switch (key) {
        case 'name':
          diff = a.name.localeCompare(b.name);
          break;
        case 'stakes':
          diff = a.bigBlind - b.bigBlind;
          break;
        case 'buyIn':
          diff = this.minBuyIn(a) - this.minBuyIn(b);
          break;
        case 'seats':
          diff = a.maxSeats - b.maxSeats;
          break;
        case 'players':
          diff = a.seatedPlayers - b.seatedPlayers;
          break;
      }
      // Stable, predictable ordering of the tables that tie.
      return diff !== 0 ? diff * dir : a.name.localeCompare(b.name);
    });
  });

  /** The orders offered, as the sort bar names them. */
  protected readonly sortOptions: readonly { key: SortKey; label: string }[] = [
    { key: 'name', label: 'Table name' },
    { key: 'stakes', label: 'Stakes' },
    { key: 'seats', label: 'Seats' },
    { key: 'buyIn', label: 'Buy-in' },
    { key: 'players', label: 'Players' },
  ];

  /** Choosing the order in use flips its direction; a new one starts descending. */
  sortBy(key: SortKey): void {
    if (this.sortKey() === key) {
      this.sortDir.update((d) => (d === 'asc' ? 'desc' : 'asc'));
    } else {
      this.sortKey.set(key);
      this.sortDir.set('desc');
    }
  }

  turnBuyInOrder(): void {
    this.buyInDir.update((dir) => (dir === 'asc' ? 'desc' : 'asc'));
  }

  /** How many tables there are -- and how many of them are listed, if not all. */
  readonly tableCount = computed(() => {
    const [listed, all] = [this.filteredTables().length, this.totalTables()];
    return listed === all ? count(all, 'table', 'tables') : `${listed} of ${count(all, 'table', 'tables')}`;
  });

  /** True when tables exist but the current filters hide all of them. */
  readonly filteredEmpty = computed(
    () => this.tables().length > 0 && this.filteredTables().length === 0
  );

  /** Some filter is on, whatever is being searched for. */
  readonly filtersActive = computed(
    () =>
      this.statusFilter() !== 'all' ||
      this.stakesFilter() !== 'any' ||
      this.seatsFilter() !== 'any' ||
      !this.showFull() ||
      !this.showEmpty()
  );

  readonly hasActiveFilters = computed(() => this.search().trim() !== '' || this.filtersActive());

  clearFilters(): void {
    this.search.set('');
    this.resetFilters();
  }

  resetFilters(): void {
    this.statusFilter.set('all');
    this.stakesFilter.set('any');
    this.seatsFilter.set('any');
    this.showFull.set(true);
    this.showEmpty.set(true);
  }

  setStatusFilter(value: TableFilter): void {
    this.statusFilter.set(value);
  }

  protected readonly stakeOptions = STAKES;

  // --------------------------------------------------------------- a phone's --

  /** Where the bar's arrow goes. The picker has a way out of its own. */
  readonly backLabel = computed(() =>
    this.searching() ? 'Close search' : this.picker() ? '' : 'Back to the games'
  );

  /** Out of the search; otherwise up from the cash games to all the games. */
  goBack(): void {
    if (this.searching()) {
      this.closeSearch();
      return;
    }
    goUp(this.router, this.location, '/lobby');
  }

  openFilters(): void {
    if (this.picker()) {
      this.pickerFilters.set(true);
      return;
    }
    this.router.navigate(['/tables'], { queryParams: { filters: 'open' } });
  }

  closeFilters(): void {
    if (this.picker()) {
      this.pickerFilters.set(false);
      return;
    }
    goUp(this.router, this.location, '/tables', true);
  }

  openSearch(): void {
    this.searching.set(true);
    // Drawn and focused within the tap: a phone opens its keyboard for nothing later.
    this.changes.detectChanges();
    this.searchBox()?.nativeElement.focus();
  }

  closeSearch(): void {
    this.search.set('');
    this.searching.set(false);
  }

  // --------------------------------------------------------------- buy-in --

  /** What this table accepts as a buy-in: 40 to 100 big blinds, which the server enforces. */
  minBuyIn(table: TableSummary): number {
    return table.bigBlind * MIN_BUY_IN_BIG_BLINDS;
  }

  maxBuyIn(table: TableSummary): number {
    return this.wallet.maxBuyIn(table.bigBlind * MAX_BUY_IN_BIG_BLINDS);
  }

  /** What the buy-in button is called aloud: its face has no table's name on it. */
  joinLabel(table: TableSummary): string {
    return table.joinable
      ? `Join ${table.name}, buy-in: ${this.minBuyIn(table)} / ${this.maxBuyIn(table)}`
      : `${table.name} is full`;
  }

  protected readonly gameTabs = GAME_TABS;

  statusLabel(table: TableSummary): string {
    if (table.status === 'RUNNING') return 'In play';
    if (!table.joinable) return 'Full';
    if (table.seatedPlayers === 0) return 'Open';
    return 'Waiting';
  }

  statusClass(table: TableSummary): string {
    if (table.status === 'RUNNING') return 'badge-live';
    if (!table.joinable) return 'badge-full';
    return 'badge-waiting';
  }

  ngOnInit(): void {
    // The lobby is shared state, so poll rather than show a stale list. The WebSocket
    // feed is per-table, not lobby-wide, so there is nothing to subscribe to here.
    // Tables are for accounts, so there is nothing to ask for with nobody signed in.
    interval(5000)
      .pipe(
        startWith(0),
        switchMap(() =>
          (this.auth.isAuthenticated() ? this.tableService.listTables() : throwError(() => ({ status: 401 }))).pipe(
            map((tables) => ({ tables, failure: null as unknown })),
            catchError((failure: unknown) => of({ tables: null, failure }))
          )
        ),
        takeUntil(this.destroy$)
      )
      .subscribe(({ tables, failure }) => {
        this.loading.set(false);
        if (tables) {
          this.error.set(null);
          this.needsSignIn.set(false);
          this.tables.set(tables);
        } else {
          // One failed look does not mean the tables are gone.
          this.error.set(this.messageFor(failure));
          if (this.needsSignIn()) this.tables.set([]);
        }
      });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  goToSignIn(): void {
    this.router.navigate(['/auth/login']);
  }

  get playerName(): string {
    return this.auth.getCurrentUserValue()?.username ?? 'Player';
  }

  /**
   * Opens a table: a click anywhere on its card. Nobody is seated by this and no buy-in
   * opens -- a player who is not at the table watches it, and one who is goes back to
   * their seat.
   */
  openTable(table: TableSummary): void {
    this.notice.set(null);
    if (this.picker()) {
      this.picked.emit(table);
      return;
    }
    this.router.navigate(['/game'], { queryParams: { tableId: table.id } });
  }

  /**
   * Join Table: the buy-in for the first free seat, the same dialog an empty seat at the
   * table opens.
   *
   * <p>A player already seated there goes back to the seat; nobody buys in twice. A full
   * table says so.
   */
  joinTable(table: TableSummary): void {
    this.notice.set(null);
    if (this.isSeated(table)) {
      this.openTable(table);
      return;
    }
    if (!table.joinable) {
      this.notice.set(`${table.name} is full. Click it to watch, or pick another table.`);
      return;
    }
    this.buyInTable.set(table);
  }

  closeBuyIn(): void {
    this.buyInTable.set(null);
  }

  /** Seated: the table opens with the player in their seat. */
  onJoined(table: TableSummary, view: Game): void {
    this.buyInTable.set(null);
    if (this.picker()) {
      this.joined.emit({ table, view });
      return;
    }
    this.router.navigate(['/game'], { queryParams: { tableId: table.id } });
  }

  /** Picker: this table already has a tab. */
  isOpen(table: TableSummary): boolean {
    return this.openIds().includes(table.id);
  }

  isSeated(table: TableSummary): boolean {
    return table.playerNames.some((n) => n.toLowerCase() === this.playerName.toLowerCase());
  }

  trackById(_index: number, table: TableSummary): string {
    return table.id;
  }

  /** Surfaces the backend's message rather than a generic failure string. */
  private messageFor(err: unknown): string {
    const failure = err as { status?: number; error?: unknown };
    // Seats are bound to a user account, so the table API is authenticated.
    if (failure?.status === 401 || failure?.status === 403) {
      this.needsSignIn.set(true);
      return 'Sign in to see and join tables.';
    }
    return describeHttpError(failure);
  }
}
