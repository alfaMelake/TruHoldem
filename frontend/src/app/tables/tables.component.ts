import { Component, OnDestroy, OnInit, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { Subject, interval, switchMap, takeUntil, startWith, catchError, of } from 'rxjs';

import { TableService, TableSummary } from '../services/table.service';
import { AuthService } from '../services/auth.service';

/**
 * The poker room: every table that currently exists, who is sitting at it, and a way
 * to take a seat. This is the entry point for playing against other real people.
 */
@Component({
  selector: 'app-tables',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './tables.component.html',
  styleUrls: ['./tables.component.scss'],
})
export class TablesComponent implements OnInit, OnDestroy {
  private readonly tableService = inject(TableService);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly destroy$ = new Subject<void>();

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
