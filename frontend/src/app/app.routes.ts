import { inject } from '@angular/core';
import { Router, Routes } from '@angular/router';
import { gameGuard, replayGuard } from './guards/game.guard';
import { adminGuard, authGuard } from './guards/auth.guard';
import { startAdminPreview } from './dev/admin-preview/admin-preview-mode';
import { lobbyGuard } from './guards/lobby.guard';
import { environment } from '../environments/environment';

export const routes: Routes = [
  {
    path: '',
    loadComponent: () =>
      import('./home/home.component').then((m) => m.HomeComponent),
    title: "TruHoldem - Texas Hold'em Poker",
  },

  {
    // Every table the player has open, one tab each.
    path: 'game',
    loadComponent: () =>
      import('./game-table/multi-table/multi-table.component').then(
        (m) => m.MultiTableComponent
      ),
    canActivate: [gameGuard],
    title: 'Game Table - TruHoldem',
  },

  {
    // The way in: on a phone a choice of games, anywhere wider the tables themselves.
    path: 'lobby',
    loadComponent: () =>
      import('./lobby/game-types.component').then((m) => m.GameTypesComponent),
    canActivate: [lobbyGuard],
    title: 'Games - TruHoldem',
  },

  {
    // The poker room: every table real players are sitting at.
    path: 'tables',
    loadComponent: () =>
      import('./tables/tables.component').then((m) => m.TablesComponent),
    title: 'Poker Room - TruHoldem',
  },

  {
    // The tables the player is seated at, from the server's own seating.
    path: 'my-tables',
    loadComponent: () =>
      import('./my-tables/my-tables.component').then((m) => m.MyTablesComponent),
    canActivate: [authGuard],
    title: 'My Tables - TruHoldem',
  },

  {
    // The player's money: balances, deposit and withdrawal requests, history.
    path: 'wallet',
    loadComponent: () =>
      import('./wallet/wallet.component').then((m) => m.WalletComponent),
    canActivate: [authGuard],
    title: 'Wallet - TruHoldem',
  },

  {
    path: 'leaderboard',
    loadComponent: () =>
      import('./leaderboard/leaderboard.component').then(
        (m) => m.LeaderboardComponent
      ),
    title: 'Leaderboard - TruHoldem',
  },

  {
    path: 'tournaments',
    loadChildren: () =>
      import('./tournament/tournament.routes').then((m) => m.TOURNAMENT_ROUTES),
    title: 'Tournaments - TruHoldem',
  },
  {
    path: 'tournament',
    redirectTo: 'tournaments',
    pathMatch: 'full',
  },

  {
    path: 'settings',
    loadComponent: () =>
      import('./settings/settings.component').then((m) => m.SettingsComponent),
    title: 'Settings - TruHoldem',
  },

  {
    path: 'history',
    loadChildren: () =>
      import('./history/history.routes').then((m) => m.HISTORY_ROUTES),
    title: 'Hand History - TruHoldem',
  },

  {
    // Administrators only: guarded here, and every call is checked again by the server.
    path: 'admin',
    loadChildren: () => import('./admin/admin.routes').then((m) => m.ADMIN_ROUTES),
    canActivate: [adminGuard],
    title: 'Admin - TruHoldem',
  },

  {
    path: 'replay/:handId',
    loadComponent: () =>
      import('./hand-replay/hand-replay.component').then(
        (m) => m.HandReplayComponent
      ),
    canActivate: [replayGuard],
    title: 'Hand Replay - TruHoldem',
  },

  {
    path: 'auth',
    loadChildren: () => import('./auth/auth.routes').then((m) => m.AUTH_ROUTES),
  },

  {
    path: 'start',
    redirectTo: 'lobby',
    pathMatch: 'full',
  },
  {
    path: 'login',
    redirectTo: 'auth/login',
    pathMatch: 'full',
  },
  {
    path: 'register',
    redirectTo: 'auth/register',
    pathMatch: 'full',
  },
  // A bench for the table canvas: scripted hands, no server. Development builds only.
  ...(environment.production
    ? []
    : [
        // The admin dashboard with sample data and no server: turns the preview on for this
        // tab, then opens the real admin pages.
        {
          path: 'dev/admin',
          children: [],
          canActivate: [() => {
            startAdminPreview();
            return inject(Router).createUrlTree(['/admin/tournaments']);
          }],
        },
        // The tournament table page with made-up data, to look at and work on its design
        // without a server or a running tournament. Pick the state in its corner.
        { path: 'dev/tournament-table', redirectTo: 'dev/tournament-table/preview', pathMatch: 'full' as const },
        {
          path: 'dev/tournament-table/:id',
          loadComponent: () =>
            import('./dev/tournament-preview/tournament-preview.component').then((m) => m.TournamentPreviewComponent),
          title: 'Tournament Table Preview - TruHoldem',
        },
        {
          path: 'dev/table-bench',
          loadComponent: () =>
            import('./dev/table-bench/table-bench.component').then((m) => m.TableBenchComponent),
          title: 'Table Bench - TruHoldem',
        },
      ]),
  {
    path: '**',
    loadComponent: () =>
      import('./not-found/not-found.component').then(
        (m) => m.NotFoundComponent
      ),
    title: '404 - Page Not Found',
  },
  {
    path: 'analysis',
    loadChildren: () =>
      import('./analysis/analysis.routes').then((m) => m.ANALYSIS_ROUTES),
  },
];
