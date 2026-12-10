import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { CashPlayerRow } from '../../model/admin-cash';
import { AdminCashService } from '../../services/admin-cash.service';
import { chips, messageOf } from '../admin-format';
import { ADMIN_PAGE_STYLES } from '../admin-page.styles';

/**
 * Players who have sat at cash tables, latest activity first. Money figures are chips (one chip
 * is one birr) from finished real-money stays; "at tables" is what they hold at real-money
 * tables now.
 */
@Component({
  selector: 'app-admin-cash-players',
  standalone: true,
  imports: [DatePipe, FormsModule, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div data-cy="admin-cash-players">
      <header class="page-head">
        <div>
          <h1>Players</h1>
          <p class="muted small">Cash-game players, latest activity first. Chips; one chip is one birr.</p>
        </div>
        <form class="toolbar" (ngSubmit)="load()">
          <label class="field"><span class="field-label">Name or user id</span>
            <input class="form-control" name="q" [ngModel]="query()" (ngModelChange)="query.set($event)"
              data-cy="admin-players-search" /></label>
          <button type="submit" class="btn btn-secondary">Search</button>
        </form>
      </header>

      @if (error()) {
        <div class="banner danger" role="alert">{{ error() }}</div>
      }

      <section class="panel">
        <div class="rows" role="table" aria-label="Players">
          <div class="row head" role="row">
            <span>Player</span><span class="num">At tables</span><span class="num">Sessions</span><span class="num">Bought in</span>
            <span class="num">Cashed out</span><span class="num">Net</span><span class="num">Hands</span><span class="num">Rake</span><span>Last played</span>
          </div>
          @for (p of players(); track p.userId) {
            <a class="row" role="row" [routerLink]="['/admin/cash/players', p.userId]" data-cy="admin-player-row">
              <span class="name">{{ p.username }}
                @if (p.cashBlockedUntil) { <span class="status" data-status="PENDING">Restricted</span> }
                @if (!p.active) { <span class="status">Account off</span> }</span>
              <span class="num numeric">{{ p.tablesNow ? chips(p.atTables) + ' · ' + p.tablesNow + (p.tablesNow === 1 ? ' table' : ' tables') : '—' }}</span>
              <span class="num numeric">{{ p.sessions }}</span>
              <span class="num numeric">{{ chips(p.realBoughtIn) }}</span>
              <span class="num numeric">{{ chips(p.realCashedOut) }}</span>
              <span class="num numeric" [class.up]="p.net > 0" [class.down]="p.net < 0">{{ p.net > 0 ? '+' : '' }}{{ chips(p.net) }}</span>
              <span class="num numeric">{{ chips(p.hands) }}</span>
              <span class="num numeric">{{ chips(p.rakeAttributed) }}</span>
              <span class="muted small">{{ p.lastPlayedAt ? (p.lastPlayedAt | date: 'd MMM y, HH:mm') : '—' }}</span>
            </a>
          } @empty {
            <p class="muted small">{{ loading() ? 'Loading…' : 'No players found.' }}</p>
          }
        </div>
      </section>
    </div>
  `,
  styles: [ADMIN_PAGE_STYLES, `
    .row { grid-template-columns: minmax(0, 1.4fr) 7.5rem 4.5rem 6rem 6rem 6rem 4.5rem 5rem 8.5rem; }
    @media (width <= 1100px) { .row { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } .row.head { display: none; } }
  `],
})
export class AdminCashPlayersComponent implements OnInit {
  private readonly api = inject(AdminCashService);

  readonly players = signal<CashPlayerRow[]>([]);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly query = signal('');
  readonly chips = chips;

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.error.set(null);
    this.api.players(this.query(), 100).subscribe({
      next: players => {
        this.players.set(players);
        this.loading.set(false);
      },
      error: err => {
        this.loading.set(false);
        this.error.set(messageOf(err, 'The players could not be loaded.'));
      },
    });
  }
}
