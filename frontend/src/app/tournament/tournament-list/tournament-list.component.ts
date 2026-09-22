import { 
  Component, 
  inject, 
  OnInit, 
  OnDestroy, 
  ChangeDetectionStrategy,
  computed 
} from '@angular/core';
import { CommonModule } from '@angular/common';
import { IconComponent } from '../../shared/icon/icon.component';
import { Router } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { Subject, takeUntil, interval } from 'rxjs';

import { TournamentStore } from '../../store/tournament.store';
import { TournamentCardComponent } from '../tournament-card/tournament-card.component';
import { TournamentListItem } from '../../model/tournament';

@Component({
  selector: 'app-tournament-list',
  standalone: true,
  imports: [CommonModule, TournamentCardComponent, IconComponent],
  providers: [TournamentStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="tournament-list-container" data-cy="tournament-list">
      <header class="list-header">
        <h1 data-cy="list-title">Tournaments</h1>
        <p class="subtitle">Join a tournament and compete for prizes</p>
      </header>

      @if (isLoading()) {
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

      @if (!isLoading() && !error()) {
        <!-- Open Tournaments -->
        <section class="tournament-section" data-cy="open-tournaments-section">
          <h2 class="section-title">
            <app-icon name="tournament" [size]="18" />
            Open for Registration
            <span class="count">({{ openTournaments().length }})</span>
          </h2>
          
          @if (openTournaments().length === 0) {
            <div class="empty-state">
              <p>No tournaments open for registration right now.</p>
            </div>
          } @else {
            <div class="tournament-grid">
              @for (tournament of openTournaments(); track tournament.id) {
                <app-tournament-card
                  [tournament]="tournament"
                  (register)="onRegister($event)"
                  (viewDetails)="onViewDetails($event)"
                  data-cy="tournament-card"
                />
              }
            </div>
          }
        </section>

        <!-- Running Tournaments -->
        <section class="tournament-section" data-cy="running-tournaments-section">
          <h2 class="section-title">
            <app-icon name="play" [size]="18" />
            In Progress
            <span class="count">({{ runningTournaments().length }})</span>
          </h2>
          
          @if (runningTournaments().length === 0) {
            <div class="empty-state">
              <p>No tournaments currently running.</p>
            </div>
          } @else {
            <div class="tournament-grid">
              @for (tournament of runningTournaments(); track tournament.id) {
                <app-tournament-card
                  [tournament]="tournament"
                  [showJoin]="false"
                  (viewDetails)="onViewDetails($event)"
                  data-cy="tournament-card-running"
                />
              }
            </div>
          }
        </section>
      }

      <div class="refresh-info">
        <button class="btn-refresh" (click)="refresh()" data-cy="refresh-btn">
          Refresh
        </button>
        <span class="auto-refresh-note">Auto-refreshes every 30s</span>
      </div>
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

    .list-header { margin-bottom: var(--space-5); }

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
  private readonly destroy$ = new Subject<void>();

  
  private readonly vm = toSignal(this.store.tournamentListVm$, {
    initialValue: {
      tournaments: [],
      openTournaments: [],
      runningTournaments: [],
      isLoading: true,
      error: null
    }
  });

  
  readonly tournaments = computed(() => this.vm().tournaments);
  readonly openTournaments = computed(() => this.vm().openTournaments);
  readonly runningTournaments = computed(() => this.vm().runningTournaments);
  readonly isLoading = computed(() => this.vm().isLoading);
  readonly error = computed(() => this.vm().error);

  ngOnInit(): void {
    this.store.loadTournaments();
    this.setupAutoRefresh();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  private setupAutoRefresh(): void {
    
    interval(30000).pipe(
      takeUntil(this.destroy$)
    ).subscribe(() => {
      this.store.loadTournaments();
    });
  }

  refresh(): void {
    this.store.loadTournaments();
  }

  onRegister(tournament: TournamentListItem): void {
    this.router.navigate(['/tournament', tournament.id]);
  }

  onViewDetails(tournament: TournamentListItem): void {
    this.router.navigate(['/tournament', tournament.id]);
  }

  trackByTournamentId(index: number, tournament: TournamentListItem): string {
    return tournament.id;
  }
}
