import { Component, OnDestroy, OnInit, computed, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router, RouterModule } from '@angular/router';
import { Subject, interval, switchMap, takeUntil, startWith, catchError, of } from 'rxjs';

import { TableService, TableSummary } from '../services/table.service';
import { AuthService } from '../services/auth.service';
import { WalletService } from '../services/wallet.service';
import { IconComponent } from '../shared/icon/icon.component';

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
  imports: [CommonModule, FormsModule, RouterModule, IconComponent],
  templateUrl: './tables.component.html',
  styleUrls: ['./tables.component.scss'],
})
export class TablesComponent implements OnInit, OnDestroy {
  private readonly tableService = inject(TableService);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly destroy$ = new Subject<void>();

  protected readonly wallet = inject(WalletService);

  readonly tables = signal<TableSummary[]>([]);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly busyTableId = signal<string | null>(null);
  readonly needsSignIn = signal(false);

  readonly showCreate = signal(false);

  /**
   * The table whose Remove button has been pressed once.
   *
   * <p>Removing a table takes everyone still sitting at it out of their game, so it asks
   * first. The question is asked in the card itself rather than through a browser
   * confirm dialog, which blocks the whole page and looks nothing like the rest of the
   * room.
   */
  readonly confirmingRemoveId = signal<string | null>(null);

  newTable = { name: '', maxSeats: 6, smallBlind: 25, bigBlind: 50 };
  buyIn = 5000;

  /** Seat count options offered when creating a table. */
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

  /**
   * What this table will accept as a buy-in.
   *
   * Blinds are the only sizing the lobby knows about, so the range follows the
   * usual cash-game convention of 20-100 big blinds. There is no server-side
   * minimum or maximum to read.
   */
  minBuyIn(table: TableSummary): number {
    return table.bigBlind * 20;
  }

  maxBuyIn(table: TableSummary): number {
    return this.wallet.maxBuyIn(table.bigBlind * 100);
  }

  setBuyInPreset(table: TableSummary, preset: 'min' | 'half' | 'max'): void {
    const min = this.minBuyIn(table);
    const max = this.maxBuyIn(table);
    this.buyIn =
      preset === 'min' ? min : preset === 'max' ? max : Math.round((min + max) / 2);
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

  createTable(): void {
    if (this.newTable.bigBlind <= this.newTable.smallBlind) {
      this.error.set('Big blind must be larger than the small blind.');
      return;
    }
    this.error.set(null);
    this.tableService.createTable(this.newTable).subscribe({
      next: (table) => {
        this.showCreate.set(false);
        this.tables.update((list) => [table, ...list]);
        this.join(table);
      },
      error: (err) => this.error.set(this.messageFor(err)),
    });
  }

  join(table: TableSummary): void {
    this.error.set(null);
    this.busyTableId.set(table.id);
    this.tableService
      .joinTable(table.id, { startingChips: this.buyIn })
      .subscribe({
        next: () => {
          this.busyTableId.set(null);
          this.router.navigate(['/game'], { queryParams: { tableId: table.id } });
        },
        error: (err) => {
          this.busyTableId.set(null);
          this.error.set(this.messageFor(err));
        },
      });
  }

  /** First press of Remove: ask, rather than delete a table out from under people. */
  askToRemove(table: TableSummary): void {
    this.error.set(null);
    this.confirmingRemoveId.set(table.id);
  }

  cancelRemove(): void {
    this.confirmingRemoveId.set(null);
  }

  /**
   * Deletes a table and everything seated at it.
   *
   * <p>Any signed-in player may do this for now: it is how an abandoned table gets
   * cleared out of the room. It will become the table owner's alone later.
   */
  confirmRemove(table: TableSummary): void {
    this.error.set(null);
    this.busyTableId.set(table.id);
    this.tableService.deleteTable(table.id).subscribe({
      next: () => {
        this.busyTableId.set(null);
        this.confirmingRemoveId.set(null);
        // Drop it now rather than waiting out the poll, so the card does not sit there
        // looking as though the button did nothing.
        this.tables.update((list) => list.filter((t) => t.id !== table.id));
      },
      error: (err) => {
        this.busyTableId.set(null);
        this.confirmingRemoveId.set(null);
        this.error.set(this.messageFor(err));
      },
    });
  }

  /** Opens a table you are already seated at without trying to take another seat. */
  openTable(table: TableSummary): void {
    this.router.navigate(['/game'], { queryParams: { tableId: table.id } });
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
