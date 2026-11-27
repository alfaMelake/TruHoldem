import { Injectable } from '@angular/core';
import { BehaviorSubject } from 'rxjs';

export type SoundEffect =
  | 'shuffle'
  | 'cardDeal'
  | 'flop'
  | 'cardFlip'
  | 'chips'
  | 'check'
  | 'call'
  | 'raise'
  | 'reraise'
  | 'fold'
  | 'allIn'
  | 'win'
  | 'lose'
  | 'turn'
  | 'timer'
  | 'click';

export interface SoundSettings {
  enabled: boolean;
  volume: number;
  effects: Record<SoundEffect, boolean>;
}

// Extend Window interface for webkit compatibility
declare global {
  interface Window {
    webkitAudioContext?: typeof AudioContext;
  }
}

/** Effects played at a share of the volume: a dozen deal sounds at full volume is a din. */
const EFFECT_GAIN: Partial<Record<SoundEffect, number>> = {
  cardDeal: 0.6,
  shuffle: 0.8,
};

@Injectable({
  providedIn: 'root',
})
export class SoundService {
  private audioContext: AudioContext | null = null;
  /** Every recording of an effect; one is picked at random each time it plays. */
  private sounds = new Map<SoundEffect, AudioBuffer[]>();
  private isInitialized = false;


  private settingsSubject = new BehaviorSubject<SoundSettings>(
    this.loadSettings()
  );
  public settings$ = this.settingsSubject.asObservable();


  // The table's own sounds -- the deal, the board, chips and every action -- are .mp3
  // clips cut from recordings of a live table. The rest are from Kenney.nl (CC0):
  // Casino Audio: https://kenney.nl/assets/casino-audio
  // Digital Audio: https://kenney.nl/assets/digital-audio
  //
  // A deal plays one card sound per card, a dozen in a row at a full table, so it has
  // several takes: the same clip a dozen times over sounds like a machine.
  private readonly soundUrls: Record<SoundEffect, string | string[]> = {
    shuffle: '/assets/sounds/card-shuffle.ogg',
    cardDeal: [
      '/assets/sounds/card-deal-1.mp3',
      '/assets/sounds/card-deal-2.mp3',
      '/assets/sounds/card-deal-3.mp3',
      '/assets/sounds/card-deal-4.mp3',
      '/assets/sounds/card-deal-5.mp3',
    ],
    flop: '/assets/sounds/flop.mp3',
    // A turn or a river card.
    cardFlip: '/assets/sounds/turn-river.mp3',
    // Blinds going in, bets swept into the pot, the pot pushed to the winner.
    chips: '/assets/sounds/chips.mp3',
    check: '/assets/sounds/check.mp3',
    call: '/assets/sounds/call.mp3',
    raise: '/assets/sounds/raise.mp3',
    reraise: '/assets/sounds/reraise.mp3',
    fold: '/assets/sounds/fold.mp3',
    allIn: '/assets/sounds/all-in.mp3',
    win: '/assets/sounds/win.ogg',
    lose: '/assets/sounds/lose.ogg',
    turn: '/assets/sounds/turn.ogg',
    timer: '/assets/sounds/timer.ogg',
    click: '/assets/sounds/click.ogg',
  };

  constructor() {

    if (typeof window !== 'undefined') {
      const initAudio = () => {
        this.initialize();
        document.removeEventListener('click', initAudio);
        document.removeEventListener('keydown', initAudio);
      };
      document.addEventListener('click', initAudio, { once: true });
      document.addEventListener('keydown', initAudio, { once: true });
    }
  }



  async initialize(): Promise<void> {
    if (this.isInitialized) return;

    try {
      const AudioContextConstructor = window.AudioContext || window.webkitAudioContext;
      if (AudioContextConstructor) {
        this.audioContext = new AudioContextConstructor();
      }
      await this.preloadSounds();
      this.isInitialized = true;
      console.log('Sound system initialized');
    } catch (error) {
      console.warn('Failed to initialize sound system:', error);
    }
  }

  private async preloadSounds(): Promise<void> {
    if (!this.audioContext) return;

    const loadPromises = Object.entries(this.soundUrls).map(
      async ([key, urls]) => {
        const effect = key as SoundEffect;
        const takes = await Promise.all(([] as string[]).concat(urls).map(url => this.loadSound(url)));
        const loaded = takes.filter((buffer): buffer is AudioBuffer => buffer !== null);
        // Fallback to synthetic sound on load error
        this.sounds.set(effect, loaded.length ? loaded : [this.generateSyntheticSound(effect)]);
      }
    );

    await Promise.allSettled(loadPromises);
  }

