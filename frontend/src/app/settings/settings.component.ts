import { Component, OnInit, OnDestroy, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { IconComponent } from '../shared/icon/icon.component';
import { CARD_BACKS } from '../shared/playing-card/playing-card.component';
import { Subject } from 'rxjs';
import { takeUntil } from 'rxjs/operators';
import { SoundService, SoundEffect } from '../services/sound.service';
import {
  DEFAULT_GAME_SETTINGS,
  GameSettings,
  GameSettingsService,
} from '../services/game-settings.service';

@Component({
  selector: 'app-settings',
  standalone: true,
  imports: [CommonModule, FormsModule, IconComponent],
  template: `
    <div class="settings-container" data-cy="settings-page">
      <div class="settings-head">
        <app-icon name="settings" [size]="20" />
        <h2 data-cy="settings-title">Settings</h2>
      </div>

      <!-- Sound Settings -->
      <section class="settings-section" data-cy="sound-settings-section">
        <div class="section-head"><app-icon name="volume" [size]="16" /><h3 data-cy="sound-section-title">Sound</h3></div>
        
        <div class="setting-item" data-cy="sound-toggle-item">
          <label class="toggle-label">
            <span>Sound Effects</span>
            <input type="checkbox" [checked]="soundEnabled" (change)="toggleSound()" data-cy="sound-enabled-toggle">
            <span class="toggle-slider"></span>
          </label>
        </div>

        <div class="setting-item" *ngIf="soundEnabled" data-cy="volume-item">
          <span class="setting-label">Volume</span>
          <div class="volume-row">
            <input
              type="range"
              min="0"
              max="1"
              step="0.1"
              [value]="soundVolume"
              (input)="setVolume($event)"
              data-cy="volume-slider"
              aria-label="Volume">
            <span class="volume-value" data-cy="volume-display">{{ (soundVolume * 100) | number:'1.0-0' }}%</span>
          </div>
        </div>

        <div class="setting-group" *ngIf="soundEnabled" data-cy="individual-sounds-section">
          <span class="group-label">Individual Sounds</span>
          <div class="sound-toggles" data-cy="sound-toggles">
            <label *ngFor="let effect of soundEffects" class="mini-toggle" [attr.data-cy]="'sound-toggle-' + effect">
              <input 
                type="checkbox" 
                [checked]="getSoundEffectEnabled(effect)"
                (change)="toggleSoundEffect(effect)"
                [attr.data-cy]="'sound-checkbox-' + effect">
              <span>{{ formatEffectName(effect) }}</span>
            </label>
          </div>
        </div>
      </section>

      <!-- Display Settings -->
      <section class="settings-section" id="display" data-cy="display-settings-section">
        <div class="section-head"><app-icon name="cards" [size]="16" /><h3 data-cy="display-section-title">Display</h3></div>

        <div class="setting-item" data-cy="card-animation-item">
          <label class="toggle-label">
            <span>Card Animations</span>
            <input type="checkbox" [(ngModel)]="gameSettings.showCardAnimations" (change)="saveSettings()" data-cy="card-animation-toggle">
            <span class="toggle-slider"></span>
          </label>
        </div>

        <div class="setting-item" data-cy="chip-animation-item">
          <label class="toggle-label">
            <span>Chip Animations</span>
            <input type="checkbox" [(ngModel)]="gameSettings.showChipAnimations" (change)="saveSettings()" data-cy="chip-animation-toggle">
            <span class="toggle-slider"></span>
          </label>
        </div>

        <div class="setting-item" data-cy="four-color-item">
          <label class="toggle-label">
            <span>Four-Color Deck</span>
            <input type="checkbox" [(ngModel)]="gameSettings.fourColorDeck" (change)="saveSettings()" data-cy="four-color-toggle">
            <span class="toggle-slider"></span>
          </label>
          <span class="setting-hint">Diamonds blue and clubs green</span>
        </div>

        <div class="setting-item" data-cy="stack-bb-item">
          <label class="toggle-label">
            <span>Show Amounts in Big Blinds</span>
            <input type="checkbox" [(ngModel)]="gameSettings.stackInBigBlinds" (change)="saveSettings()" data-cy="stack-bb-toggle">
            <span class="toggle-slider"></span>
          </label>
          <span class="setting-hint">Stacks, bets and the pot counted in big blinds</span>
        </div>

        <div class="setting-item" data-cy="stream-mode-item">
          <label class="toggle-label">
            <span>Stream Mode</span>
            <input type="checkbox" [(ngModel)]="gameSettings.streamMode" (change)="saveSettings()" data-cy="stream-mode-toggle">
            <span class="toggle-slider"></span>
          </label>
          <span class="setting-hint">Keep your own hole cards face down on screen, for streaming</span>
        </div>

        <div class="setting-item" data-cy="reactions-item">
          <label class="toggle-label">
            <span>Emotes &amp; Throwables</span>
            <input type="checkbox" [(ngModel)]="gameSettings.showReactions" (change)="saveSettings()" data-cy="reactions-toggle">
            <span class="toggle-slider"></span>
          </label>
          <span class="setting-hint">Play other players' emotes, throwables and chat bubbles on the table</span>
        </div>

        <div class="setting-item" data-cy="table-color-item" role="group" aria-labelledby="table-color-label">
          <span id="table-color-label" class="setting-label">Table Color</span>
          <div class="color-options" data-cy="table-color-options">
            <button
              *ngFor="let color of tableColors"
              class="color-btn"
              [style.background]="color.value"
              [class.selected]="gameSettings.tableColor === color.value"
              (click)="setTableColor(color.value)"
              [title]="color.name"
              [attr.data-cy]="'table-color-' + color.name.toLowerCase().replace(' ', '-')"
              type="button">
            </button>
          </div>
        </div>

        <div class="setting-item" data-cy="card-back-item" role="group" aria-labelledby="card-back-label">
          <span id="card-back-label" class="setting-label">Card Back</span>
          <div class="card-back-options" data-cy="card-back-options">
            <button
              *ngFor="let back of cardBacks"
              class="card-back-btn"
              [style.backgroundImage]="'url(' + back.image + ')'"
              [class.selected]="gameSettings.cardBackColor === back.color"
              (click)="setCardBack(back.color)"
              [title]="back.name"
              [attr.data-cy]="'card-back-' + back.name.toLowerCase()"
              type="button">
            </button>
          </div>
        </div>
      </section>

      <!-- Gameplay Settings -->
      <section class="settings-section" data-cy="gameplay-settings-section">
        <div class="section-head"><app-icon name="chip" [size]="16" /><h3 data-cy="gameplay-section-title">Gameplay</h3></div>

        <div class="setting-item" data-cy="auto-muck-item">
          <label class="toggle-label">
            <span>Auto-Muck Losing Hands</span>
            <input type="checkbox" [(ngModel)]="gameSettings.autoMuck" (change)="saveSettings()" data-cy="auto-muck-toggle">
            <span class="toggle-slider"></span>
          </label>
          <span class="setting-hint">Automatically hide your cards when you lose</span>
        </div>

        <div class="setting-item" data-cy="pot-odds-item">
          <label class="toggle-label">
            <span>Show Pot Odds</span>
            <input type="checkbox" [(ngModel)]="gameSettings.showPotOdds" (change)="saveSettings()" data-cy="pot-odds-toggle">
            <span class="toggle-slider"></span>
          </label>
          <span class="setting-hint">Display pot odds when facing a bet</span>
        </div>

        <div class="setting-item" data-cy="confirm-actions-item">
          <label class="toggle-label">
            <span>Confirm All-In</span>
            <input type="checkbox" [(ngModel)]="gameSettings.confirmActions" (change)="saveSettings()" data-cy="confirm-actions-toggle">
            <span class="toggle-slider"></span>
          </label>
          <span class="setting-hint">Ask for confirmation before going all-in</span>
        </div>
      </section>

      <!-- Timing Settings -->
      <section class="settings-section" data-cy="timing-settings-section">
        <div class="section-head"><app-icon name="history" [size]="16" /><h3 data-cy="timing-section-title">Timing</h3></div>

        <!-- Not a choice to offer here. The clock belongs to the table, the same way
             the blinds do: everyone sitting at it plays to one limit, and the server is
             what enforces it. This used to be a picker that only changed how fast the
             bar on this screen emptied, which told you nothing about when you would
             actually be timed out. -->
        <div class="setting-item" data-cy="timeout-behaviour-item">
          <span class="setting-hint" data-cy="timeout-behaviour-hint">
            Each table sets its own time to act, and the countdown you see is the
            table's. When it runs out your hand is checked if there is nothing to call,
            and folded if there is a bet to answer.
          </span>
        </div>
      </section>

      <!-- Actions -->
      <div class="settings-actions" data-cy="settings-actions">
        <button class="btn btn-secondary" (click)="resetToDefaults()" data-cy="reset-defaults-btn" type="button">Reset to Defaults</button>
        <button class="btn btn-primary" (click)="testSound()" data-cy="test-sound-btn" type="button"><app-icon name="volume" [size]="15" /> Test sound</button>
      </div>
    </div>
  `,
  styles: [`
    :host { display: block; }

    .settings-container {
      max-width: 720px;
      margin: 0 auto;
      padding: var(--space-6) var(--space-5) var(--space-10);
    }

    .settings-head {
      display: flex;
      align-items: center;
      gap: var(--space-3);
      margin-bottom: var(--space-5);
    }

    .settings-head h2 {
      font-size: var(--text-xl);
      font-weight: var(--weight-bold);
      letter-spacing: -0.02em;
    }

    .settings-section {
      margin-bottom: var(--space-4);
      padding: var(--space-5);
      background: var(--bg-surface);
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-lg);
    }

    .section-head {
      display: flex;
      align-items: center;
      gap: var(--space-2);
      margin-bottom: var(--space-4);
      padding-bottom: var(--space-3);
      border-bottom: 1px solid var(--border-subtle);
      color: var(--accent);
    }

    .section-head h3 {
      font-size: var(--text-base);
      font-weight: var(--weight-semibold);
      text-transform: uppercase;
      letter-spacing: 0.06em;
      color: var(--text-secondary);
    }

    .setting-item {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      padding: var(--space-3) 0;
      border-bottom: 1px solid var(--border-subtle);
    }

    .setting-item:last-child { border-bottom: 0; padding-bottom: 0; }

    .setting-label {
      color: var(--text-primary);
      font-size: var(--text-base);
      font-weight: var(--weight-medium);
    }

    .setting-hint {
      color: var(--text-muted);
      font-size: var(--text-xs);
    }

    /* Switch. Built from the checkbox itself so the control stays operable by
       keyboard and announces its own state. */
    .toggle-label {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-4);
      cursor: pointer;
    }

    .toggle-label > span:first-child {
      font-size: var(--text-base);
      font-weight: var(--weight-medium);
    }

    .toggle-label input[type="checkbox"] {
      position: absolute;
      opacity: 0;
      width: 0;
      height: 0;
    }

    .toggle-slider {
      position: relative;
      flex: none;
      width: 40px;
      height: 22px;
      background: var(--fill-strong);
      border-radius: var(--radius-pill);
      transition: background var(--duration-fast) var(--ease-out);
    }

    .toggle-slider::after {
      content: '';
      position: absolute;
      top: 3px;
      left: 3px;
      width: 16px;
      height: 16px;
      background: var(--text-secondary);
      border-radius: 50%;
      transition: transform var(--duration-fast) var(--ease-out),
                  background var(--duration-fast) var(--ease-out);
    }

    .toggle-label input:checked + .toggle-slider {
      background: var(--accent);
    }

    .toggle-label input:checked + .toggle-slider::after {
      background: var(--accent-ink);
      transform: translateX(18px);
    }

    .toggle-label input:focus-visible + .toggle-slider {
      outline: 2px solid var(--accent);
      outline-offset: 2px;
    }

    .volume-row {
      display: flex;
      align-items: center;
      gap: var(--space-3);
    }

    .volume-row input[type="range"] { flex: 1; }

    .volume-value {
      min-width: 3.5ch;
      color: var(--text-primary);
      font-family: var(--font-numeric);
      font-variant-numeric: tabular-nums;
      font-size: var(--text-sm);
      font-weight: var(--weight-semibold);
      text-align: right;
    }

    .group-label {
      display: block;
      margin-bottom: var(--space-2);
      color: var(--text-muted);
      font-size: var(--text-xs);
      text-transform: uppercase;
      letter-spacing: 0.04em;
    }

    .sound-toggles {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }

    /* Each effect reads as a chip that is either on or off, rather than as a
       row of native checkboxes. */
    .mini-toggle {
      display: inline-flex;
      align-items: center;
      gap: var(--space-2);
      padding: var(--space-1) var(--space-3);
      background: var(--bg-inset);
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-pill);
      color: var(--text-muted);
      font-size: var(--text-xs);
      cursor: pointer;
      transition: border-color var(--duration-fast) var(--ease-out),
                  color var(--duration-fast) var(--ease-out);
    }

    .mini-toggle:hover { border-color: var(--border-strong); }

    .mini-toggle input { width: 14px; height: 14px; }

    /* Every effect is on by default, so accenting the checked state painted a
       row of ten gold pills. On is simply "readable"; off is dimmed. */
    .mini-toggle:has(input:checked) {
      border-color: var(--border-muted);
      color: var(--text-primary);
    }

    .color-options,
    .card-back-options {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }

    .color-btn {
      width: 32px;
      height: 32px;
      min-height: 32px;
      padding: 0;
      border: 2px solid transparent;
      border-radius: 50%;
      cursor: pointer;
      transition: transform var(--duration-fast) var(--ease-out),
                  border-color var(--duration-fast) var(--ease-out);
    }

    .color-btn:hover { transform: scale(1.08); }
    .color-btn.selected { border-color: var(--accent); }

    .card-back-btn {
      display: grid;
      place-items: center;
      width: 36px;
      height: 56px;
      min-height: 56px;
      padding: 0;
      border: 2px solid transparent;
      border-radius: var(--radius-sm);
      background: #fff center / cover no-repeat;
      cursor: pointer;
      transition: transform var(--duration-fast) var(--ease-out),
                  border-color var(--duration-fast) var(--ease-out);
    }

    .card-back-btn:hover { transform: translateY(-2px); }
    .card-back-btn.selected { border-color: var(--accent); }

    .settings-actions {
      display: flex;
      justify-content: flex-end;
      gap: var(--space-3);
      margin-top: var(--space-5);
    }

    @media (width <= 640px) {
      .settings-container { padding: var(--space-4) var(--space-4) var(--space-8); }
      .settings-section { padding: var(--space-4); }
    }
  `]
})
export class SettingsComponent implements OnInit, OnDestroy {
  private soundService = inject(SoundService);
  private gameSettingsService = inject(GameSettingsService);
  private destroy$ = new Subject<void>();

  soundEnabled = true;
  soundVolume = 0.5;

  soundEffects: SoundEffect[] = [
    'shuffle', 'cardDeal', 'flop', 'cardFlip', 'chips', 'check', 'call',
    'raise', 'reraise', 'fold', 'allIn', 'win', 'lose', 'turn', 'click'
  ];

  gameSettings: GameSettings = { ...DEFAULT_GAME_SETTINGS };

  tableColors = [
    { name: 'Classic Green', value: '#0d5c2e' },
    { name: 'Navy Blue', value: '#1e3a5f' },
    { name: 'Burgundy', value: '#722f37' },
    { name: 'Purple', value: '#4a1f6f' },
    { name: 'Dark Gray', value: '#2d3436' }
  ];

  cardBacks = CARD_BACKS;

  ngOnInit(): void {
    
    this.soundService.settings$.pipe(
      takeUntil(this.destroy$)
    ).subscribe(settings => {
      this.soundEnabled = settings.enabled;
      this.soundVolume = settings.volume;
    });

    
    this.loadGameSettings();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  

  toggleSound(): void {
    this.soundService.toggleSound();
  }

  setVolume(event: Event): void {
    const target = event.target as HTMLInputElement | null;
    if (!target) return;
    const value = parseFloat(target.value);
    this.soundService.setVolume(value);
  }

  getSoundEffectEnabled(effect: SoundEffect): boolean {
    return this.soundService.settings.effects[effect];
  }

  toggleSoundEffect(effect: SoundEffect): void {
    const currentState = this.getSoundEffectEnabled(effect);
    this.soundService.setEffectEnabled(effect, !currentState);
  }

  formatEffectName(effect: SoundEffect): string {
    return effect.replace(/([A-Z])/g, ' $1').trim();
  }

  testSound(): void {
    this.soundService.playChips();
  }

  

  setTableColor(color: string): void {
    this.gameSettings.tableColor = color;
    this.saveSettings();
  }

  setCardBack(color: string): void {
    this.gameSettings.cardBackColor = color;
    this.saveSettings();
  }

  saveSettings(): void {
    // A <select> binds its option value as a string, so the time limit is coerced before
    // it reaches anything that does arithmetic with it.
    this.gameSettingsService.update(this.gameSettings);
  }

  loadGameSettings(): void {
    this.gameSettings = { ...this.gameSettingsService.settings() };
  }

  resetToDefaults(): void {
    this.gameSettingsService.resetToDefaults();
    this.gameSettings = { ...this.gameSettingsService.settings() };

    this.soundService.setEnabled(true);
    this.soundService.setVolume(0.5);
    
    this.soundEffects.forEach(effect => {
      this.soundService.setEffectEnabled(effect, true);
    });

    this.saveSettings();
  }
}
