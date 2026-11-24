import { ChangeDetectionStrategy, Component, input } from '@angular/core';

import { BRAND } from '../brand';

/**
 * The brand's logo. Whoever places it says how wide or how tall it is; its proportions are
 * its own.
 *
 * <p>An ordinary screen has the smaller file and a sharper one the larger, whatever size it
 * is drawn at: so each has one file to fetch, and the logo on a loading page has already
 * arrived with the header's.
 */
@Component({
  selector: 'app-brand-logo',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <img [src]="logo.src" [attr.srcset]="logo.src + ' 1x, ' + logo.src2x + ' 2x'" [alt]="alt()"
      [attr.width]="logo.width" [attr.height]="logo.height" draggable="false" />
  `,
  styles: [`
    :host {
      display: block;
      aspect-ratio: 1032 / 224;
    }

    img {
      width: 100%;
      height: 100%;
      user-select: none;
    }
  `],
})
export class BrandLogoComponent {
  /** What it says, to anyone who cannot see it. Empty beside something that says it already. */
  readonly alt = input('');

  protected readonly logo = BRAND.logo;
}
