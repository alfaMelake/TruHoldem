import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
} from '@angular/core';
import { DomSanitizer, SafeHtml } from '@angular/platform-browser';
import { inject } from '@angular/core';

/**
 * The icon set, as inline SVG path data.
 *
 * Inline rather than an icon font or a sprite request: the set is small, it ships
 * in the bundle with no extra round trip, and every glyph inherits currentColor so
 * one icon works on gold, on felt and on a dark panel without a second asset.
 *
 * Each entry is the innards of a 24x24 viewBox drawn on a 1.75 stroke.
 */
const ICON_PATHS: Record<string, string> = {
  // -- navigation --
  play: '<path d="M6 4.5v15l12-7.5-12-7.5Z"/>',
  cards:
    '<rect x="3" y="6" width="11" height="15" rx="2"/><path d="M8.5 3.2 18.4 5a2 2 0 0 1 1.6 2.3l-2 11.4"/>',
  trophy:
    '<path d="M7 4h10v5a5 5 0 0 1-10 0V4Z"/><path d="M7 6H4.5A1.5 1.5 0 0 0 3 7.5 3.5 3.5 0 0 0 6.5 11H7"/><path d="M17 6h2.5A1.5 1.5 0 0 1 21 7.5 3.5 3.5 0 0 1 17.5 11H17"/><path d="M12 14v3"/><path d="M8.5 20h7"/><path d="M10 17h4v3h-4z"/>',
  // A bracket converging on a single seat: two rounds feeding a final.
  tournament:
    '<path d="M3 5h4v6h5"/><path d="M3 19h4v-6h5"/><path d="M12 12h3"/><circle cx="18" cy="12" r="2.6"/>',
  chart:
    '<path d="M4 20V10"/><path d="M10 20V4"/><path d="M16 20v-7"/><path d="M22 20H2"/>',

  // -- game variants --
  // A jackpot card: a card face carrying a star.
  jackpot:
    '<rect x="4" y="3" width="16" height="18" rx="2"/><path d="m12 8 1.4 2.9 3.1.4-2.3 2.2.6 3.1-2.8-1.5-2.8 1.5.6-3.1-2.3-2.2 3.1-.4L12 8Z"/>',
  // Four cards, for the four hole cards Omaha deals.
  omaha:
    '<rect x="2.5" y="7" width="8" height="13" rx="1.6"/><rect x="13.5" y="7" width="8" height="13" rx="1.6"/><path d="M6 4.5h12"/>',
  // A run of cards laid out in sequence.
  rummy:
    '<rect x="2.5" y="6" width="6" height="12" rx="1.4"/><rect x="9" y="6" width="6" height="12" rx="1.4"/><rect x="15.5" y="6" width="6" height="12" rx="1.4"/>',
  // A single seat: sit down, play, leave.
  seat: '<path d="M6 10V6a2 2 0 0 1 2-2h8a2 2 0 0 1 2 2v4"/><path d="M4 10h16v5H4z"/><path d="M6 15v5"/><path d="M18 15v5"/>',
  // A table seen from above with places round it: the tables you are sitting at.
  table:
    '<rect x="4" y="7.5" width="16" height="9" rx="4.5"/><path d="M9 4h6"/><path d="M9 20h6"/><path d="M1.5 12h0.5"/><path d="M22 12h0.5"/>',
  // Quick: be seated now, without browsing.
  bolt: '<path d="M13 2.5 4.5 13.5H11l-1 8 8.5-11H12l1-8Z"/>',
  // All-in or fold: everything, or nothing.
  allin:
    '<path d="M4 20 9 4l5 16"/><path d="M5.6 15h6.8"/><path d="M17 20V4h4"/><path d="M17 12h3.5"/>',
  // -- chrome --
  user: '<circle cx="12" cy="8" r="4"/><path d="M4.5 20a7.5 7.5 0 0 1 15 0"/>',
  settings:
    '<circle cx="12" cy="12" r="3"/><path d="M19.4 14.5a1.7 1.7 0 0 0 .3 1.9l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-2.9 1.2v.2a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-3-1.2l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0-1.2-2.9H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.2-3l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 2.9-1.2V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 3 1.2l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0 1.2 2.9h.2a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1.2Z"/>',
  wallet:
    '<path d="M3 7a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v1"/><path d="M3 7v10a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-3"/><path d="M21 10h-4a2 2 0 0 0 0 4h4v-4Z"/>',
  // A short stack of chips, for adding chips to a stack.
  'chip-stack':
    '<ellipse cx="11" cy="6.5" rx="7.5" ry="3"/><path d="M3.5 6.5v3.5c0 1.66 3.36 3 7.5 3s7.5-1.34 7.5-3V6.5"/><path d="M3.5 10v3.5c0 1.66 3.36 3 7.5 3 1 0 2-.08 2.9-.22"/><path d="M3.5 13.5V17c0 1.66 3.36 3 7.5 3 .8 0 1.6-.05 2.3-.15"/>',
  chip: '<circle cx="12" cy="12" r="9"/><circle cx="12" cy="12" r="4"/><path d="M12 3v3"/><path d="M12 18v3"/><path d="M3 12h3"/><path d="M18 12h3"/>',
  bell: '<path d="M18 9a6 6 0 1 0-12 0c0 5-2 6.5-2 6.5h16S18 14 18 9Z"/><path d="M13.7 19a2 2 0 0 1-3.4 0"/>',
  volume:
    '<path d="M11 5 6.5 9H3v6h3.5L11 19V5Z"/><path d="M15.5 8.5a5 5 0 0 1 0 7"/><path d="M18.5 5.5a9 9 0 0 1 0 13"/>',
  'volume-off':
    '<path d="M11 5 6.5 9H3v6h3.5L11 19V5Z"/><path d="m16 9 5 6"/><path d="m21 9-5 6"/>',
  history:
    '<path d="M3 12a9 9 0 1 0 2.6-6.4"/><path d="M3 4v5h5"/><path d="M12 7v5l3.5 2"/>',
  home:
    '<path d="M2.8 11.4 12 3.6l9.2 7.8"/><path d="M5.4 11.6 12 6l6.6 5.6v8h-4.5v-4.9H9.9v4.9H5.4z" fill="currentColor"/>',
  // Solid, for the round buttons over a table: a bubble with its dots cut out, and a disc
  // with an arrow cut out of it.
  'chat-solid':
    '<path fill="currentColor" stroke="none" fill-rule="evenodd" d="M12 3.6c5.2 0 9.4 3.5 9.4 7.9s-4.2 7.9-9.4 7.9c-1 0-2-.1-2.9-.4l-4.4 1.8 1-3.9c-1.9-1.4-3.1-3.3-3.1-5.4 0-4.4 4.2-7.9 9.4-7.9Zm-4.4 6.4a1.5 1.5 0 1 0 0 3 1.5 1.5 0 0 0 0-3Zm4.4 0a1.5 1.5 0 1 0 0 3 1.5 1.5 0 0 0 0-3Zm4.4 0a1.5 1.5 0 1 0 0 3 1.5 1.5 0 0 0 0-3Z"/>',
  'options-solid':
    '<path fill="currentColor" stroke="none" fill-rule="evenodd" d="M12 2.6a9.4 9.4 0 1 1 0 18.8 9.4 9.4 0 0 1 0-18.8Zm-1.4 4.6L8.9 8.9l3.1 3.1-3.1 3.1 1.7 1.7 4.8-4.8-4.8-4.8Z"/>',
  // A solid disc with a tick cut out of it: the table's own options, by the dock.
  'check-solid':
    '<path fill="currentColor" stroke="none" fill-rule="evenodd" d="M12 2.6a9.4 9.4 0 1 1 0 18.8 9.4 9.4 0 0 1 0-18.8Zm-5.1 10 1.7-1.7 2 2 4.8-4.8 1.7 1.7-6.5 6.5Z"/>',
  // Solid, for the small figures on a lobby card: a head and shoulders, and a chip face on.
  'user-solid':
    '<path fill="currentColor" stroke="none" d="M12 .6a5.2 5.2 0 1 1 0 10.4 5.2 5.2 0 0 1 0-10.4Zm0 12.5c6.3 0 11 3 11 7.6v2.1c0 .4-.3.7-.7.7H1.7a.7.7 0 0 1-.7-.7v-2.1c0-4.6 4.7-7.6 11-7.6Z"/>',
  'chip-solid':
    '<circle cx="12" cy="12" r="11" stroke-width="2"/><circle cx="12" cy="12" r="9.2" stroke-width="3.6" stroke-linecap="butt" stroke-dasharray="3.61 3.615" stroke-dashoffset="1.8"/><circle cx="12" cy="12" r="6.2" fill="currentColor" stroke="none"/>',
  chat: '<path d="M20 15a2 2 0 0 1-2 2H8l-4 4V6a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v9Z"/>',
  smile: '<circle cx="12" cy="12" r="9"/><path d="M8.5 14.5a4.5 4.5 0 0 0 7 0"/><path d="M9 9.5h.01"/><path d="M15 9.5h.01"/>',
  logout:
    '<path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4"/><path d="m16 17 5-5-5-5"/><path d="M21 12H9"/>',

  // -- controls --
  close: '<path d="M18 6 6 18"/><path d="m6 6 12 12"/>',
  menu: '<path d="M3 6h18"/><path d="M3 12h18"/><path d="M3 18h18"/>',
  search: '<circle cx="11" cy="11" r="7"/><path d="m20 20-3.5-3.5"/>',
  eye: '<path d="M2 12s3.6-6.5 10-6.5S22 12 22 12s-3.6 6.5-10 6.5S2 12 2 12Z"/><circle cx="12" cy="12" r="3"/>',
  'eye-off':
    '<path d="M10.6 6.1A9.7 9.7 0 0 1 12 6c6.4 0 10 6 10 6a17 17 0 0 1-3 3.6"/><path d="M6.6 6.7A17 17 0 0 0 2 12s3.6 6 10 6a9.9 9.9 0 0 0 4.3-.9"/><path d="M9.9 9.9a3 3 0 0 0 4.2 4.2"/><path d="m2 2 20 20"/>',
  lock: '<rect x="4" y="10" width="16" height="11" rx="2"/><path d="M8 10V7a4 4 0 0 1 8 0v3"/>',
  filter: '<path d="M3 5h18l-7 8v6l-4 2v-8L3 5Z"/>',
  plus: '<path d="M12 5v14"/><path d="M5 12h14"/>',
  minus: '<path d="M5 12h14"/>',
  check: '<path d="m4 12.5 5 5L20 6.5"/>',
  chevron: '<path d="m6 9 6 6 6-6"/>',
  'chevron-right': '<path d="m9 6 6 6-6 6"/>',
  'chevron-left': '<path d="m15 6-6 6 6 6"/>',
  send: '<path d="M21 3 10 14"/><path d="m21 3-7 18-4-7-7-4 18-7Z"/>',
  back: '<path d="M19 12H5"/><path d="m12 19-7-7 7-7"/>',
  refresh:
    '<path d="M21 12a9 9 0 1 1-2.6-6.4"/><path d="M21 4v5h-5"/>',
  clock:
    '<circle cx="12" cy="12" r="8.6"/><path d="M12 7.2V12l3.2 2.1"/>',

  // -- replay transport --
  pause: '<path d="M9 5v14"/><path d="M15 5v14"/>',
  'skip-back': '<path d="M18 5v14L8 12l10-7Z"/><path d="M5 5v14"/>',
  'skip-forward': '<path d="M6 5v14l10-7L6 5Z"/><path d="M19 5v14"/>',

  // -- status --
  warning:
    '<path d="M12 4 2.5 20h19L12 4Z"/><path d="M12 10v4"/><path d="M12 17.5h.01"/>',
  error: '<circle cx="12" cy="12" r="9"/><path d="M12 7v6"/><path d="M12 16.5h.01"/>',
  success: '<circle cx="12" cy="12" r="9"/><path d="m8 12.5 2.5 2.5L16 9.5"/>',
  info: '<circle cx="12" cy="12" r="9"/><path d="M12 11v5"/><path d="M12 7.5h.01"/>',
  offline:
    '<path d="M2 2l20 20"/><path d="M5 12.5a10 10 0 0 1 3-2"/><path d="M8.8 16.3a5 5 0 0 1 6.4 0"/><path d="M12 20h.01"/><path d="M19 12.5a10 10 0 0 0-5-2.4"/>',
};

