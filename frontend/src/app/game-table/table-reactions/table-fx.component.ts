import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, NgZone, effect, inject, input, untracked } from '@angular/core';

import { SoundService } from '../../services/sound.service';
import { playImpact } from './impact-effects';
import { IMPACT_SOUNDS, POP, whoosh } from './reaction-sounds';
import { stillSrc, throwable } from './reactions';
import { Flight, TableReactionsService } from './table-reactions.service';

/**
 * The throwables in the air: each one lobbed from the thrower's seat to its target in an
 * arc, turning over as it goes, with its shadow sliding along the felt underneath, and
 * landing with its effect on the target's picture.
 *
 * <p>Sits over the felt and is never in the way of a click. Seats are found by their
 * player id in the DOM and measured as the throw begins, so the layer works whether the
 * canvas or the DOM is drawing the table, at every screen shape.
 */
@Component({
  selector: 'app-table-fx',
  standalone: true,
  template: '',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { 'aria-hidden': 'true', class: 'table-fx' },
})
export class TableFxComponent {
  /** On screen. A table out of sight plays nothing. */
  readonly active = input(true);

  /** Whether the table's sound is on. */
  readonly sound = input(true);

  private readonly host: HTMLElement = inject(ElementRef<HTMLElement>).nativeElement;
  private readonly reactions = inject(TableReactionsService);
  private readonly sounds = inject(SoundService);
  private readonly zone = inject(NgZone);
  private readonly running = new Set<Animation>();
  private readonly seenEmotes = new Set<number>();

  constructor() {
    const flights = this.reactions.flights$.subscribe(flight =>
      this.zone.runOutsideAngular(() => this.fly(flight)));

    // An emote pops up with a sound of its own.
    effect(() => {
      const emotes = this.reactions.emotes();
      untracked(() => {
        for (const emote of emotes.values()) {
          if (this.seenEmotes.has(emote.key)) continue;
          this.seenEmotes.add(emote.key);
          this.play(POP, 0.8);
        }
      });
    });

    inject(DestroyRef).onDestroy(() => {
      flights.unsubscribe();
      for (const anim of this.running) anim.cancel();
      this.running.clear();
      this.host.replaceChildren();
    });
  }

  private fly(flight: Flight): void {
    if (!this.active() || document.visibilityState !== 'visible') return;
    const target = this.avatarBox(flight.targetPlayerId);
    if (!target) return;

    const reduced = typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches;
    if (reduced) {
      this.land(flight);
      return;
    }

    const box = this.host.getBoundingClientRect();
    const to = centre(target.getBoundingClientRect(), box);
    const source = this.avatarBox(flight.fromPlayerId);
    // A thrower no longer drawn (stood up a moment ago) throws from the middle of the table.
    const from = source ? centre(source.getBoundingClientRect(), box) : { x: box.width / 2, y: box.height / 2 };

    const dx = to.x - from.x;
    const dy = to.y - from.y;
    const dist = Math.hypot(dx, dy);
    const duration = Math.min(1050, Math.max(600, 520 + dist * 0.6));
    const lift = 40 + dist * 0.22;
    const size = Math.max(28, Math.min(58, target.offsetWidth * 0.68));
    const spec = throwable(flight.item);
    const turn = (dx >= 0 ? 1 : -1) * spec.spin * 360;

    const shadow = document.createElement('div');
    shadow.className = 'fx-shadow';
    shadow.style.width = `${size * 0.8}px`;
    shadow.style.height = `${size * 0.26}px`;

    const missile = document.createElement('img');
    missile.className = 'fx-missile';
    missile.src = stillSrc(flight.item);
    missile.alt = '';
    missile.draggable = false;
    missile.style.width = missile.style.height = `${size}px`;

    for (const el of [shadow, missile]) {
      el.style.left = `${from.x}px`;
      el.style.top = `${from.y}px`;
    }
    this.host.append(shadow, missile);

    const flightFrames: Keyframe[] = [];
    const shadowFrames: Keyframe[] = [];
    const steps = 24;
    for (let k = 0; k <= steps; k++) {
      const t = k / steps;
      const x = dx * t;
      const y = dy * t;
      const arc = -4 * lift * t * (1 - t);
      const rise = Math.sin(Math.PI * t);
      const rotate = spec.spin ? turn * t : Math.sin(t * Math.PI * 3) * 14;
      flightFrames.push({
        transform: `translate(${x}px, ${y + arc}px) translate(-50%, -50%) rotate(${rotate}deg) scale(${0.8 + 0.45 * rise})`,
        opacity: t < 0.05 ? t / 0.05 : 1,
      });
      shadowFrames.push({
        transform: `translate(${x}px, ${y + size * 0.45}px) translate(-50%, -50%) scale(${1 - 0.5 * rise})`,
        opacity: 0.45 - 0.25 * rise,
      });
    }

    this.play(whoosh(duration / 1000), 0.6);
    const moving = this.track(missile.animate(flightFrames, { duration, easing: 'linear', fill: 'forwards' }));
    this.track(shadow.animate(shadowFrames, { duration, easing: 'linear', fill: 'forwards' }));
    const trail = flight.item === 'bomb' ? this.smokeTrail(missile, size) : null;

    moving.finished
      .then(() => this.land(flight), () => undefined)
      .finally(() => {
        if (trail) clearInterval(trail);
        missile.remove();
        shadow.remove();
      });
  }

