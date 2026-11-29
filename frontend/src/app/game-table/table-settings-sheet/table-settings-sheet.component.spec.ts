import { ComponentFixture, TestBed } from '@angular/core/testing';

import { DEFAULT_TABLE_SETTINGS, GameSettingsService } from '../../services/game-settings.service';
import { TableSettingsSection, TableSettingsSheetComponent } from './table-settings-sheet.component';

describe('TableSettingsSheetComponent', () => {
  let fixture: ComponentFixture<TableSettingsSheetComponent>;
  let sheet: TableSettingsSheetComponent;
  let settings: GameSettingsService;
  let closed: jest.Mock;
  let back: jest.Mock;

  const open = (section: TableSettingsSection = 'table') => {
    fixture = TestBed.createComponent(TableSettingsSheetComponent);
    sheet = fixture.componentInstance;
    fixture.componentRef.setInput('section', section);
    closed = jest.fn();
    back = jest.fn();
    sheet.closed.subscribe(closed);
    sheet.back.subscribe(back);
    fixture.detectChanges();
  };

  // The sheet is moved to the end of the page, so it is looked for there.
  const el = (cy: string) => document.body.querySelector(`[data-cy="${cy}"]`) as HTMLElement | null;
  const all = (selector: string) => Array.from(document.body.querySelectorAll(selector)) as HTMLElement[];
  const text = (selector: string) => all(selector).map(e => e.textContent!.replace(/\s+/g, ' ').trim());
  const box = (key: string) => el(`ts-${key}`) as HTMLInputElement;
  const press = (cy: string) => {
    el(cy)!.click();
    fixture.detectChanges();
  };

  beforeEach(async () => {
    localStorage.clear();
    await TestBed.configureTestingModule({ imports: [TableSettingsSheetComponent] }).compileComponents();
    settings = TestBed.inject(GameSettingsService);
    settings.resetToDefaults();
  });

  afterEach(() => localStorage.clear());

  it('covers the page, put at its end, with Settings, its gear and the cross', () => {
    open();
    expect(el('table-settings-sheet')!.parentElement).toBe(document.body);
    expect(text('.ts-title')).toEqual(['Settings']);
    expect(el('table-settings-sheet')!.querySelector('.ts-gear')).toBeTruthy();
    expect(el('ts-close-btn')!.getAttribute('aria-label')).toBe('Close');
  });

  it('lists the pages in the dropdown, the one showing marked, and opens on the one asked for', () => {
    open('chat');
    expect(el('ts-section-btn')!.textContent).toContain('Chat settings');
    expect(el('ts-section-list')).toBeNull();

    press('ts-section-btn');
    expect(text('.ts-option')).toEqual([
      'Table settings', 'Table themes', 'Rates slider', 'Buy-in & Rebuy', 'Sound Settings', 'Chat settings', 'System settings',
    ]);
    expect(all('.ts-option.is-current').map(e => e.textContent!.trim())).toEqual(['Chat settings']);

    press('ts-section-table');
    expect(el('ts-section-list')).toBeNull();
    expect(el('ts-section-btn')!.textContent).toContain('Table Settings');
    expect(el('ts-table-page')).toBeTruthy();
  });

  it('keeps the pages still to come empty, without Reset or Save', () => {
    open('themes');
    expect(el('ts-themes-page')).toBeTruthy();
    expect(el('ts-reset-btn')).toBeNull();
    expect(el('ts-save-btn')).toBeNull();
  });

  it("has the reference's boxes, less the four left out, ticked as the defaults are", () => {
    open();
    expect(text('.ts-label')).toEqual([
      'Show Table On Your Turn',
      'Wait For BB',
      'Display Bet Amounts',
      'Display Tournament Chip Stack In BB',
      'Confirm Fold While Check Is Available',
      'Allow Throwables',
      'Auto Muck Cards',
      'Display Stack In BB',
      'Animation Of Chips And Cards',
    ]);
    const ticked = all('.ts-input').map(input => (input as HTMLInputElement).checked);
    expect(ticked).toEqual([true, false, true, false, true, true, false, false, true]);
    // An "i" on three of them.
    expect(all('.ts-info').map(b => b.getAttribute('aria-label'))).toEqual([
      'About Display Tournament Chip Stack In BB', 'About Auto Muck Cards', 'About Display Stack In BB',
    ]);
  });

  it('saves the boxes on Save, and not before', () => {
    open();
    box('waitForBigBlind').click();
    box('animations').click();
    fixture.detectChanges();
    expect(settings.waitForBigBlind()).toBe(false);

    press('ts-save-btn');
    expect(settings.waitForBigBlind()).toBe(true);
    // Animation is both kinds at once.
    expect(settings.showCardAnimations()).toBe(false);
    expect(settings.showChipAnimations()).toBe(false);
    expect(closed).toHaveBeenCalledTimes(1);
  });

  it('opens with the boxes as saved, and Reset Settings puts back the defaults', () => {
    settings.saveTableSettings({ ...DEFAULT_TABLE_SETTINGS, autoMuck: true, showBetAmounts: false });
    open();
    expect(box('autoMuck').checked).toBe(true);
    expect(box('showBetAmounts').checked).toBe(false);

    press('ts-reset-btn');
    expect(box('autoMuck').checked).toBe(false);
    expect(box('showBetAmounts').checked).toBe(true);
    expect(sheet.draft()).toEqual(DEFAULT_TABLE_SETTINGS);
    // Still to be saved.
    expect(settings.autoMuck()).toBe(true);
  });

  it('leaves the "i" doing nothing yet', () => {
    open();
    press('ts-info-autoMuck');
    expect(box('autoMuck').checked).toBe(false);
    expect(closed).not.toHaveBeenCalled();
  });

  it('goes back with the arrow, and closes on the cross and on Escape -- the dropdown first', () => {
    open();
    press('ts-back-btn');
    expect(back).toHaveBeenCalledTimes(1);

    const escape = () => el('table-settings-sheet')!.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    press('ts-section-btn');
    escape();
    fixture.detectChanges();
    expect(el('ts-section-list')).toBeNull();
    expect(closed).not.toHaveBeenCalled();

    // A click on the sheet outside the dropdown shuts it too.
    press('ts-section-btn');
    press('ts-table-page');
    expect(el('ts-section-list')).toBeNull();

    escape();
    press('ts-close-btn');
    expect(closed).toHaveBeenCalledTimes(2);
  });
});