export type IconName = keyof typeof ICON_PATHS;

/**
 * Renders one icon from the inline set.
 *
 * Decorative by default. An icon that carries meaning on its own -- an icon-only
 * button, a status glyph -- passes a `label`, which turns it into an img role with
 * an accessible name instead of hiding it from assistive technology.
 */
@Component({
  selector: 'app-icon',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <svg
      [attr.width]="size()"
      [attr.height]="size()"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      [attr.stroke-width]="strokeWidth()"
      stroke-linecap="round"
      stroke-linejoin="round"
      [attr.role]="label() ? 'img' : 'presentation'"
      [attr.aria-label]="label() || null"
      [attr.aria-hidden]="label() ? null : 'true'"
      [innerHTML]="paths()"
    ></svg>
  `,
  styles: [
    `
      :host {
        display: inline-flex;
        flex: none;
      }
    `,
  ],
})
export class IconComponent {
  private readonly sanitizer = inject(DomSanitizer);

  readonly name = input.required<IconName>();
  readonly size = input<number>(18);
  readonly strokeWidth = input<number>(1.75);
  /** Accessible name. Omit for icons that sit beside their own visible text. */
  readonly label = input<string>('');

  /**
   * Path data is authored in this file, never supplied by a caller or the server,
   * so bypassing sanitisation here cannot introduce markup from outside the app.
   */
  readonly paths = computed<SafeHtml>(() =>
    this.sanitizer.bypassSecurityTrustHtml(ICON_PATHS[this.name()] ?? '')
  );
}
