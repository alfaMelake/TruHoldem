import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  afterNextRender,
  computed,
  inject,
  input,
  linkedSignal,
  output,
  signal,
  viewChild,
} from '@angular/core';

import {
  DEFAULT_TABLE_SETTINGS,
  GameSettingsService,
  TableSettings,
} from '../../services/game-settings.service';
import { ToBodyDirective } from '../../shared/to-body.directive';

/** The pages of the table's Settings, as its dropdown lists them. */
export type TableSettingsSection = 'table' | 'themes' | 'rates' | 'buyin' | 'sound' | 'chat' | 'system';

export const TABLE_SETTINGS_SECTIONS: readonly { id: TableSettingsSection; item: string; title: string }[] = [
  { id: 'table', item: 'Table settings', title: 'Table Settings' },
  { id: 'themes', item: 'Table themes', title: 'Table themes' },
  { id: 'rates', item: 'Rates slider', title: 'Rates slider' },
  { id: 'buyin', item: 'Buy-in & Rebuy', title: 'Buy-in & Rebuy' },
  { id: 'sound', item: 'Sound Settings', title: 'Sound Settings' },
  { id: 'chat', item: 'Chat settings', title: 'Chat settings' },
  { id: 'system', item: 'System settings', title: 'System settings' },
];

/** The Table settings page's boxes, in the reference's order; some carry an "i" to explain them. */
const TABLE_ROWS: readonly { key: keyof TableSettings; label: string; info?: boolean }[] = [
  { key: 'showTableOnTurn', label: 'Show Table On Your Turn' },
  { key: 'waitForBigBlind', label: 'Wait For BB' },
  { key: 'showBetAmounts', label: 'Display Bet Amounts' },
  { key: 'tournamentStackInBigBlinds', label: 'Display Tournament Chip Stack In BB', info: true },
  { key: 'confirmFoldWhenCheck', label: 'Confirm Fold While Check Is Available' },
  { key: 'allowThrowables', label: 'Allow Throwables' },
  { key: 'autoMuck', label: 'Auto Muck Cards', info: true },
  { key: 'stackInBigBlinds', label: 'Display Stack In BB', info: true },
  { key: 'animations', label: 'Animation Of Chips And Cards' },
];

let sheetCount = 0;

/**
 * The table's Settings: one page at a time, chosen from the dropdown at the top. Opened
 * from the table menu's Settings list on the page that item names; on a phone it covers
 * the whole screen, header and footer too, and on a larger screen it is a box in the middle.
 *
 * <p>Table settings is the first page with anything on it. Its boxes are a draft until
 * Save; Reset Settings puts the draft back to the defaults.
 */
@Component({
  selector: 'app-table-settings-sheet',
  standalone: true,
  imports: [ToBodyDirective],
  templateUrl: './table-settings-sheet.component.html',
  styleUrl: './table-settings-sheet.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TableSettingsSheetComponent {
  private readonly settings = inject(GameSettingsService);

  /** The page to open on. */
  readonly section = input<TableSettingsSection>('table');

  /** The arrow at the top left: back to where the sheet was opened from. */
  readonly back = output<void>();
  readonly closed = output<void>();

  readonly sections = TABLE_SETTINGS_SECTIONS;
  readonly rows = TABLE_ROWS;
  readonly titleId = `table-settings-title-${++sheetCount}`;

  /** The page showing: the one asked for, until another is picked. */
  readonly current = linkedSignal(() => this.section());
  readonly currentTitle = computed(() => this.sections.find(s => s.id === this.current())?.title ?? '');

  readonly listOpen = signal(false);

  /** The Table settings page's boxes, as ticked here and not yet saved. */
  readonly draft = signal<TableSettings>({ ...this.settings.tableSettings() });

  private readonly backdrop = viewChild<ElementRef<HTMLElement>>('backdrop');

  constructor() {
    afterNextRender(() => this.backdrop()?.nativeElement.focus());
  }

  toggleList(): void {
    this.listOpen.update(open => !open);
  }

  pick(id: TableSettingsSection): void {
    this.current.set(id);
    this.listOpen.set(false);
  }

  toggle(key: keyof TableSettings): void {
    this.draft.update(draft => ({ ...draft, [key]: !draft[key] }));
  }

  /** An "i" by a box: what it says is still to come. */
  explain(): void {
    // Not written yet.
  }

  reset(): void {
    this.draft.set({ ...DEFAULT_TABLE_SETTINGS });
  }

  save(): void {
    this.settings.saveTableSettings(this.draft());
    this.closed.emit();
  }

  close(): void {
    this.closed.emit();
  }

  /** Escape shuts the dropdown first, then the sheet. */
  onEscape(): void {
    if (this.listOpen()) {
      this.listOpen.set(false);
    } else {
      this.close();
    }
  }

  /**
   * A click on the dimmed page around the box closes it. A method, not an expression in the
   * template: a template handler that comes out false cancels the click, ticks and all.
   */
  onBackdropClick(event: MouseEvent): void {
    if (event.target === event.currentTarget) {
      this.close();
    } else if (this.listOpen() && !(event.target as Element | null)?.closest('.ts-picker')) {
      // Anywhere on the sheet but the dropdown shuts it.
      this.listOpen.set(false);
    }
  }
}
