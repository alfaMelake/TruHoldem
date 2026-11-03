import { DecimalPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { Subject, catchError, filter, fromEvent, interval, map, merge, of, startWith, switchMap } from 'rxjs';

import { MyTable, TableService } from '../services/table.service';
import { IconComponent } from '../shared/icon/icon.component';

/** How often the list is checked against the server while it is on screen. */
const REFRESH_MS = 5000;

/**
 * The tables the player is sitting at, and the way back to each.
 *
 * <p>Read from the server's own seating -- never from what this browser has open or has
 * watched -- so a table is here exactly while the player holds a seat there: taken from
 * anywhere, it appears; given up, or released by the server, it goes. A seat the server is
 * still holding through a dropped connection stays listed for as long as it holds it.
 */
@Component({
  selector: 'app-my-tables',
  standalone: true,
  imports: [DecimalPipe, RouterLink, IconComponent],
  templateUrl: './my-tables.component.html',
  styleUrls: ['./my-tables.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class MyTablesComponent implements OnInit {
  private readonly tableService = inject(TableService);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  readonly tables = signal<MyTable[]>([]);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly needsSignIn = signal(false);

  /** Asks again at once, outside the regular refresh. */
  private readonly refreshNow = new Subject<void>();

  ngOnInit(): void {
    // The lobby is polled the same way: seating is shared state, and a seat can be taken
    // or given up from another device, or released by the server, at any moment. Coming
    // back to the page is a reason to look again straight away.
    const visible = fromEvent(document, 'visibilitychange').pipe(filter(() => document.visibilityState === 'visible'));
    merge(interval(REFRESH_MS), visible, this.refreshNow)
      .pipe(
        startWith(null),
        switchMap(() =>
          this.tableService.myTables().pipe(
            map(tables => ({ tables, failure: null as unknown })),
            catchError(failure => of({ tables: null, failure })),
          )),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe(({ tables, failure }) => {
        this.loading.set(false);
        if (tables) {
          this.error.set(null);
          this.tables.set(tables);
        } else {
          this.error.set(this.messageFor(failure));
        }
      });
  }

  refresh(): void {
    this.refreshNow.next();
  }

  /**
   * Back to a table: the seat is already the player's, so it opens with them in it and
   * nothing is bought or taken. A tournament seat is played from the tournament's page.
   */
  open(table: MyTable): void {
    if (table.tournamentId) {
      this.router.navigate(['/tournaments', table.tournamentId, 'play']);
      return;
    }
    this.router.navigate(['/game'], { queryParams: { tableId: table.id } });
  }

  gameOf(table: MyTable): string {
    return table.tournamentId ? "Texas Hold'em · Tournament" : "Texas Hold'em · Cash";
  }

  /** What is happening at the table, from the player's seat. */
  statusOf(table: MyTable): string {
    if (table.yourTurn) return 'Your turn';
    if (table.away) return 'Sitting out';
    if (table.status === 'RUNNING') return 'In play';
    return table.seatedPlayers < 2 ? 'Waiting for players' : 'Waiting';
  }

  trackById(_index: number, table: MyTable): string {
    return table.id;
  }

  private messageFor(failure: unknown): string {
    const err = failure as { status?: number; error?: { message?: string } };
    if (err?.status === 401 || err?.status === 403) {
      this.needsSignIn.set(true);
      return 'Sign in to see your tables.';
    }
    return err?.error?.message ?? 'Your tables could not be loaded. Trying again shortly.';
  }
}