  private async loadSound(url: string): Promise<AudioBuffer | null> {
    try {
      const response = await fetch(url);
      if (!response.ok) return null;
      return await this.audioContext!.decodeAudioData(await response.arrayBuffer());
    } catch {
      return null;
    }
  }


  private generateSyntheticSound(type: SoundEffect): AudioBuffer {
    if (!this.audioContext) {
      throw new Error('AudioContext not initialized');
    }

    const sampleRate = this.audioContext.sampleRate;
    let duration = 0.1;
    let frequency = 440;

    switch (type) {
      case 'shuffle':
        duration = 0.3;
        frequency = 900;
        break;
      case 'cardDeal':
        duration = 0.05;
        frequency = 800;
        break;
      case 'flop':
        duration = 0.15;
        frequency = 600;
        break;
      case 'cardFlip':
        duration = 0.08;
        frequency = 600;
        break;
      case 'chips':
        duration = 0.15;
        frequency = 1200;
        break;
      case 'check':
        duration = 0.05;
        frequency = 500;
        break;
      case 'call':
        duration = 0.1;
        frequency = 1100;
        break;
      case 'raise':
      case 'reraise':
        duration = 0.15;
        frequency = 1300;
        break;
      case 'fold':
        duration = 0.1;
        frequency = 300;
        break;
      case 'allIn':
        duration = 0.3;
        frequency = 880;
        break;
      case 'win':
        duration = 0.5;
        frequency = 523;
        break;
      case 'lose':
        duration = 0.3;
        frequency = 220;
        break;
      case 'turn':
        duration = 0.1;
        frequency = 660;
        break;
      case 'timer':
        duration = 0.05;
        frequency = 1000;
        break;
      case 'click':
        duration = 0.03;
        frequency = 700;
        break;
    }

    const buffer = this.audioContext.createBuffer(
      1,
      sampleRate * duration,
      sampleRate
    );
    const data = buffer.getChannelData(0);

    for (let i = 0; i < data.length; i++) {
      const t = i / sampleRate;

      const decay = Math.exp(-t * 10);
      data[i] = Math.sin(2 * Math.PI * frequency * t) * decay * 0.3;
    }

    return buffer;
  }



  play(effect: SoundEffect): void {
    const settings = this.settingsSubject.value;

    if (!settings.enabled || !settings.effects[effect]) {
      return;
    }

    if (!this.audioContext || !this.sounds.has(effect)) {

      this.initialize().then(() => this.playSound(effect, settings.volume));
      return;
    }

    this.playSound(effect, settings.volume);
  }

  private playSound(effect: SoundEffect, volume: number): void {
    if (!this.audioContext) return;

    const takes = this.sounds.get(effect);
    if (!takes?.length) return;

    try {
      // A browser suspends audio until the page is interacted with, and again when a
      // phone puts the tab to sleep.
      if (this.audioContext.state === 'suspended') void this.audioContext.resume();

      const source = this.audioContext.createBufferSource();
      const gainNode = this.audioContext.createGain();

      source.buffer = takes[Math.floor(Math.random() * takes.length)];
      if (effect === 'cardDeal') {
        // Each card a shade higher or lower than the last, as no two are pitched alike.
        source.playbackRate.value = 0.94 + Math.random() * 0.14;
      }
      gainNode.gain.value = volume * (EFFECT_GAIN[effect] ?? 1);

      source.connect(gainNode);
      gainNode.connect(this.audioContext.destination);

      source.start(0);
    } catch (error) {
      console.warn(`Failed to play sound: ${effect}`, error);
    }
  }


  /**
   * Plays a sound made on the spot rather than recorded: a throwable's whoosh and splat.
   * `build` connects what it makes to `out`, which carries the volume, and schedules it
   * from `at` on the context's clock.
   */
  playSynth(build: (ctx: AudioContext, out: AudioNode, at: number) => void, gain = 1): void {
    const settings = this.settingsSubject.value;
    if (!settings.enabled) return;
    if (!this.audioContext) {
      void this.initialize();
      return;
    }
    try {
      if (this.audioContext.state === 'suspended') void this.audioContext.resume();
      const out = this.audioContext.createGain();
      out.gain.value = settings.volume * gain;
      out.connect(this.audioContext.destination);
      build(this.audioContext, out, this.audioContext.currentTime);
    } catch (error) {
      console.warn('Failed to play a sound', error);
    }
  }

