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

  /** Nothing from the hand just finished is offered to show: your cards are mucked. */
  autoMuck: boolean;
  showPotOdds: boolean;
  confirmActions: boolean;

  /** With several tables open, the one where it is your turn comes on screen. */
  showTableOnTurn: boolean;
  /** A new seat waits for the big blind to reach it, rather than posting one to play at once. */
  waitForBigBlind: boolean;
  /** What each player has bet this round, written by their seat. The pot shows either way. */
  showBetAmounts: boolean;
  /** At a tournament table, stacks, bets and the pot counted in big blinds. */
  tournamentStackInBigBlinds: boolean;
  /** Fold asks first when checking would cost nothing. */
  confirmFoldWhenCheck: boolean;
  /** Things thrown at the seats: played on the table, and offered to throw. */
  allowThrowables: boolean;
}

/**
 * The Table settings page of the table's Settings: one box each. Animation is the card and
 * chip animations together; Display Stack In BB is `stackInBigBlinds`, for cash tables.
 */
export interface TableSettings {
  showTableOnTurn: boolean;
  waitForBigBlind: boolean;
  showBetAmounts: boolean;
  tournamentStackInBigBlinds: boolean;
  confirmFoldWhenCheck: boolean;
  allowThrowables: boolean;
  autoMuck: boolean;
  stackInBigBlinds: boolean;
  animations: boolean;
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
  autoMuck: false,
  showPotOdds: true,
  confirmActions: true,
  showTableOnTurn: true,
  waitForBigBlind: false,
  showBetAmounts: true,
  tournamentStackInBigBlinds: false,
  confirmFoldWhenCheck: true,
  allowThrowables: true,
};

const tableSettingsOf = (settings: GameSettings): TableSettings => ({
  showTableOnTurn: settings.showTableOnTurn,
  waitForBigBlind: settings.waitForBigBlind,
  showBetAmounts: settings.showBetAmounts,
  tournamentStackInBigBlinds: settings.tournamentStackInBigBlinds,
  confirmFoldWhenCheck: settings.confirmFoldWhenCheck,
  allowThrowables: settings.allowThrowables,
  autoMuck: settings.autoMuck,
  stackInBigBlinds: settings.stackInBigBlinds,
  animations: settings.showCardAnimations && settings.showChipAnimations,
});

/** What Reset Settings puts the Table settings page back to. */
export const DEFAULT_TABLE_SETTINGS: TableSettings = tableSettingsOf(DEFAULT_GAME_SETTINGS);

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
  readonly showTableOnTurn = computed(() => this._settings().showTableOnTurn);
  readonly waitForBigBlind = computed(() => this._settings().waitForBigBlind);
  readonly showBetAmounts = computed(() => this._settings().showBetAmounts);
  readonly tournamentStackInBigBlinds = computed(() => this._settings().tournamentStackInBigBlinds);
  readonly confirmFoldWhenCheck = computed(() => this._settings().confirmFoldWhenCheck);
  readonly allowThrowables = computed(() => this._settings().allowThrowables);

  /** The Table settings page's boxes, as they are saved. */
  readonly tableSettings = computed(() => tableSettingsOf(this._settings()));

  constructor() {
    effect(() => this.save(this._settings()));
  }

  update(patch: Partial<GameSettings>): void {
    this._settings.update(current => ({ ...current, ...patch }));
  }

  resetToDefaults(): void {
    this._settings.set({ ...DEFAULT_GAME_SETTINGS });
  }

  /** Saves the Table settings page: Animation sets both kinds of animation. */
  saveTableSettings(table: TableSettings): void {
    const { animations, ...rest } = table;
    this.update({ ...rest, showCardAnimations: animations, showChipAnimations: animations });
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
