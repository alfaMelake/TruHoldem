import { Routes } from '@angular/router';
import { authGuard } from '../guards/auth.guard';

export const TOURNAMENT_ROUTES: Routes = [
  {
    path: '',
    loadComponent: () => import('./tournament-list/tournament-list.component')
      .then(m => m.TournamentListComponent),
    canActivate: [authGuard],
    title: 'Tournaments - TruHoldem'
  },
  {
    // Before ':id', which would otherwise take "history" for a tournament.
    path: 'history/me',
    loadComponent: () => import('./tournament-history/tournament-history.component')
      .then(m => m.TournamentHistoryComponent),
    canActivate: [authGuard],
    title: 'My Tournaments - TruHoldem'
  },
  {
    path: ':id',
    loadComponent: () => import('./tournament-lobby/tournament-lobby.component')
      .then(m => m.TournamentLobbyComponent),
    canActivate: [authGuard],
    title: 'Tournament Lobby - TruHoldem'
  },
  {
    // The tournament's own table page: not the cash table's.
    path: ':id/play',
    loadComponent: () => import('./tournament-table/tournament-table.component')
      .then(m => m.TournamentTableComponent),
    canActivate: [authGuard],
    title: 'Tournament Table - TruHoldem'
  }
];
