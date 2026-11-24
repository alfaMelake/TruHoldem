import { ChangeDetectionStrategy, Component, computed, effect, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { Router, RouterModule } from '@angular/router';
import { Observable, catchError, of, switchMap, timer } from 'rxjs';

import { TournamentSummary, isInProgress } from '../model/tournament';
import { AuthService } from '../services/auth.service';
import { ScreenService } from '../services/screen.service';
import { TableService, TableSummary } from '../services/table.service';
import { TournamentService } from '../services/tournament.service';
import { count } from '../shared/count';
import { cardImageSrc } from '../shared/playing-card/playing-card.component';

/** How often the figures on the boxes are brought up to date. */
const REFRESH_MS = 15_000;

/**
 * The lobby on a phone: the kinds of game there are, a box each, and what is going on in
 * them. Wider screens have the same choice as tabs over the tables.
 */
@Component({
  selector: 'app-game-types',
  standalone: true,
  imports: [RouterModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './game-types.component.html',
  styleUrls: ['./game-types.component.scss'],
})
export class GameTypesComponent {
  private readonly auth = inject(AuthService);
  private readonly tableService = inject(TableService);
  private readonly tournamentService = inject(TournamentService);

  private readonly tables = this.follow<TableSummary>(() => this.tableService.listTables());
  private readonly tournaments = this.follow<TournamentSummary>(() => this.tournamentService.list('all'));

  /** What is going on at the cash tables, a few words each. Nothing until it is known. */
  readonly holdemFacts = computed(() => {
    const tables = this.tables();
    if (!tables) return [];
    const players = tables.reduce((sum, table) => sum + table.seatedPlayers, 0);
    const blinds = tables.map(table => table.bigBlind);
    const facts = [count(tables.length, 'table', 'tables'), count(players, 'player', 'players')];
    if (tables.length > 0) {
      const [low, high] = [Math.min(...blinds), Math.max(...blinds)]
        .map(bigBlind => tables.find(table => table.bigBlind === bigBlind)!)
        .map(table => `${table.smallBlind}/${table.bigBlind}`);
      facts.push(low === high ? low : `${low} – ${high}`);
    }
    return facts;
  });

  /** The same for the tournaments. */
  readonly tournamentFacts = computed(() => {
    const tournaments = this.tournaments();
    if (!tournaments) return [];
    const open = tournaments.filter(t => t.status === 'REGISTERING' || t.lateRegistrationOpen).length;
    const running = tournaments.filter(t => isInProgress(t.status)).length;
    return [`${open} open`, `${running} in progress`];
  });

  /** Two good hole cards, from the deck the tables deal. */
  protected readonly holeCards = [
    { src: cardImageSrc({ suit: 'SPADES', value: 'ACE' }) },
    { src: cardImageSrc({ suit: 'HEARTS', value: 'KING' }) },
  ];

  constructor() {
    const screen = inject(ScreenService);
    const router = inject(Router);
    // The window has been made wider than a phone, where the lobby is the tables.
    effect(() => {
      if (!screen.phone()) {
        router.navigate(['/tables'], { replaceUrl: true });
      }
    });
  }

  /** A list kept up to date while the page is open; null until it is first known. */
  private follow<T>(load: () => Observable<T[]>) {
    // Both lists are for accounts. Nobody signed in is told nothing, rather than that
    // they may not know.
    const loads = this.auth.isAuthenticated()
      ? timer(0, REFRESH_MS).pipe(switchMap(() => load().pipe(catchError(() => of(null)))))
      : of(null);
    return toSignal<T[] | null>(loads, { initialValue: null });
  }
}
