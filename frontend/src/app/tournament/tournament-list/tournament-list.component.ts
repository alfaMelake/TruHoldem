import { Component, inject, OnInit, OnDestroy, ChangeDetectionStrategy, signal } from '@angular/core';
import { Location } from '@angular/common';
import { Router } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';

import { ScreenService } from '../../services/screen.service';
import { goUp } from '../../shared/page-bar/go-up';
import { PageBarComponent } from '../../shared/page-bar/page-bar.component';
import { IconComponent } from '../../shared/icon/icon.component';
import { TournamentStore } from '../../store/tournament.store';
import { TournamentCardComponent } from '../tournament-card/tournament-card.component';
import { TournamentCreateComponent } from '../tournament-create/tournament-create.component';
import { TournamentDetail, TournamentSummary } from '../../model/tournament';

/**
 * The tournament room: what is open for registration, what is being played, and what
 * has just finished -- kept current by the lobby feed -- plus the way to set one up.
 */
@Component({
  selector: 'app-tournament-list',
  standalone: true,
  imports: [TournamentCardComponent, TournamentCreateComponent, IconComponent, PageBarComponent],
  providers: [TournamentStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (phone()) {
      <app-page-bar heading="Tournaments" backLabel="Back to the games" (back)="backToGames()" />
    }
    <div class="tournament-list-container" data-cy="tournament-list">
      <header class="list-header">
        <div>
          @if (!phone()) {
            <h1 data-cy="list-title">Tournaments</h1>
          }
          <p class="subtitle">Sit &amp; Go's, freezeouts, rebuys and knockouts, played down to one winner.</p>
        </div>
        <button type="button" class="btn btn-primary" (click)="creating.set(true)" data-cy="create-tournament-btn">
          New tournament
        </button>
      </header>

      @if (isLoading() && tournaments().length === 0) {
        <div class="loading-state" data-cy="loading-indicator">
          <div class="spinner"></div>
          <p>Loading tournaments...</p>
        </div>
      }

      @if (error()) {
        <div class="error-state" role="alert" data-cy="error-message">
          <app-icon name="warning" [size]="22" />
          <p class="error-title">Tournaments are unavailable</p>
          <p class="error-body">
            The tournament list could not be loaded. Check your connection and try again.
          </p>
          <p class="error-detail">{{ error() }}</p>
          <button class="btn-secondary btn-sm" (click)="refresh()" data-cy="retry-btn">
            Try again
          </button>
        </div>
      }

      @if (!error() && (!isLoading() || tournaments().length > 0)) {
        <section class="tournament-section" data-cy="open-tournaments-section">
          <h2 class="section-title">
            <app-icon name="tournament" [size]="18" />
            Open for registration
            <span class="count">({{ open().length }})</span>
          </h2>
          @if (open().length === 0) {
            <div class="empty-state">
              <p>Nothing is taking registrations right now. Start one with New tournament.</p>
            </div>
          } @else {
            <div class="tournament-grid">
              @for (tournament of open(); track tournament.id) {
                <app-tournament-card [tournament]="tournament"
                  (register)="openTournament($event)" (viewDetails)="openTournament($event)"
                  data-cy="tournament-card" />
              }
            </div>
          }
        </section>

        <section class="tournament-section" data-cy="running-tournaments-section">
          <h2 class="section-title">
            <app-icon name="play" [size]="18" />
            In progress
            <span class="count">({{ running().length }})</span>
          </h2>
          @if (running().length === 0) {
            <div class="empty-state">
              <p>No tournaments are being played right now.</p>
            </div>
          } @else {
            <div class="tournament-grid">
              @for (tournament of running(); track tournament.id) {
                <app-tournament-card [tournament]="tournament" [showJoin]="false"
                  (viewDetails)="openTournament($event)" data-cy="tournament-card-running" />
              }
            </div>
          }
        </section>

        @if (finished().length > 0) {
          <section class="tournament-section" data-cy="finished-tournaments-section">
            <h2 class="section-title">
              <app-icon name="history" [size]="18" />
              Recently finished
              <span class="count">({{ finished().length }})</span>
            </h2>
            <div class="tournament-grid">
              @for (tournament of finished(); track tournament.id) {
                <app-tournament-card [tournament]="tournament" [showJoin]="false"
                  (viewDetails)="openTournament($event)" />
              }
            </div>
          </section>
        }
      }

      <div class="refresh-info">
        <button class="btn-refresh" (click)="refresh()" data-cy="refresh-btn">Refresh</button>
        <span class="auto-refresh-note">Updates live</span>
      </div>

      @if (creating()) {
        <app-tournament-create (created)="onCreated($event)" (closed)="creating.set(false)" />
      }
    </div>
  `,
  styles: [`
    :host { display: block; }

    /* No page-level background or min-height here: the shell already paints
       the app, and a second full-height gradient inside it produced a visible
       panel edge partway down every tournament screen. */
    .tournament-list-container {
      max-width: 1400px;
      margin: 0 auto;
      padding: var(--space-6) var(--space-5) var(--space-10);
    }

    .list-header {
      display: flex;
      align-items: flex-end;
      justify-content: space-between;
      gap: var(--space-4);
      flex-wrap: wrap;
      margin-bottom: var(--space-5);
    }

    .list-header h1 {
      margin: 0;
      font-size: var(--text-xl);
      font-weight: var(--weight-bold);
      letter-spacing: -0.02em;
      color: var(--text-primary);
    }

    .subtitle {
      margin-top: var(--space-1);
      color: var(--text-muted);
      font-size: var(--text-base);
    }

    .loading-state {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: var(--space-3);
      padding: var(--space-12);
      color: var(--text-muted);
    }

    .error-state {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: var(--space-2);
      max-width: 46ch;
      margin: var(--space-10) auto;
      padding: var(--space-6);
      background: var(--bg-surface);
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-lg);
      text-align: center;
    }

    .error-state app-icon { color: var(--warning); }

    .error-title {
      color: var(--text-primary);
      font-size: var(--text-md);
      font-weight: var(--weight-semibold);
    }

    .error-body { color: var(--text-muted); font-size: var(--text-base); }

    /* The server's own wording. Kept for diagnosis, demoted well below the
       sentence a player can actually act on. */
    .error-detail {
      max-width: 100%;
      overflow-wrap: anywhere;
      color: var(--text-faint);
      font-size: var(--text-2xs);
    }

    .error-state button { margin-top: var(--space-2); }

    .tournament-section { margin-bottom: var(--space-8); }

    .section-title {
      display: flex;
      align-items: center;
      gap: var(--space-2);
      margin-bottom: var(--space-4);
      color: var(--text-secondary);
      font-size: var(--text-base);
      font-weight: var(--weight-semibold);
      text-transform: uppercase;
      letter-spacing: 0.06em;
    }

    .section-title app-icon { color: var(--accent); }

    .section-title .count {
      color: var(--text-faint);
      font-family: var(--font-numeric);
      font-weight: var(--weight-normal);
      text-transform: none;
      letter-spacing: 0;
    }

    .empty-state {
      padding: var(--space-8);
      background: var(--bg-surface);
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-lg);
      color: var(--text-muted);
      text-align: center;
    }

    .tournament-grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(320px, 1fr));
      gap: var(--space-4);
    }

    .refresh-info {
      display: flex;
      align-items: center;
      justify-content: center;
      gap: var(--space-3);
      margin-top: var(--space-6);
    }

    .btn-refresh {
      min-height: 32px;
      padding: 0 var(--space-3);
      background: var(--bg-raised);
      border: 1px solid var(--border-muted);
      border-radius: var(--radius-md);
      color: var(--text-primary);
      font-size: var(--text-sm);
      font-weight: var(--weight-medium);
      cursor: pointer;
      transition: background var(--duration-fast) var(--ease-out);
    }

    .btn-refresh:hover { background: var(--fill-strong); }

    .auto-refresh-note {
      color: var(--text-faint);
      font-size: var(--text-xs);
    }

    @media (width <= 640px) {
      .tournament-list-container { padding: var(--space-4) var(--space-4) var(--space-8); }
      .tournament-grid { grid-template-columns: 1fr; }
    }
  `]
})

export class TournamentListComponent implements OnInit, OnDestroy {
  protected readonly store = inject(TournamentStore);
  private readonly router = inject(Router);
  private readonly location = inject(Location);

  /** A phone comes here from a choice of games, and has the way back to them. */
  readonly phone = inject(ScreenService).phone;

  readonly tournaments = toSignal(this.store.tournaments$, { initialValue: [] as TournamentSummary[] });
  readonly open = toSignal(this.store.openTournaments$, { initialValue: [] as TournamentSummary[] });
  readonly running = toSignal(this.store.runningTournaments$, { initialValue: [] as TournamentSummary[] });
  readonly finished = toSignal(this.store.finishedTournaments$, { initialValue: [] as TournamentSummary[] });
  readonly isLoading = toSignal(this.store.isLoading$, { initialValue: true });
  readonly error = toSignal(this.store.error$, { initialValue: null as string | null });

  readonly creating = signal(false);

  ngOnInit(): void {
    this.store.loadTournaments();
    this.store.followLobby();
  }

  ngOnDestroy(): void {
    this.store.stopFollowing();
  }

  backToGames(): void {
    goUp(this.router, this.location, '/lobby');
  }

  refresh(): void {
    this.store.clearError();
    this.store.loadTournaments();
  }

  openTournament(tournament: TournamentSummary): void {
    this.router.navigate(['/tournaments', tournament.id]);
  }

  onCreated(detail: TournamentDetail): void {
    this.creating.set(false);
    this.router.navigate(['/tournaments', detail.id]);
  }
}
