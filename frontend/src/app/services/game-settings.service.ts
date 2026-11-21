import { Injectable, computed, effect, signal } from '@angular/core';

/**
 * Gameplay preferences chosen on the Settings page.
 *
 * Separate from {@link UiStateService}, which owns transient UI state (open modals,
 * theme) under its own storage key. These settings are read by the table itself, so
 * they live in a service rather than in the settings component: the component was the
 * only thing that ever read them, which is why the action timer never did anything.
 */
export interface GameSettings {
  showCardAnimations: boolean;
  showChipAnimations: boolean;
  tableColor: string;
  cardBackColor: string;
  /** Diamonds blue and clubs green, so the four suits never look alike at a glance. */
  fourColorDeck: boolean;
  /** Stacks, bets and the pot counted in big blinds rather than chips. */
  stackInBigBlinds: boolean;
  /** Your own hole cards drawn face down, for streaming the table. */
  streamMode: boolean;
  /** Emotes and throwables played on the table, and chat shown over the seats. */
  showReactions: boolean;

  autoMuck: boolean;
  showPotOdds: boolean;
  confirmActions: boolean;
}

export const DEFAULT_GAME_SETTINGS: GameSettings = {
  showCardAnimations: true,
  showChipAnimations: true,
  tableColor: '#0d5c2e',
  cardBackColor: '#1e3a5f',
  fourColorDeck: false,
  stackInBigBlinds: false,
  streamMode: false,
  showReactions: true,
  autoMuck: true,
  showPotOdds: true,
  confirmActions: true,
};

const STORAGE_KEY = 'truholdem_game_settings';

@Injectable({ providedIn: 'root' })
export class GameSettingsService {
  private readonly _settings = signal<GameSettings>(this.load());

  readonly settings = this._settings.asReadonly();

  readonly cardBackColor = computed(() => this._settings().cardBackColor);
  readonly tableColor = computed(() => this._settings().tableColor);
  readonly showCardAnimations = computed(() => this._settings().showCardAnimations);
  readonly showChipAnimations = computed(() => this._settings().showChipAnimations);
  readonly fourColorDeck = computed(() => this._settings().fourColorDeck);
  readonly stackInBigBlinds = computed(() => this._settings().stackInBigBlinds);
  readonly streamMode = computed(() => this._settings().streamMode);
  readonly showReactions = computed(() => this._settings().showReactions);
  readonly autoMuck = computed(() => this._settings().autoMuck);
  readonly showPotOdds = computed(() => this._settings().showPotOdds);
  readonly confirmActions = computed(() => this._settings().confirmActions);

  constructor() {
    effect(() => this.save(this._settings()));
  }

  update(patch: Partial<GameSettings>): void {
    this._settings.update(current => ({ ...current, ...patch }));
  }

  resetToDefaults(): void {
    this._settings.set({ ...DEFAULT_GAME_SETTINGS });
  }

  private load(): GameSettings {
    if (typeof localStorage === 'undefined') {
      return { ...DEFAULT_GAME_SETTINGS };
    }

    try {
      const saved = localStorage.getItem(STORAGE_KEY);
      if (!saved) {
        return { ...DEFAULT_GAME_SETTINGS };
      }

      const parsed = JSON.parse(saved) as Partial<GameSettings>;
      return { ...DEFAULT_GAME_SETTINGS, ...parsed };
    } catch {
      console.warn('Failed to load game settings');
      return { ...DEFAULT_GAME_SETTINGS };
    }
  }

  private save(settings: GameSettings): void {
    if (typeof localStorage === 'undefined') return;

    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(settings));
    } catch {
      console.warn('Failed to save game settings');
    }
  }
}
