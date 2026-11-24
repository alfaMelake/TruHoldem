import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';

/**
 * The bar across the top of a phone's page: the way back up, what the page is, and at its
 * end whatever the page puts there. `barMiddle` takes the heading's place -- a search box,
 * say -- and `barEnd` is the right-hand end.
 */
@Component({
  selector: 'app-page-bar',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="bar-side">
      @if (backLabel()) {
        <button type="button" class="bar-back" (click)="back.emit()" [attr.aria-label]="backLabel()"
          data-cy="page-back-btn">
          <svg viewBox="0 0 22 11" aria-hidden="true">
            <path d="M0 5.5 6.4 0v4.6h14.7a.9.9 0 0 1 0 1.8H6.4V11Z" fill="currentColor" />
          </svg>
        </button>
      }
    </div>
    <div class="bar-middle">
      @if (heading()) {
        <h1 class="bar-heading">{{ heading() }}</h1>
      }
      <ng-content select="[barMiddle]" />
    </div>
    <div class="bar-side is-end"><ng-content select="[barEnd]" /></div>
  `,
  styles: [`
    :host {
      /* Drawn on a 375-wide phone, growing a little with a wider one, as the lobby's cards are. */
      --u: clamp(1px, 100vw / 375, 1.1px);

      display: grid;
      grid-template-columns: calc(52 * var(--u)) minmax(0, 1fr) calc(52 * var(--u));
      align-items: stretch;
      min-height: calc(44 * var(--u));
      /* The light falls off quickly at first and then slowly, so it has no edge. */
      background:
        radial-gradient(
          55% 66% at 50% 0%,
          rgb(var(--bar-shine) / 94%),
          rgb(var(--bar-shine) / 64%) 20%,
          rgb(var(--bar-shine) / 42%) 40%,
          rgb(var(--bar-shine) / 25%) 60%,
          rgb(var(--bar-shine) / 11%) 80%,
          transparent
        ),
        linear-gradient(var(--bar-top), var(--bar-foot));
      color: #fff;
      font-family: var(--font-condensed);
      font-weight: var(--weight-normal);
    }

    .bar-side {
      display: flex;
      align-items: stretch;
    }

    .bar-side.is-end {
      justify-content: flex-end;
    }

    .bar-back {
      display: flex;
      align-items: center;
      width: 100%;
      min-height: 0;
      padding: 0 0 0 calc(15 * var(--u));
      background: transparent;
      border: 0;
      color: var(--accent);
      cursor: pointer;
    }

    .bar-back svg {
      width: calc(14.3 * var(--u));
      height: calc(7.2 * var(--u));
    }

    .bar-back:active { opacity: 0.6; }

    .bar-back:focus-visible {
      outline: 2px solid #fff;
      outline-offset: -4px;
    }

    .bar-middle {
      display: flex;
      align-items: center;
      justify-content: center;
      min-width: 0;
    }

    .bar-heading {
      margin: 0;
      padding-left: calc(3 * var(--u));
      overflow: hidden;
      color: inherit;
      font: inherit;
      font-size: calc(16 * var(--u));
      line-height: calc(20 * var(--u));
      letter-spacing: 0;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
  `],
})
export class PageBarComponent {
  /** What the page is. Empty when something else is in the middle. */
  readonly heading = input('');

  /** Where back goes, for anyone who cannot see the arrow. Empty: there is no way back here. */
  readonly backLabel = input('');

  readonly back = output<void>();
}
