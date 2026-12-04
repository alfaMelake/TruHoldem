import { Routes } from '@angular/router';

/**
 * The administration area. The whole tree sits behind `adminGuard` (see app.routes.ts); the
 * server checks the ADMIN role again on every call, so the guard only keeps the pages from
 * people who could not use them.
 */
export const ADMIN_ROUTES: Routes = [
  {
    path: '',
    loadComponent: () => import('./admin-layout.component').then(m => m.AdminLayoutComponent),
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'tournaments' },
      {
        path: 'tournaments',
        loadComponent: () => import('./admin-tournaments.component').then(m => m.AdminTournamentsComponent),
        title: 'Admin · Tournaments - TruHoldem',
      },
      {
        path: 'tournaments/new',
        loadComponent: () => import('./admin-tournament-editor.component').then(m => m.AdminTournamentEditorComponent),
        title: 'Admin · New tournament - TruHoldem',
      },
      {
        path: 'tournaments/:id',
        loadComponent: () => import('./admin-tournament-detail.component').then(m => m.AdminTournamentDetailComponent),
        title: 'Admin · Tournament - TruHoldem',
      },
      {
        path: 'tournaments/:id/edit',
        loadComponent: () => import('./admin-tournament-editor.component').then(m => m.AdminTournamentEditorComponent),
        title: 'Admin · Edit tournament - TruHoldem',
      },
      {
        path: 'hands',
        loadComponent: () => import('./admin-settlements.component').then(m => m.AdminSettlementsComponent),
        title: 'Admin · Hands - TruHoldem',
      },
      {
        path: 'hands/:id',
        loadComponent: () => import('./admin-settlement-detail.component').then(m => m.AdminSettlementDetailComponent),
        title: 'Admin · Hand - TruHoldem',
      },
      {
        path: 'audit',
        loadComponent: () => import('./admin-audit.component').then(m => m.AdminAuditComponent),
        title: 'Admin · Audit log - TruHoldem',
      },
    ],
  },
];
