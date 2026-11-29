import { ChangeDetectionStrategy, Component, input } from '@angular/core';

export type TableMenuIconName =
  'stand-up' | 'leave' | 'add-money' | 'replay' | 'table-settings' | 'settings' | 'lobby' | 'chevron' | 'back';

/**
 * The table menu's own icons, drawn for it: solid shapes in the icon colour, with the
 * details cut out in the drawer's colour (`--menu-cut`). One 24-unit square each, sized by
 * the host.
 */
@Component({
  selector: 'app-table-menu-icon',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { 'aria-hidden': 'true' },
  template: `
    <svg viewBox="0 0 24 24" focusable="false">
      @switch (name()) {
        @case ('stand-up') {
          <!-- A disc with an arrow rising out of it. -->
          <path fill="currentColor" fill-rule="evenodd"
            d="M12 1.6a10.4 10.4 0 1 0 0 20.8a10.4 10.4 0 1 0 0-20.8Z M12 5.4l5.1 5.5h-3.6v6.9h-3v-6.9H6.9Z" />
        }
        @case ('leave') {
          <!-- A door, open, with the way out pointing from it. -->
          <path fill="currentColor" d="M3 2.6h11v5.2h-2.6V5.2H5.6v13.6h5.8v-2.6H14v5.2H3Z" />
          <path fill="currentColor" d="M3 2.6l8.4 2.6v15.6L3 21.4Z" />
          <path fill="currentColor" d="M12.4 10.7h6.3V7.6l4.4 4.4-4.4 4.4v-3.1h-6.3Z" />
        }
        @case ('add-money') {
          <!-- A chip, edge-marked, with a plus on it. -->
          <circle cx="12" cy="12" r="9.6" fill="none" stroke="currentColor" stroke-width="3.2" stroke-dasharray="4.5 2.03" />
          <circle cx="12" cy="12" r="5.6" fill="none" stroke="currentColor" stroke-width="1.9" />
          <path d="M12 9v6M9 12h6" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" />
        }
        @case ('replay') {
          <!-- A disc with a turning-back arrow cut into it. -->
          <circle cx="12" cy="12" r="10.4" fill="currentColor" />
          <path d="M16.3 8.6A5.4 5.4 0 1 0 16.4 15.3" fill="none" stroke="var(--menu-cut)" stroke-width="2.3" stroke-linecap="round" />
          <path d="M17.8 5.6v4.6h-4.6Z" fill="var(--menu-cut)" />
        }
        @case ('table-settings') {
          <!-- The table from above: the rail round the felt. -->
          <rect x="1.6" y="5" width="20.8" height="14" rx="7" fill="none" stroke="currentColor" stroke-width="2.2" />
          <rect x="6.2" y="9.4" width="11.6" height="5.2" rx="2.6" fill="currentColor" />
        }
        @case ('settings') {
          <!-- A gear: eight teeth round a ring. -->
          <g fill="currentColor">
            @for (angle of teeth; track angle) {
              <rect x="10.2" y="0.8" width="3.6" height="5" rx="1" [attr.transform]="'rotate(' + angle + ' 12 12)'" />
            }
            <circle cx="12" cy="12" r="7.6" />
          </g>
          <circle cx="12" cy="12" r="3.2" fill="var(--menu-cut)" />
        }
        @case ('lobby') {
          <!-- A house, its door left open. -->
          <path fill="currentColor" d="M12 2.4 1.6 11.6h2.9v9.8h5.9v-6.2h3.2v6.2h5.9v-9.8h2.9Z" />
        }
        @case ('chevron') {
          <path d="M8.6 3.6l8.4 8.4-8.4 8.4" fill="none" stroke="currentColor" stroke-width="2.1"
            stroke-linecap="round" stroke-linejoin="round" />
        }
        @case ('back') {
          <!-- An arrow pointing back: a short head on a long shaft, as wide as the square. -->
          <path d="M7.5 6.9 2.4 12l5.1 5.1M2.4 12h21.2" fill="none" stroke="currentColor" stroke-width="3.1"
            stroke-linejoin="miter" />
        }
      }
    </svg>
  `,
  styles: [`
    :host { display: inline-flex; flex: none; }
    svg { display: block; width: 100%; height: 100%; overflow: visible; }
  `],
})
export class TableMenuIconComponent {
  readonly name = input.required<TableMenuIconName>();
  readonly teeth = [0, 45, 90, 135, 180, 225, 270, 315];
}
