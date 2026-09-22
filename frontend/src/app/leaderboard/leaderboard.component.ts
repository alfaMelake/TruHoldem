import { Component, OnInit, OnDestroy, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { IconComponent } from '../shared/icon/icon.component';
import { Subject } from 'rxjs';
import { takeUntil } from 'rxjs/operators';
import { 
  StatisticsService, 
  PlayerStatistics, 
  LeaderboardData 
} from '../services/statistics.service';

type LeaderboardCategory = 'winnings' | 'handsWon' | 'winRate' | 'biggestPot' | 'winStreak' | 'mostActive';

@Component({
  selector: 'app-leaderboard',
  standalone: true,
  imports: [CommonModule, FormsModule, IconComponent],
  template: `
    <div class="leaderboard" data-cy="leaderboard-page">
      <div class="leaderboard-header" data-cy="leaderboard-header">
        <h2 data-cy="leaderboard-title">Leaderboard</h2>
        <div class="category-tabs" data-cy="category-tabs" role="tablist">
          <button 
            *ngFor="let cat of categories" 
            class="tab-btn"
            [class.active]="selectedCategory === cat.key"
            (click)="selectCategory(cat.key)"
            [attr.data-cy]="'tab-' + cat.key"
            role="tab"
            [attr.aria-selected]="selectedCategory === cat.key">
            {{ cat.label }}
          </button>
        </div>
      </div>

      <div class="leaderboard-content" *ngIf="!isLoading && currentList.length > 0" data-cy="leaderboard-content">
        <table class="leaderboard-table" data-cy="leaderboard-table" role="table">
          <thead>
            <tr>
              <th class="rank" data-cy="col-rank">#</th>
              <th class="player" data-cy="col-player">Player</th>
              <th class="stat" *ngFor="let col of getColumns()" [attr.data-cy]="'col-' + col.key">{{ col.label }}</th>
            </tr>
          </thead>
          <tbody data-cy="leaderboard-body">
            <tr 
              *ngFor="let player of currentList; let i = index"
              [class.highlight]="i < 3"
              [class.gold]="i === 0"
              [class.silver]="i === 1"
              [class.bronze]="i === 2"
              [attr.data-cy]="'leaderboard-row-' + i"
              data-cy="leaderboard-row">
              <td class="rank" data-cy="player-rank">
                <span class="rank-badge" *ngIf="i < 3" [class]="'rank-badge rank-' + (i + 1)" data-cy="rank-badge">{{ i + 1 }}</span>
                <span *ngIf="i >= 3">{{ i + 1 }}</span>
              </td>
              <td class="player" data-cy="player-cell">
                <div class="player-info">
                  <span class="player-name" data-cy="player-name">{{ player.playerName }}</span>
                  <span class="player-rank" data-cy="player-title">{{ statsService.getPlayerRank(player) }}</span>
                </div>
              </td>
              <td class="stat" *ngFor="let col of getColumns()" [attr.data-cy]="'stat-' + col.key" data-cy="stat-cell">
                {{ formatValue(player, col.key) }}
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <div class="loading" *ngIf="isLoading" data-cy="loading-state">
        <div class="spinner" data-cy="spinner"></div>
        <span>Loading leaderboard...</span>
      </div>

      <div class="empty-state" *ngIf="!isLoading && currentList.length === 0" data-cy="empty-state">
        <div class="empty-state-art"><app-icon name="chart" [size]="64" [strokeWidth]="1" /></div>
        <span data-cy="empty-message">No data available yet</span>
        <span class="empty-hint">Play some hands to appear on the leaderboard!</span>
      </div>

      <!-- Player Search -->
      <div class="player-search" data-cy="player-search-section">
        <h3>Find a Player</h3>
        <div class="search-box" data-cy="search-box">
          <input 
            type="text" 
            [(ngModel)]="searchQuery" 
            placeholder="Enter player name..."
            (keyup.enter)="searchPlayer()"
            data-cy="player-search-input"
            aria-label="Search for player">
          <button class="btn btn-primary" (click)="searchPlayer()" data-cy="player-search-btn">Search</button>
        </div>

        <div class="search-results" *ngIf="searchResults.length > 0" data-cy="search-results" role="listbox">
          <div
            *ngFor="let player of searchResults; let i = index"
            class="search-result-item"
            (click)="selectPlayer(player)"
            (keydown.enter)="selectPlayer(player)"
            [attr.data-cy]="'search-result-' + i"
            data-cy="search-result-item"
            role="option"
            [attr.aria-selected]="selectedPlayer?.playerName === player.playerName"
            tabindex="0">
            <span class="result-name" data-cy="result-name">{{ player.playerName }}</span>
            <span class="result-stats" data-cy="result-stats">
              {{ player.handsPlayed }} hands | {{ statsService.formatWinRate(player.winRate || 0) }} win rate
            </span>
          </div>
        </div>
      </div>

      <!-- Player Detail Modal -->
      <div class="modal-overlay" *ngIf="selectedPlayer" (click)="closePlayerDetail()" (keydown.escape)="closePlayerDetail()" data-cy="player-detail-overlay" role="dialog" aria-modal="true" tabindex="-1">
        <div class="modal-content" (click)="$event.stopPropagation()" (keydown.enter)="$event.stopPropagation()" data-cy="player-detail-modal" role="document" tabindex="0">
          <div class="modal-header" data-cy="modal-header">
            <h3 data-cy="player-detail-name">{{ selectedPlayer.playerName }}</h3>
            <button class="close-btn" (click)="closePlayerDetail()" data-cy="close-detail-btn" aria-label="Close">×</button>
          </div>
          <div class="modal-body" data-cy="modal-body">
            <div class="stat-grid" data-cy="stat-grid">
              <div class="stat-item" data-cy="stat-hands-played">
                <span class="stat-label">Hands Played</span>
                <span class="stat-value" data-cy="value-hands-played">{{ selectedPlayer.handsPlayed }}</span>
              </div>
              <div class="stat-item" data-cy="stat-hands-won">
                <span class="stat-label">Hands Won</span>
                <span class="stat-value" data-cy="value-hands-won">{{ selectedPlayer.handsWon }}</span>
              </div>
              <div class="stat-item" data-cy="stat-win-rate">
                <span class="stat-label">Win Rate</span>
                <span class="stat-value" data-cy="value-win-rate">{{ statsService.formatWinRate(selectedPlayer.winRate || 0) }}</span>
              </div>
              <div class="stat-item" data-cy="stat-net-profit">
                <span class="stat-label">Net Profit</span>
                <span class="stat-value" [class.positive]="(selectedPlayer.netProfit || 0) > 0" [class.negative]="(selectedPlayer.netProfit || 0) < 0" data-cy="value-net-profit">
                  {{ statsService.formatCurrency(selectedPlayer.netProfit || 0) }}
                </span>
              </div>
              <div class="stat-item" data-cy="stat-vpip">
                <span class="stat-label">VPIP</span>
                <span class="stat-value" data-cy="value-vpip">{{ (selectedPlayer.vpip || 0).toFixed(1) }}%</span>
              </div>
              <div class="stat-item" data-cy="stat-pfr">
                <span class="stat-label">PFR</span>
                <span class="stat-value" data-cy="value-pfr">{{ (selectedPlayer.pfr || 0).toFixed(1) }}%</span>
              </div>
              <div class="stat-item" data-cy="stat-aggression">
                <span class="stat-label">Aggression</span>
                <span class="stat-value" data-cy="value-aggression">{{ statsService.formatAggressionFactor(selectedPlayer.aggressionFactor || 0) }}</span>
              </div>
              <div class="stat-item" data-cy="stat-biggest-pot">
                <span class="stat-label">Biggest Pot</span>
                <span class="stat-value" data-cy="value-biggest-pot">{{ statsService.formatCurrency(selectedPlayer.biggestPotWon) }}</span>
              </div>
              <div class="stat-item" data-cy="stat-win-streak">
                <span class="stat-label">Longest Win Streak</span>
                <span class="stat-value" data-cy="value-win-streak">{{ selectedPlayer.longestWinStreak }}</span>
              </div>
              <div class="stat-item" data-cy="stat-play-style">
                <span class="stat-label">Play Style</span>
                <span class="stat-value" data-cy="value-play-style">{{ statsService.getPlayStyleDescription(selectedPlayer) }}</span>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  `,
  styles: [`
    :host { display: block; }

    .leaderboard {
      max-width: 1100px;
      margin: 0 auto;
      padding: var(--space-6) var(--space-5) var(--space-10);
    }

    .leaderboard-header { margin-bottom: var(--space-5); }

    .leaderboard-header h2 {
      margin-bottom: var(--space-4);
      font-size: var(--text-xl);
      font-weight: var(--weight-bold);
      letter-spacing: -0.02em;
    }

    /* Segmented control rather than a row of pills: the categories are one
       choice, and pills read as six separate buttons. */
    .category-tabs {
      display: flex;
      flex-wrap: wrap;
      gap: 3px;
      padding: 3px;
      background: var(--bg-secondary);
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-md);
    }

    .tab-btn {
      flex: 1;
      min-width: max-content;
      min-height: 32px;
      padding: var(--space-2) var(--space-3);
      background: transparent;
      border: 0;
      border-radius: var(--radius-sm);
      color: var(--text-secondary);
      font-size: var(--text-sm);
      font-weight: var(--weight-medium);
      white-space: nowrap;
      cursor: pointer;
      transition: background var(--duration-fast) var(--ease-out),
                  color var(--duration-fast) var(--ease-out);
    }

    .tab-btn:hover { color: var(--text-primary); }

    .tab-btn.active {
      background: var(--bg-raised);
      color: var(--accent);
    }

    .leaderboard-content {
      background: var(--bg-surface);
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-lg);
      overflow: hidden;
    }

    .leaderboard-table {
      width: 100%;
      border-collapse: collapse;
    }

    .leaderboard-table th {
      padding: var(--space-3) var(--space-4);
      background: var(--bg-inset);
      color: var(--text-muted);
      font-size: var(--text-2xs);
      font-weight: var(--weight-semibold);
      text-align: left;
      text-transform: uppercase;
      letter-spacing: 0.06em;
    }

    .leaderboard-table th.rank { width: 56px; text-align: center; }
    .leaderboard-table th.stat,
    .leaderboard-table td.stat { text-align: right; }

    .leaderboard-table td {
      padding: var(--space-3) var(--space-4);
      border-top: 1px solid var(--border-subtle);
      font-size: var(--text-base);
    }

    .leaderboard-table tbody tr {
      transition: background var(--duration-fast) var(--ease-out);
    }

    .leaderboard-table tbody tr:hover { background: var(--fill-subtle); }

    td.rank {
      color: var(--text-muted);
      font-family: var(--font-numeric);
      font-variant-numeric: tabular-nums;
      text-align: center;
    }

    /* Placings are rendered as a metal disc rather than an emoji medal, which
       renders differently on every platform and cannot be recoloured. */
    .rank-badge {
      display: inline-grid;
      place-items: center;
      width: 22px;
      height: 22px;
      border-radius: 50%;
      color: #17130a;
      font-size: var(--text-2xs);
      font-weight: var(--weight-bold);
    }

    .rank-badge.rank-1 { background: linear-gradient(145deg, #ffd76b, #d9a521); }
    .rank-badge.rank-2 { background: linear-gradient(145deg, #e3e7ee, #a8aeb9); }
    .rank-badge.rank-3 { background: linear-gradient(145deg, #e0a077, #b06f3f); }

    .player-info { display: flex; flex-direction: column; line-height: 1.3; }

    .player-name {
      color: var(--text-primary);
      font-weight: var(--weight-semibold);
    }

    .player-rank {
      color: var(--text-muted);
      font-size: var(--text-xs);
    }

    td.stat {
      color: var(--text-primary);
      font-family: var(--font-numeric);
      font-variant-numeric: tabular-nums;
      font-weight: var(--weight-semibold);
    }

    /* The leading value is the one the table is sorted by, so it carries the
       accent; the rest stay quiet. Counted from the row start (rank, player,
       then the statistics) because :first-of-type would match the rank cell. */
    td.stat:nth-child(3) { color: var(--accent); }

    .loading {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: var(--space-3);
      padding: var(--space-12);
      color: var(--text-muted);
    }

    .empty-state { padding: var(--space-12) var(--space-6); }
    .empty-hint { color: var(--text-muted); font-size: var(--text-sm); }

    .player-search {
      margin-top: var(--space-6);
      padding: var(--space-5);
      background: var(--bg-surface);
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-lg);
    }

    .player-search h3 {
      margin-bottom: var(--space-3);
      font-size: var(--text-base);
      font-weight: var(--weight-semibold);
    }

    .search-box { display: flex; gap: var(--space-2); }
    .search-box input { flex: 1; }

    .search-results {
      margin-top: var(--space-3);
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-md);
      overflow: hidden;
    }

    .search-result-item {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-3);
      padding: var(--space-3) var(--space-4);
      border-bottom: 1px solid var(--border-subtle);
      cursor: pointer;
      transition: background var(--duration-fast) var(--ease-out);
    }

    .search-result-item:last-child { border-bottom: 0; }
    .search-result-item:hover { background: var(--fill-subtle); }

    .result-name { font-weight: var(--weight-medium); }

    .result-stats {
      color: var(--text-muted);
      font-size: var(--text-xs);
    }

    .modal-overlay {
      position: fixed;
      inset: 0;
      z-index: var(--z-modal);
      display: flex;
      align-items: center;
      justify-content: center;
      padding: var(--space-4);
      background: rgb(4 6 12 / 72%);
      backdrop-filter: blur(4px);
    }

    .modal-content {
      width: 100%;
      max-width: 520px;
      max-height: calc(100vh - var(--space-8));
      overflow-y: auto;
      background: var(--bg-elevated);
      border: 1px solid var(--border-muted);
      border-radius: var(--radius-xl);
      box-shadow: var(--shadow-xl);
    }

    .modal-header {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-4);
      padding: var(--space-5) var(--space-5) var(--space-3);
    }

    .modal-header h3 {
      font-size: var(--text-lg);
      font-weight: var(--weight-semibold);
    }

    .close-btn {
      display: grid;
      place-items: center;
      width: 30px;
      height: 30px;
      min-height: 30px;
      padding: 0;
      background: transparent;
      border: 0;
      border-radius: var(--radius-sm);
      color: var(--text-muted);
      font-size: var(--text-lg);
      line-height: 1;
      cursor: pointer;
    }

    .close-btn:hover { background: var(--fill-muted); color: var(--text-primary); }

    .modal-body { padding: 0 var(--space-5) var(--space-5); }

    .stat-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
      gap: var(--space-3);
    }

    .stat-item {
      display: flex;
      flex-direction: column;
      gap: 2px;
      padding: var(--space-3);
      background: var(--bg-inset);
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-md);
    }

    .stat-label {
      color: var(--text-muted);
      font-size: var(--text-2xs);
      text-transform: uppercase;
      letter-spacing: 0.05em;
    }

    .stat-value {
      color: var(--text-primary);
      font-family: var(--font-numeric);
      font-variant-numeric: tabular-nums;
      font-size: var(--text-md);
      font-weight: var(--weight-semibold);
    }

    /* Money moving the player's way versus against them. The only place in the
       app where green and red carry meaning rather than decoration. */
    .stat-value.positive { color: var(--success); }
    .stat-value.negative { color: var(--danger); }

    @media (width <= 720px) {
      .leaderboard { padding: var(--space-4) var(--space-4) var(--space-8); }

      .category-tabs { overflow-x: auto; flex-wrap: nowrap; }

      .leaderboard-table th,
      .leaderboard-table td { padding: var(--space-2) var(--space-3); }

      /* Only the leading statistic survives; the rest would force a sideways
         scroll on a phone. */
      .leaderboard-table th.stat:not(:first-of-type),
      .leaderboard-table td.stat:not(:first-of-type) { display: none; }
    }
  `]
})
export class LeaderboardComponent implements OnInit, OnDestroy {
  statsService = inject(StatisticsService);
  private destroy$ = new Subject<void>();

  categories = [
    { key: 'winnings' as LeaderboardCategory, label: 'Winnings' },
    { key: 'handsWon' as LeaderboardCategory, label: 'Hands Won' },
    { key: 'winRate' as LeaderboardCategory, label: 'Win Rate' },
    { key: 'biggestPot' as LeaderboardCategory, label: 'Biggest Pot' },
    { key: 'winStreak' as LeaderboardCategory, label: 'Win Streak' },
    { key: 'mostActive' as LeaderboardCategory, label: 'Most Active' }
  ];

  selectedCategory: LeaderboardCategory = 'winnings';
  leaderboardData: LeaderboardData | null = null;
  currentList: PlayerStatistics[] = [];
  isLoading = true;

  
  searchQuery = '';
  searchResults: PlayerStatistics[] = [];
  selectedPlayer: PlayerStatistics | null = null;

  ngOnInit(): void {
    this.loadLeaderboard();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  loadLeaderboard(): void {
    this.isLoading = true;
    this.statsService.getLeaderboard().pipe(
      takeUntil(this.destroy$)
    ).subscribe({
      next: (data) => {
        this.leaderboardData = data;
        this.updateCurrentList();
        this.isLoading = false;
      },
      error: () => {
        this.isLoading = false;
      }
    });
  }

  selectCategory(category: LeaderboardCategory): void {
    this.selectedCategory = category;
    this.updateCurrentList();
  }

  private updateCurrentList(): void {
    if (!this.leaderboardData) {
      this.currentList = [];
      return;
    }

    switch (this.selectedCategory) {
      case 'winnings': this.currentList = this.leaderboardData.byWinnings ?? []; break;
      case 'handsWon': this.currentList = this.leaderboardData.byHandsWon ?? []; break;
      case 'winRate': this.currentList = this.leaderboardData.byWinRate ?? []; break;
      case 'biggestPot': this.currentList = this.leaderboardData.byBiggestPot ?? []; break;
      case 'winStreak': this.currentList = this.leaderboardData.byWinStreak ?? []; break;
      case 'mostActive': this.currentList = this.leaderboardData.mostActive ?? []; break;
    }
  }

  getColumns(): { key: string, label: string }[] {
    switch (this.selectedCategory) {
      case 'winnings': return [
        { key: 'totalWinnings', label: 'Winnings' },
        { key: 'handsPlayed', label: 'Hands' },
        { key: 'winRate', label: 'Win %' }
      ];
      case 'handsWon': return [
        { key: 'handsWon', label: 'Wins' },
        { key: 'handsPlayed', label: 'Played' },
        { key: 'winRate', label: 'Win %' }
      ];
      case 'winRate': return [
        { key: 'winRate', label: 'Win %' },
        { key: 'handsPlayed', label: 'Hands' },
        { key: 'handsWon', label: 'Wins' }
      ];
      case 'biggestPot': return [
        { key: 'biggestPotWon', label: 'Biggest Pot' },
        { key: 'totalWinnings', label: 'Total' },
        { key: 'handsPlayed', label: 'Hands' }
      ];
      case 'winStreak': return [
        { key: 'longestWinStreak', label: 'Best Streak' },
        { key: 'currentWinStreak', label: 'Current' },
        { key: 'handsWon', label: 'Wins' }
      ];
      case 'mostActive': return [
        { key: 'handsPlayed', label: 'Hands' },
        { key: 'totalSessions', label: 'Sessions' },
        { key: 'winRate', label: 'Win %' }
      ];
    }
  }

  formatValue(player: PlayerStatistics, key: string): string {
    const value = (player as unknown as Record<string, unknown>)[key];

    if (key === 'totalWinnings' || key === 'biggestPotWon') {
      return this.statsService.formatCurrency((value as number) || 0);
    }
    if (key === 'winRate') {
      return this.statsService.formatWinRate((value as number) || 0);
    }
    return String(value || 0);
  }

  searchPlayer(): void {
    if (!this.searchQuery.trim()) {
      this.searchResults = [];
      return;
    }

    this.statsService.searchPlayers(this.searchQuery).pipe(
      takeUntil(this.destroy$)
    ).subscribe(results => {
      this.searchResults = results;
    });
  }

  selectPlayer(player: PlayerStatistics): void {
    this.selectedPlayer = player;
  }

  closePlayerDetail(): void {
    this.selectedPlayer = null;
  }
}
