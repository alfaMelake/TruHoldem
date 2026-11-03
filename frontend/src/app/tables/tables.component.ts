import { Component, OnDestroy, OnInit, computed, inject, input, output, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router, RouterModule } from '@angular/router';
import { Subject, interval, switchMap, takeUntil, startWith, catchError, of } from 'rxjs';

import { Game } from '../model/game';
import { TableService, TableSummary } from '../services/table.service';
import { AuthService } from '../services/auth.service';
import { WalletService } from '../services/wallet.service';
import { IconComponent } from '../shared/icon/icon.component';
import {
  BuyInDialogComponent,
  MAX_BUY_IN_BIG_BLINDS,
  MIN_BUY_IN_BIG_BLINDS,
} from '../game-table/buy-in-dialog/buy-in-dialog.component';

/** Which tables the room is showing. Applied in the browser over the polled list. */
export type TableFilter = 'all' | 'open' | 'live' | 'mine';

/** Sortable columns in the table list. */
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

function formatClock(d: Date): string {
  return d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
}

/** Stake bands offered in the filter bar, matched on big blind. */
const STAKE_BANDS: Record<string, [number, number]> = {
  micro: [0, 25],
  low: [26, 100],
  mid: [101, 500],
  high: [501, Number.MAX_SAFE_INTEGER],
};

/**
 * The poker room: every table that currently exists, who is sitting at it, and a way
 * to take a seat. This is the entry point for playing against other real people.
 */
@Component({
  selector: 'app-tables',
  standalone: true,
  imports: [CommonModule, FormsModule, RouterModule, IconComponent, BuyInDialogComponent],
  templateUrl: './tables.component.html',
  styleUrls: ['./tables.component.scss'],
})
export class TablesComponent implements OnInit, OnDestroy {
  private readonly tableService = inject(TableService);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly destroy$ = new Subject<void>();

  protected readonly wallet = inject(WalletService);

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

  /**
   * Room totals, summed from the same polled list the table renders. Nothing
   * else reports them, so a figure that is not derivable from this list -- a
   * site-wide player count, for instance -- is not shown at all.
   */
  readonly totalTables = computed(() => this.tables().length);
  readonly totalPlayers = computed(() =>
    this.tables().reduce((sum, t) => sum + t.seatedPlayers, 0)
  );

  /** Wall clock in the room header, ticked once a minute. */
  readonly clock = signal(formatClock(new Date()));

  readonly filteredTables = computed(() => {
    const term = this.search().trim().toLowerCase();
    const status = this.statusFilter();
    const band = STAKE_BANDS[this.stakesFilter()];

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

  /** The rows as rendered: filtered, then ordered by the active column. */
  readonly visibleTables = computed(() => {
    const key = this.sortKey();
    const dir = this.sortDir() === 'asc' ? 1 : -1;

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
      // Stable, predictable ordering when the sorted column ties.
      return diff !== 0 ? diff * dir : a.name.localeCompare(b.name);
    });
  });

  /** Clicking the active column flips direction; a new column starts descending. */
  sortBy(key: SortKey): void {
    if (this.sortKey() === key) {
      this.sortDir.update((d) => (d === 'asc' ? 'desc' : 'asc'));
    } else {
      this.sortKey.set(key);
      this.sortDir.set('desc');
    }
  }

  /** True when tables exist but the current filters hide all of them. */
  readonly filteredEmpty = computed(
    () => this.tables().length > 0 && this.filteredTables().length === 0
  );

  readonly hasActiveFilters = computed(
    () =>
      this.search().trim() !== '' ||
      this.statusFilter() !== 'all' ||
      this.stakesFilter() !== 'any' ||
      this.seatsFilter() !== 'any' ||
      !this.showFull() ||
      !this.showEmpty()
  );

  clearFilters(): void {
    this.search.set('');
    this.statusFilter.set('all');
    this.stakesFilter.set('any');
    this.seatsFilter.set('any');
    this.showFull.set(true);
    this.showEmpty.set(true);
  }

  setStatusFilter(value: TableFilter): void {
    this.statusFilter.set(value);
  }

  // --------------------------------------------------------------- buy-in --

  /** What this table accepts as a buy-in: 40 to 100 big blinds, which the server enforces. */
  minBuyIn(table: TableSummary): number {
    return table.bigBlind * MIN_BUY_IN_BIG_BLINDS;
  }

  maxBuyIn(table: TableSummary): number {
    return this.wallet.maxBuyIn(table.bigBlind * MAX_BUY_IN_BIG_BLINDS);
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
    interval(5000)
      .pipe(
        startWith(0),
        switchMap(() =>
          this.tableService.listTables().pipe(
            catchError((err) => {
              this.error.set(this.messageFor(err));
              return of([] as TableSummary[]);
            })
          )
        ),
        takeUntil(this.destroy$)
      )
      .subscribe((tables) => {
        this.tables.set(tables);
        this.loading.set(false);
      });

    // The header clock only shows hours and minutes, so a half-minute tick is
    // enough to keep it from sitting visibly behind the system clock.
    interval(30_000)
      .pipe(takeUntil(this.destroy$))
      .subscribe(() => this.clock.set(formatClock(new Date())));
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
   * Opens a table: a click anywhere on its row. Nobody is seated by this and no buy-in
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
   * table opens. The row underneath does not also hear the click -- that would open the
   * table to watch instead.
   *
   * <p>A player already seated there goes back to the seat; nobody buys in twice. A full
   * table says so.
   */
  joinTable(table: TableSummary, event?: Event): void {
    event?.stopPropagation();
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
    const httpErr = err as { status?: number; error?: { message?: string } };
    // Seats are bound to a user account, so the table API is authenticated. The
    // backend answers 403 for an anonymous caller, not 401.
    if (httpErr?.status === 401 || httpErr?.status === 403) {
      this.needsSignIn.set(true);
      return 'Sign in to see and join tables.';
    }
    return httpErr?.error?.message ?? 'Something went wrong. Please try again.';
  }
}