  /** The throwable hits: its effect on the target's picture, wherever that picture now is. */
  private land(flight: Flight): void {
    const target = this.avatarBox(flight.targetPlayerId);
    if (!target || !this.active()) return;
    this.play(IMPACT_SOUNDS[flight.item], 0.9);
    playImpact(flight.item, target);
  }

  /** Little puffs left behind a lit bomb on its way. */
  private smokeTrail(missile: HTMLElement, size: number): ReturnType<typeof setInterval> {
    return setInterval(() => {
      const at = missile.getBoundingClientRect();
      const box = this.host.getBoundingClientRect();
      const puff = document.createElement('div');
      puff.className = 'fx-puff';
      puff.style.width = puff.style.height = `${size * 0.4}px`;
      puff.style.left = `${at.left - box.left + at.width * 0.62}px`;
      puff.style.top = `${at.top - box.top + at.height * 0.2}px`;
      this.host.appendChild(puff);
      const fade = this.track(puff.animate(
        [
          { transform: 'translate(-50%, -50%) scale(0.4)', opacity: 0.8 },
          { transform: 'translate(-50%, -80%) scale(1.3)', opacity: 0 },
        ],
        { duration: 600, easing: 'ease-out', fill: 'forwards' },
      ));
      fade.finished.finally(() => puff.remove()).catch(() => undefined);
    }, 55);
  }

  /** The picture box of a seat on this table, found by its player. */
  private avatarBox(playerId: string): HTMLElement | null {
    const felt = this.host.parentElement;
    if (!felt || !playerId) return null;
    const id = typeof CSS !== 'undefined' && CSS.escape ? CSS.escape(playerId) : playerId;
    return felt.querySelector<HTMLElement>(`.seat[data-player-id="${id}"] .avatar-wrap`);
  }

  private track(anim: Animation): Animation {
    this.running.add(anim);
    anim.finished.finally(() => this.running.delete(anim)).catch(() => undefined);
    return anim;
  }

  private play(recipe: Parameters<SoundService['playSynth']>[0], gain: number): void {
    if (this.sound() && this.active()) this.sounds.playSynth(recipe, gain);
  }
}

function centre(rect: DOMRect, box: DOMRect): { x: number; y: number } {
  return { x: rect.left - box.left + rect.width / 2, y: rect.top - box.top + rect.height / 2 };
}
