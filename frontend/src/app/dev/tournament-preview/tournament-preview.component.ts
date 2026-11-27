import { ChangeDetectionStrategy, Component, signal } from '@angular/core';

import { TournamentTableComponent } from '../../tournament/tournament-table/tournament-table.component';
import { PREVIEW_GAME_ID, PREVIEW_STATES, previewState } from './preview-data';

/**
 * The tournament table page with made-up data, for looking at and working on its design
 * without a server or a running tournament. It is the real page -- the same component the
 * tournament's players get -- fed by tournamentPreviewInterceptor. Development builds only.
 *
 * The switcher in the corner picks the state: your turn, a dead button, the bubble, the
 * final table, a break, a rebuy offer, out, over, watching... Each reloads the page.
 */
@Component({
  selector: 'app-tournament-preview',
  standalone: true,
  imports: [TournamentTableComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-tournament-table />

    <aside class="preview-switcher" [class.is-open]="open()" aria-label="Preview states">
      <button type="button" class="preview-toggle" (click)="open.set(!open())" [attr.aria-expanded]="open()"
        data-cy="preview-toggle">
        Preview · {{ currentLabel }}
      </button>
      @if (open()) {
        <nav class="preview-list">
          @for (s of states; track s.id) {
            <a [href]="hrefFor(s.id)" [class.is-current]="s.id === current" [attr.data-cy]="'preview-' + s.id">{{ s.label }}</a>
          }
        </nav>
      }
    </aside>
  `,
  styles: [`
    :host { position: relative; display: block; height: 100%; }
    .preview-switcher {
      position: fixed;
      left: 12px;
      bottom: 12px;
      z-index: 2000;
      display: flex;
      flex-direction: column-reverse;
      gap: 6px;
      max-width: calc(100vw - 24px);
      font-size: 12px;
    }
    .preview-toggle {
      align-self: flex-start;
      padding: 6px 12px;
      background: rgb(13 18 30 / 92%);
      border: 1px dashed #5b6b85;
      border-radius: 999px;
      color: #cfd8e6;
      cursor: pointer;
    }
    .preview-list {
      display: flex;
      flex-direction: column;
      padding: 6px;
      background: rgb(13 18 30 / 96%);
      border: 1px solid #2b3648;
      border-radius: 10px;
      box-shadow: 0 8px 24px rgb(0 0 0 / 45%);
    }
    .preview-list a { padding: 6px 10px; border-radius: 6px; color: #cfd8e6; text-decoration: none; white-space: nowrap; }
    .preview-list a:hover { background: rgb(255 255 255 / 6%); }
    .preview-list a.is-current { color: #fff; background: rgb(13 130 253 / 25%); }
  `],
})
export class TournamentPreviewComponent {
  readonly states = PREVIEW_STATES;
  readonly current = previewState(window.location.search);
  readonly currentLabel = PREVIEW_STATES.find(s => s.id === this.current)?.label ?? '';
  readonly open = signal(false);

  /** A full reload, so the page and the made-up hand start over in the state picked. */
  hrefFor(state: string): string {
    const watching = state === 'watching' ? `&table=${PREVIEW_GAME_ID}` : '';
    return `${window.location.pathname}?state=${state}${watching}`;
  }
}
