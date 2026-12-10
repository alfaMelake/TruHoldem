import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';

import { isAdminPreview, stopAdminPreview } from '../dev/admin-preview/admin-preview-mode';

import { IconComponent, IconName } from '../shared/icon/icon.component';

/** One section of the administration area. */
interface AdminSection {
  path: string;
  label: string;
  icon: IconName;
  /** Active only on this very path, not the sections beneath it. */
  exact?: boolean;
}

interface AdminSectionGroup {
  label: string;
  sections: AdminSection[];
}

/**
 * The administration area: a navigation rail and the section on show.
 *
 * Administrators only. The route is guarded here, and every call the sections make is
 * checked again by the server, which refuses anyone without the ADMIN role whatever this
 * client shows. Sections are listed in {@link SECTION_GROUPS}.
 */
export const SECTION_GROUPS: AdminSectionGroup[] = [
  {
    label: 'Cash games',
    sections: [
      { path: 'cash', label: 'Overview', icon: 'chart', exact: true },
      { path: 'cash/tables', label: 'Tables', icon: 'table' },
      { path: 'cash/live', label: 'Live', icon: 'eye' },
      { path: 'cash/players', label: 'Players', icon: 'user' },
      { path: 'cash/revenue', label: 'Revenue and rake', icon: 'chip-stack' },
      { path: 'cash/reports', label: 'Reports', icon: 'clock' },
      { path: 'cash/activity', label: 'Activity', icon: 'chip' },
      { path: 'hands', label: 'Hands', icon: 'cards' },
    ],
  },
  {
    label: 'Wallet',
    sections: [
      { path: 'wallet/deposits', label: 'Deposits', icon: 'wallet' },
      { path: 'wallet/withdrawals', label: 'Withdrawals', icon: 'send' },
      { path: 'wallet/players', label: 'Player wallets', icon: 'user-solid' },
      { path: 'wallet/reconciliation', label: 'Reconciliation', icon: 'check' },
    ],
  },
  { label: 'Tournaments', sections: [{ path: 'tournaments', label: 'Tournaments', icon: 'tournament' }] },
  {
    label: 'System',
    sections: [
      { path: 'settings', label: 'Settings', icon: 'settings' },
      { path: 'audit', label: 'Audit log', icon: 'history' },
    ],
  },
];

/** Every section, in the order the rail shows them. */
export const SECTIONS: AdminSection[] = SECTION_GROUPS.flatMap(g => g.sections);

@Component({
  selector: 'app-admin-layout',
  standalone: true,
  imports: [RouterOutlet, RouterLink, RouterLinkActive, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="admin" data-cy="admin-layout">
      <nav class="admin-nav" aria-label="Administration">
        <span class="admin-title">Admin</span>
        @for (group of groups; track group.label) {
          <span class="admin-group">{{ group.label }}</span>
          @for (section of group.sections; track section.path) {
            <a class="admin-link" [routerLink]="section.path" routerLinkActive="is-active"
              [routerLinkActiveOptions]="{ exact: section.exact ?? false }"
              [attr.data-cy]="'admin-nav-' + section.path.replace('/', '-')">
              <app-icon [name]="section.icon" [size]="16" />
              {{ section.label }}
            </a>
          }
        }
      </nav>
      <main class="admin-main">
        @if (preview) {
          <div class="preview-banner" role="status" data-cy="admin-preview-banner">
            <span><strong>Preview</strong> · sample data held in this tab; nothing reaches the server. Reload to start over.</span>
            <button type="button" class="btn btn-ghost btn-sm" (click)="exitPreview()" data-cy="admin-preview-exit">Exit preview</button>
          </div>
        }
        <router-outlet />
      </main>
    </div>
  `,
  styles: [`
    .admin { display: grid; grid-template-columns: 200px minmax(0, 1fr); min-height: 100%; max-width: 1440px; margin: 0 auto; }
    .admin-nav { display: flex; flex-direction: column; gap: 2px; padding: var(--space-5) var(--space-3);
      border-right: 1px solid var(--border-subtle); }
    .admin-title { padding: 0 var(--space-3) var(--space-3); color: var(--text-muted); font-size: var(--text-2xs);
      text-transform: uppercase; letter-spacing: 0.08em; }
    .admin-group { padding: var(--space-3) var(--space-3) var(--space-1); color: var(--text-faint); font-size: var(--text-2xs);
      font-weight: var(--weight-semibold); }
    .admin-link { display: flex; align-items: center; gap: var(--space-2); padding: var(--space-2) var(--space-3);
      border-radius: var(--radius-sm); color: var(--text-secondary); font-size: var(--text-sm); text-decoration: none; }
    .admin-link:hover { background: var(--fill-subtle); color: var(--text-primary); }
    .admin-link.is-active { background: var(--accent-dim); color: var(--text-primary); }
    .admin-main { min-width: 0; padding: var(--space-5) var(--space-5) var(--space-10); }
    .preview-banner { display: flex; align-items: center; justify-content: space-between; gap: var(--space-3); flex-wrap: wrap;
      margin-bottom: var(--space-4); padding: var(--space-2) var(--space-3); border: 1px dashed var(--border-muted);
      border-radius: var(--radius-md); color: var(--text-secondary); font-size: var(--text-sm); }

    @media (width <= 760px) {
      .admin { grid-template-columns: minmax(0, 1fr); }
      .admin-nav { flex-direction: row; flex-wrap: wrap; align-items: center; padding: var(--space-3) var(--space-4);
        border-right: 0; border-bottom: 1px solid var(--border-subtle); }
      .admin-title { padding: 0 var(--space-2) 0 0; }
      .admin-group { flex-basis: 100%; padding: var(--space-2) var(--space-1) 0; }
      .admin-main { padding: var(--space-4) var(--space-4) var(--space-8); }
    }
  `],
})
export class AdminLayoutComponent {
  private readonly router = inject(Router);

  readonly groups = SECTION_GROUPS;
  /** Opened at /dev/admin: the real pages with sample data (development builds only). */
  readonly preview = isAdminPreview();

  exitPreview(): void {
    stopAdminPreview();
    this.router.navigate(['/']);
  }
}
