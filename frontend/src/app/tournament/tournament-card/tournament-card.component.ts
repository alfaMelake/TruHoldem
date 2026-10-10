import { Component, ChangeDetectionStrategy, computed, input, output } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';

import { TournamentSummary, isInProgress, statusLabel, typeLabel } from '../../model/tournament';

@Component({
  selector: 'app-tournament-card',
  standalone: true,
  imports: [DecimalPipe, DatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <article
      class="tournament-card"
      [class.registering]="canRegister()"
      [class.running]="inProgress()"
      [class.finished]="finished()"
      [attr.data-cy]="'tournament-card-' + tournament().id"
      [attr.aria-label]="'Tournament: ' + tournament().name"
    >
      <div class="status-badge" [class]="'status-badge ' + statusClass()" data-cy="status-badge">
        {{ statusText() }}
      </div>

      <header class="card-header">
        <h3 class="tournament-name">{{ tournament().name }}</h3>
        <span class="type-label">{{ typeText() }}</span>
      </header>

      <div class="info-grid">
        <div class="info-item">
          <span class="info-label">Buy-in</span>
          <span class="info-value buy-in numeric">{{ tournament().buyIn | number }}</span>
        </div>
        <div class="info-item">
          <span class="info-label">Stack</span>
          <span class="info-value numeric">{{ tournament().startingChips | number }}</span>
        </div>
        <div class="info-item">
          <span class="info-label">{{ inProgress() ? 'Players left' : 'Players' }}</span>
          <span class="info-value numeric" data-cy="player-count">
            @if (inProgress()) {
              {{ tournament().playersRemaining }}/{{ tournament().registeredPlayers }}
            } @else {
              {{ tournament().registeredPlayers }}/{{ tournament().maxPlayers }}
            }
          </span>
        </div>
        <div class="info-item">
          <span class="info-label">Prize pool</span>
          <span class="info-value prize numeric">{{ tournament().prizePool | number }}</span>
        </div>
      </div>

      @if (inProgress()) {
        <div class="blinds-info">
          <span class="level-badge">Level {{ tournament().currentLevel }}</span>
          <span class="blinds-value numeric">
            {{ tournament().smallBlind | number }}/{{ tournament().bigBlind | number }}
          </span>
        </div>
      } @else if (tournament().scheduledStartTime && tournament().status === 'REGISTERING') {
        <div class="blinds-info">
          <span class="muted">Starts</span>
          <span class="blinds-value">{{ tournament().scheduledStartTime | date:'EEE d MMM, HH:mm' }}</span>
        </div>
      } @else if (tournament().type === 'SIT_AND_GO' && tournament().status === 'REGISTERING') {
        <div class="blinds-info"><span class="muted">Starts when full</span></div>
      }

      <footer class="card-footer">
        @if (showJoin() && canRegister()) {
          <button type="button" class="btn btn-primary btn-sm" (click)="onRegister($event)" data-cy="register-btn">
            Register
          </button>
        }
        <button type="button" class="btn btn-secondary btn-sm" (click)="onViewDetails($event)" data-cy="details-btn">
          {{ inProgress() ? 'Watch' : 'Details' }}
        </button>
      </footer>

      @if (tournament().status === 'REGISTERING') {
        <div class="fill-bar" aria-hidden="true">
          <div class="fill-progress" [style.width.%]="fillPercentage()" [class.almost-full]="fillPercentage() >= 80"></div>
        </div>
      }
    </article>
  `,
  styles: [`
    .tournament-card {
      position: relative;
      overflow: hidden;
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      padding: var(--space-4);
      background: var(--bg-raised);
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-lg);
      transition: border-color var(--duration-fast) var(--ease-out), transform var(--duration-fast) var(--ease-out);
    }
    .tournament-card:hover { border-color: var(--border-accent); transform: translateY(-2px); }
    .tournament-card.finished { opacity: 0.7; }

    .status-badge {
      position: absolute;
      top: var(--space-3);
      right: var(--space-3);
      padding: 2px var(--space-2);
      border-radius: var(--radius-pill);
      font-size: var(--text-2xs);
      font-weight: var(--weight-semibold);
      text-transform: uppercase;
      background: var(--fill-muted);
      color: var(--text-secondary);
    }
    .status-badge.open { background: var(--success-dim); color: var(--success); }
    .status-badge.live { background: var(--info-dim); color: var(--info); }
    .status-badge.hot { background: var(--warning-dim); color: var(--warning); }

    .card-header { padding-right: 6.5rem; display: flex; flex-direction: column; gap: 2px; }
    .tournament-name { margin: 0; font-size: var(--text-md); font-weight: var(--weight-semibold); color: var(--text-primary); }
    .type-label { font-size: var(--text-xs); color: var(--text-muted); }

    .info-grid { display: grid; grid-template-columns: 1fr 1fr; gap: var(--space-2); }
    .info-item { display: flex; flex-direction: column; gap: 2px; }
    .info-label { font-size: var(--text-2xs); color: var(--text-muted); text-transform: uppercase; letter-spacing: 0.05em; }
    .info-value { font-size: var(--text-base); color: var(--text-primary); }
    .info-value.buy-in { color: var(--accent); }
    .info-value.prize { color: var(--success); font-weight: var(--weight-semibold); }

    .blinds-info {
      display: flex;
      align-items: center;
      gap: var(--space-2);
      padding: var(--space-2) var(--space-3);
      background: var(--bg-inset);
      border-radius: var(--radius-md);
      font-size: var(--text-sm);
    }
    .blinds-value { color: var(--text-primary); font-weight: var(--weight-semibold); }
    .level-badge { color: var(--info); font-size: var(--text-xs); }
    .muted { color: var(--text-muted); }

    .card-footer { display: flex; gap: var(--space-2); margin-top: auto; }
    .card-footer .btn { flex: 1; }

    .fill-bar { position: absolute; left: 0; right: 0; bottom: 0; height: 3px; background: var(--fill-subtle); }
    .fill-progress { height: 100%; background: var(--success); transition: width var(--duration-base) var(--ease-out); }
    .fill-progress.almost-full { background: var(--warning); }
  `]
})
export class TournamentCardComponent {
  readonly tournament = input.required<TournamentSummary>();
  readonly showJoin = input(true);

  readonly register = output<TournamentSummary>();
  readonly viewDetails = output<TournamentSummary>();

  readonly status = computed(() => this.tournament().status);
  readonly inProgress = computed(() => isInProgress(this.status()));
  readonly finished = computed(() => this.status() === 'COMPLETED' || this.status() === 'CANCELLED');
  readonly statusText = computed(() => statusLabel(this.status()));
  readonly typeText = computed(() => typeLabel(this.tournament().type));

  readonly statusClass = computed(() => {
    const status = this.status();
    if (status === 'REGISTERING' || status === 'LATE_REGISTRATION') return 'open';
    if (status === 'FINAL_TABLE' || status === 'HEADS_UP') return 'hot';
    if (this.inProgress()) return 'live';
    return '';
  });

  readonly fillPercentage = computed(() => {
    const t = this.tournament();
    return t.maxPlayers > 0 ? (t.registeredPlayers / t.maxPlayers) * 100 : 0;
  });

  readonly canRegister = computed(() => {
    const t = this.tournament();
    const open = t.status === 'REGISTERING' || t.lateRegistrationOpen;
    return open && t.registeredPlayers < t.maxPlayers;
  });

  onRegister(event: Event): void {
    event.stopPropagation();
    this.register.emit(this.tournament());
  }

  onViewDetails(event: Event): void {
    event.stopPropagation();
    this.viewDetails.emit(this.tournament());
  }
}
