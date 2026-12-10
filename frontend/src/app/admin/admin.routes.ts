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
      {
        path: 'settings',
        loadComponent: () => import('./admin-settings.component').then(m => m.AdminSettingsComponent),
        title: 'Admin · Settings - TruHoldem',
      },
      // ------------------------------------------------------------------ cash games --
      {
        path: 'cash',
        pathMatch: 'full',
        loadComponent: () => import('./cash/admin-cash-overview.component').then(m => m.AdminCashOverviewComponent),
        title: 'Admin · Cash games - TruHoldem',
      },
      {
        path: 'cash/tables',
        loadComponent: () => import('./cash/admin-cash-tables.component').then(m => m.AdminCashTablesComponent),
        title: 'Admin · Tables - TruHoldem',
      },
      {
        path: 'cash/live',
        loadComponent: () => import('./cash/admin-cash-live.component').then(m => m.AdminCashLiveComponent),
        title: 'Admin · Live - TruHoldem',
      },
      {
        path: 'cash/players',
        loadComponent: () => import('./cash/admin-cash-players.component').then(m => m.AdminCashPlayersComponent),
        title: 'Admin · Players - TruHoldem',
      },
      {
        path: 'cash/players/:id',
        loadComponent: () => import('./cash/admin-cash-player.component').then(m => m.AdminCashPlayerComponent),
        title: 'Admin · Player - TruHoldem',
      },
      {
        path: 'cash/revenue',
        loadComponent: () => import('./cash/admin-cash-revenue.component').then(m => m.AdminCashRevenueComponent),
        title: 'Admin · Revenue and rake - TruHoldem',
      },
      {
        path: 'cash/reports',
        loadComponent: () => import('./cash/admin-cash-reports.component').then(m => m.AdminCashReportsComponent),
        title: 'Admin · Reports - TruHoldem',
      },
      {
        path: 'cash/activity',
        loadComponent: () => import('./cash/admin-ledger.component').then(m => m.AdminLedgerComponent),
        title: 'Admin · Activity - TruHoldem',
      },
      // ---------------------------------------------------------------------- wallet --
      {
        path: 'wallet/deposits',
        loadComponent: () => import('./wallet/admin-deposits.component').then(m => m.AdminDepositsComponent),
        title: 'Admin · Deposits - TruHoldem',
      },
      {
        path: 'wallet/deposits/:id',
        loadComponent: () => import('./wallet/admin-deposit-detail.component').then(m => m.AdminDepositDetailComponent),
        title: 'Admin · Deposit - TruHoldem',
      },
      {
        path: 'wallet/withdrawals',
        loadComponent: () => import('./wallet/admin-withdrawals.component').then(m => m.AdminWithdrawalsComponent),
        title: 'Admin · Withdrawals - TruHoldem',
      },
      {
        path: 'wallet/withdrawals/:id',
        loadComponent: () => import('./wallet/admin-withdrawal-detail.component').then(m => m.AdminWithdrawalDetailComponent),
        title: 'Admin · Withdrawal - TruHoldem',
      },
      {
        path: 'wallet/players',
        loadComponent: () => import('./wallet/admin-player-wallets.component').then(m => m.AdminPlayerWalletsComponent),
        title: 'Admin · Player wallets - TruHoldem',
      },
      {
        path: 'wallet/players/:id',
        loadComponent: () => import('./wallet/admin-player-wallet.component').then(m => m.AdminPlayerWalletComponent),
        title: 'Admin · Player wallet - TruHoldem',
      },
      {
        path: 'wallet/reconciliation',
        loadComponent: () => import('./wallet/admin-reconciliation.component').then(m => m.AdminReconciliationComponent),
        title: 'Admin · Reconciliation - TruHoldem',
      },
    ],
  },
];