  playShuffle(): void {
    this.play('shuffle');
  }
  playCardDeal(): void {
    this.play('cardDeal');
  }
  playFlop(): void {
    this.play('flop');
  }
  playCardFlip(): void {
    this.play('cardFlip');
  }
  playChips(): void {
    this.play('chips');
  }
  playCheck(): void {
    this.play('check');
  }
  playFold(): void {
    this.play('fold');
  }
  playAllIn(): void {
    this.play('allIn');
  }
  playWin(): void {
    this.play('win');
  }
  playLose(): void {
    this.play('lose');
  }
  playTurn(): void {
    this.play('turn');
  }
  playTimer(): void {
    this.play('timer');
  }
  playClick(): void {
    this.play('click');
  }

  // Aliases for backward compatibility
  playWinSound(): void {
    this.playWin();
  }
  playLoseSound(): void {
    this.playLose();
  }
  playActionSound(actionType: string, reraise = false): void {
    this.playForAction(actionType, reraise);
  }


  /**
   * The sound of a player's action. A bet opening the betting sounds like a raise;
   * `reraise` is for a raise over a raise already made in the same round.
   */
  playForAction(action: string, reraise = false): void {
    switch (action.toUpperCase()) {
      case 'FOLD':
        this.playFold();
        break;
      case 'CHECK':
        this.playCheck();
        break;
      case 'CALL':
        this.play('call');
        break;
      // A straddle is a blind raise, and sounds like one.
      case 'BET':
      case 'STRADDLE':
        this.play('raise');
        break;
      case 'RAISE':
        this.play(reraise ? 'reraise' : 'raise');
        break;
      case 'ALL_IN':
        this.playAllIn();
        break;
    }
  }



  get settings(): SoundSettings {
    return this.settingsSubject.value;
  }

  setEnabled(enabled: boolean): void {
    const settings = { ...this.settingsSubject.value, enabled };
    this.settingsSubject.next(settings);
    this.saveSettings(settings);
  }

  setVolume(volume: number): void {
    const clampedVolume = Math.max(0, Math.min(1, volume));
    const settings = { ...this.settingsSubject.value, volume: clampedVolume };
    this.settingsSubject.next(settings);
    this.saveSettings(settings);
  }

  setEffectEnabled(effect: SoundEffect, enabled: boolean): void {
    const settings = {
      ...this.settingsSubject.value,
      effects: {
        ...this.settingsSubject.value.effects,
        [effect]: enabled,
      },
    };
    this.settingsSubject.next(settings);
    this.saveSettings(settings);
  }

  toggleSound(): void {
    this.setEnabled(!this.settingsSubject.value.enabled);
  }

  isEnabled(): boolean {
    return this.settingsSubject.value.enabled;
  }

  private loadSettings(): SoundSettings {
    const defaultSettings: SoundSettings = {
      enabled: true,
      volume: 0.5,
      effects: {
        shuffle: true,
        cardDeal: true,
        flop: true,
        cardFlip: true,
        chips: true,
        check: true,
        call: true,
        raise: true,
        reraise: true,
        fold: true,
        allIn: true,
        win: true,
        lose: true,
        turn: true,
        timer: true,
        click: true,
      },
    };

    if (typeof localStorage === 'undefined') {
      return defaultSettings;
    }

    try {
      const saved = localStorage.getItem('truholdem_sound_settings');
      if (saved) {
        const parsed = JSON.parse(saved) as Partial<SoundSettings>;
        // Effects merged one by one: settings saved before an effect existed would
        // otherwise leave it undefined, which reads as switched off.
        return {
          ...defaultSettings,
          ...parsed,
          effects: { ...defaultSettings.effects, ...parsed.effects },
        };
      }
    } catch {
      console.warn('Failed to load sound settings');
    }

    return defaultSettings;
  }

  private saveSettings(settings: SoundSettings): void {
    if (typeof localStorage === 'undefined') return;

    try {
      localStorage.setItem(
        'truholdem_sound_settings',
        JSON.stringify(settings)
      );
    } catch {
      console.warn('Failed to save sound settings');
    }
  }



  destroy(): void {
    if (this.audioContext) {
      this.audioContext.close();
      this.audioContext = null;
    }
    this.sounds.clear();
    this.isInitialized = false;
  }
}
