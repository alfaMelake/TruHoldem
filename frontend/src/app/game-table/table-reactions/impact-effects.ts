import { ThrowableId, animatedSrc, stillSrc } from './reactions';

/**
 * What happens when a throwable lands on a seat: a splat over the picture, things flying
 * off it, the picture knocked about. Built from a few plain elements animated with the
 * Web Animations API, inside the seat's own picture box so it stays on the seat.
 *
 * Every piece is made here, played once and removed; nothing is left behind.
 */

const SVG = 'http://www.w3.org/2000/svg';

/** One landing, in the seat's picture box. Sizes are in px off the picture's width. */
interface Hit {
  layer: HTMLElement;
  /** The picture's width. */
  s: number;
  /** The picture itself, which gets knocked about. */
  avatar: HTMLElement | null;
}

/**
 * Plays `item` landing on the seat whose picture box is `wrap`.
 *
 * @returns how long it plays, in ms
 */
export function playImpact(item: ThrowableId, wrap: HTMLElement): number {
  const layer = document.createElement('div');
  layer.className = 'fx-hit';
  wrap.appendChild(layer);
  const hit: Hit = { layer, s: wrap.offsetWidth || 56, avatar: wrap.querySelector<HTMLElement>('.avatar') };
  const ms = IMPACTS[item](hit);
  setTimeout(() => layer.remove(), ms + 50);
  return ms;
}

const IMPACTS: Record<ThrowableId, (hit: Hit) => number> = {
  poop(hit) {
    const ms = 2800;
    splat(hit, ms, { color: '#6b3d1c', shade: '#4a2810', size: 1.05, drips: 2 });
    particles(hit, { count: 10, colors: ['#6b3d1c', '#8a5228'], size: 0.09, reach: 0.9 });
    shake(hit.avatar, 6, 450);
    flies(hit, 2, 300, ms - 300);
    return ms;
  },

  tomato(hit) {
    const ms = 2600;
    splat(hit, ms, { color: '#e1261c', shade: '#a8140c', size: 1.1, drips: 3, seeds: '#f6d36b' });
    particles(hit, { count: 12, colors: ['#e1261c', '#ff4b3a', '#b5170e'], size: 0.08, reach: 1 });
    shake(hit.avatar, 5, 400);
    return ms;
  },

  egg(hit) {
    const ms = 2600;
    splat(hit, ms, { color: '#fffbea', shade: '#efe6c6', size: 1.05, drips: 1, yolk: '#ffb300' });
    shards(hit, 7);
    shake(hit.avatar, 4, 350);
    return ms;
  },

  fish(hit) {
    const ms = 1700;
    const fish = sticker(hit, stillSrc('fish'), 0.85);
    fish.animate(
      [
        { transform: 'translate(-50%, -50%) rotate(-60deg) scale(1.1)', opacity: 1 },
        { transform: 'translate(-50%, -50%) rotate(28deg) scale(1)', opacity: 1, offset: 0.16 },
        { transform: 'translate(-50%, -40%) rotate(10deg) scale(1)', opacity: 1, offset: 0.4 },
        { transform: `translate(-30%, ${hit.s * 0.9}px) rotate(200deg) scale(0.8)`, opacity: 0 },
      ],
      { duration: 1100, easing: 'cubic-bezier(.3,.1,.6,1)', fill: 'forwards' },
    );
    particles(hit, { count: 14, colors: ['#5ec8ff', '#b9ecff', '#2a9be0'], size: 0.07, reach: 1.1, round: true });
    hit.avatar?.animate(
      [
        { transform: 'rotate(0deg)' },
        { transform: 'rotate(-16deg) translateX(-6px)', offset: 0.18 },
        { transform: 'rotate(9deg) translateX(3px)', offset: 0.45 },
        { transform: 'rotate(-3deg)', offset: 0.75 },
        { transform: 'rotate(0deg)' },
      ],
      { duration: 560, easing: 'ease-out' },
    );
    return ms;
  },

  bomb(hit) {
    const ms = 2600;
    flash(hit, 'rgba(255, 196, 64, 0.95)', 2.6, 520);
    const boom = image(hit, animatedSrc('fx-boom'), 1.9);
    boom.animate(
      [
        { transform: 'translate(-50%, -50%) scale(0.4)', opacity: 1 },
        { transform: 'translate(-50%, -50%) scale(1.1)', opacity: 1, offset: 0.25 },
        { transform: 'translate(-50%, -50%) scale(1.15)', opacity: 1, offset: 0.75 },
        { transform: 'translate(-50%, -50%) scale(1.25)', opacity: 0 },
      ],
      { duration: 1100, easing: 'ease-out', fill: 'forwards' },
    );
    smoke(hit, 7);
    particles(hit, { count: 10, colors: ['#2b2b2b', '#5a4a3a', '#ff8a2a'], size: 0.06, reach: 1.4 });
    shake(hit.avatar, 10, 650);
    hit.avatar?.animate(
      [
        { filter: 'brightness(1)' },
        { filter: 'brightness(0.2) sepia(0.6) saturate(0.4)', offset: 0.08 },
        { filter: 'brightness(0.3) sepia(0.6) saturate(0.4)', offset: 0.7 },
        { filter: 'brightness(1)' },
      ],
      { duration: 2400, easing: 'ease-in' },
    );
    return ms;
  },

  beer(hit) {
    const ms = 1900;
    const mugs = sticker(hit, stillSrc('beer'), 0.95);
    mugs.animate(
      [
        { transform: 'translate(-50%, -50%) scale(0.2) rotate(0deg)', opacity: 0 },
        { transform: 'translate(-50%, -50%) scale(1.2) rotate(-12deg)', opacity: 1, offset: 0.12 },
        { transform: 'translate(-50%, -50%) scale(1) rotate(10deg)', opacity: 1, offset: 0.24 },
        { transform: 'translate(-50%, -50%) scale(1) rotate(-6deg)', opacity: 1, offset: 0.36 },
        { transform: 'translate(-50%, -50%) scale(1) rotate(0deg)', opacity: 1, offset: 0.8 },
        { transform: 'translate(-50%, -70%) scale(0.9) rotate(0deg)', opacity: 0 },
      ],
      { duration: ms, easing: 'ease-out', fill: 'forwards' },
    );
    flash(hit, 'rgba(255, 214, 92, 0.7)', 1.8, 420);
    particles(hit, { count: 14, colors: ['#fffaf0', '#ffe9a8', '#f5b62a'], size: 0.07, reach: 1, up: true, round: true });
    return ms;
  },

  rose(hit) {
    const ms = 2500;
    const rose = sticker(hit, stillSrc('rose'), 0.8);
    rose.animate(
      [
        { transform: 'translate(-50%, -50%) scale(1.5) rotate(-35deg)', opacity: 0 },
        { transform: 'translate(-50%, -50%) scale(1) rotate(-10deg)', opacity: 1, offset: 0.12 },
        { transform: 'translate(-50%, -50%) scale(1.05) rotate(-6deg)', opacity: 1, offset: 0.5 },
        { transform: 'translate(-50%, -50%) scale(1) rotate(-10deg)', opacity: 1, offset: 0.8 },
        { transform: 'translate(-50%, -50%) scale(0.9) rotate(-10deg)', opacity: 0 },
      ],
      { duration: ms, easing: 'ease-out', fill: 'forwards' },
    );
    petals(hit, 9);
    hearts(hit, 3, 200);
    return ms;
  },

  kiss(hit) {
    const ms = 2600;
    const lips = sticker(hit, stillSrc('kiss'), 0.62);
    lips.style.left = `${hit.s * 0.16}px`;
    lips.style.top = `${hit.s * 0.06}px`;
    lips.animate(
      [
        { transform: 'translate(-50%, -50%) scale(2.4) rotate(-14deg)', opacity: 0 },
        { transform: 'translate(-50%, -50%) scale(0.95) rotate(-14deg)', opacity: 1, offset: 0.08 },
        { transform: 'translate(-50%, -50%) scale(1) rotate(-14deg)', opacity: 0.95, offset: 0.8 },
        { transform: 'translate(-50%, -50%) scale(1) rotate(-14deg)', opacity: 0 },
      ],
      { duration: ms, easing: 'ease-in', fill: 'forwards' },
    );
    flash(hit, 'rgba(255, 92, 160, 0.55)', 1.7, 450);
    hearts(hit, 3, 250);
    return ms;
  },
};

// --------------------------------------------------------------- pieces --

/** A piece of the effect, centred on the picture. */
function piece(hit: Hit, tag: 'div' | 'img', size: number): HTMLElement {
  const el = document.createElement(tag);
  el.className = 'fx-piece';
  el.style.width = `${size}px`;
  el.style.height = `${size}px`;
  hit.layer.appendChild(el);
  return el;
}

function image(hit: Hit, src: string, scale: number): HTMLImageElement {
  const img = piece(hit, 'img', hit.s * scale) as HTMLImageElement;
  img.src = src;
  img.alt = '';
  img.draggable = false;
  return img;
}

/** The thrown thing itself, staying a moment where it landed. */
function sticker(hit: Hit, src: string, scale: number): HTMLImageElement {
  const img = image(hit, src, scale);
  img.style.filter = 'drop-shadow(0 3px 4px rgb(0 0 0 / 45%))';
  return img;
}

interface SplatStyle {
  color: string;
  shade: string;
  /** Across the picture: 1 covers it. */
  size: number;
  drips: number;
  /** Little seeds dotted over it (a tomato). */
  seeds?: string;
  /** A yolk in the middle (an egg). */
  yolk?: string;
}

/**
 * A splat over the picture: a lumpy blob with droplets round it, a darker patch or two and
 * a wet shine, slapped on, left to drip, then faded.
 */
function splat(hit: Hit, ms: number, style: SplatStyle): void {
  const size = hit.s * style.size * 1.25;
  const svg = document.createElementNS(SVG, 'svg');
  svg.setAttribute('viewBox', '-50 -50 100 100');
  svg.classList.add('fx-piece');
  svg.style.width = `${size}px`;
  svg.style.height = `${size}px`;
  svg.style.overflow = 'visible';

  const add = (tag: string, attrs: Record<string, string | number>) => {
    const el = document.createElementNS(SVG, tag);
    for (const [k, v] of Object.entries(attrs)) el.setAttribute(k, String(v));
    svg.appendChild(el);
    return el;
  };

  add('path', { d: blob(0, 0, 30, 13, 0.45), fill: style.color });
  // Droplets thrown clear of the blob.
  for (let i = 0; i < 7; i++) {
    const a = rand(0, Math.PI * 2);
    const d = rand(32, 46);
    add('circle', { cx: Math.cos(a) * d, cy: Math.sin(a) * d, r: rand(1.8, 4.2), fill: style.color });
  }
  if (style.yolk) {
    add('path', { d: blob(rand(-3, 3), rand(-3, 3), 13, 9, 0.18), fill: style.yolk });
    add('ellipse', { cx: -4, cy: -5, rx: 4, ry: 2.6, fill: '#fff', opacity: 0.6 });
  } else {
    add('path', { d: blob(rand(-8, 8), rand(-6, 10), 12, 9, 0.5), fill: style.shade, opacity: 0.85 });
  }
  if (style.seeds) {
    for (let i = 0; i < 9; i++) {
      add('ellipse', {
        cx: rand(-20, 20), cy: rand(-18, 18), rx: 1.6, ry: 2.6, fill: style.seeds,
        transform: `rotate(${rand(0, 180)})`,
      });
    }
  }
  // The shine of something wet.
  add('ellipse', { cx: -11, cy: -13, rx: 9, ry: 4.5, fill: '#fff', opacity: 0.32, transform: 'rotate(-30 -11 -13)' });

  hit.layer.appendChild(svg);
  svg.animate(
    [
      { transform: 'translate(-50%, -50%) scale(0.2)', opacity: 0.9 },
      { transform: 'translate(-50%, -50%) scale(1.14, 1.05)', opacity: 1, offset: 0.06 },
      { transform: 'translate(-50%, -50%) scale(1)', opacity: 1, offset: 0.1 },
      { transform: 'translate(-50%, -48%) scale(1, 1.02)', opacity: 1, offset: 0.8 },
      { transform: 'translate(-50%, -46%) scale(1, 1.03)', opacity: 0 },
    ],
    { duration: ms, easing: 'ease-out', fill: 'forwards' },
  );

  for (let i = 0; i < style.drips; i++) {
    const drip = piece(hit, 'div', 0);
    const w = hit.s * rand(0.07, 0.1);
    drip.style.width = `${w}px`;
    drip.style.height = `${hit.s * rand(0.3, 0.5)}px`;
    drip.style.left = `${(i - (style.drips - 1) / 2) * hit.s * 0.28 + rand(-4, 4)}px`;
    drip.style.top = `${hit.s * 0.18}px`;
    drip.style.borderRadius = `${w / 2}px ${w / 2}px ${w}px ${w}px`;
    drip.style.background = style.yolk && i === 0 ? style.yolk : style.color;
    drip.style.transformOrigin = '50% 0';
    drip.animate(
      [
        { transform: 'translateX(-50%) scaleY(0)', opacity: 1 },
        { transform: 'translateX(-50%) scaleY(0)', opacity: 1, offset: 0.12 },
        { transform: 'translateX(-50%) scaleY(1)', opacity: 1, offset: 0.7 },
        { transform: 'translateX(-50%) translateY(6px) scaleY(1.1)', opacity: 0 },
      ],
      { duration: ms, easing: 'ease-in', fill: 'forwards' },
    );
  }
}

interface Spray {
  count: number;
  colors: string[];
  /** Each bit's size, as a share of the picture. */
  size: number;
  /** How far they fly, in pictures. */
  reach: number;
  /** Thrown upward like foam rather than outward. */
  up?: boolean;
  round?: boolean;
}

/** Bits flying off the seat and falling away. */
function particles(hit: Hit, spray: Spray): void {
  for (let i = 0; i < spray.count; i++) {
    const size = hit.s * spray.size * rand(0.6, 1.3);
    const bit = piece(hit, 'div', size);
    bit.style.background = spray.colors[i % spray.colors.length];
    bit.style.borderRadius = spray.round || i % 2 ? '50%' : '40% 60% 55% 45%';
    const a = spray.up ? rand(-Math.PI * 0.9, -Math.PI * 0.1) : rand(0, Math.PI * 2);
    const reach = hit.s * spray.reach * rand(0.55, 1);
    path(bit, Math.cos(a) * reach, Math.sin(a) * reach, hit.s * 0.9, rand(650, 950), rand(-200, 200));
  }
}

/** Shell bits from an egg, falling. */
function shards(hit: Hit, count: number): void {
  for (let i = 0; i < count; i++) {
    const size = hit.s * rand(0.1, 0.16);
    const bit = piece(hit, 'div', size);
    bit.style.background = i % 2 ? '#f4e7c9' : '#e9d6ad';
    bit.style.clipPath = 'polygon(50% 0, 100% 70%, 20% 100%)';
    const a = rand(-Math.PI, 0);
    path(bit, Math.cos(a) * hit.s * 0.7, Math.sin(a) * hit.s * 0.5, hit.s * 1.4, rand(800, 1100), rand(-360, 360));
  }
}

/** Petals drifting down past the seat. */
function petals(hit: Hit, count: number): void {
  for (let i = 0; i < count; i++) {
    const size = hit.s * rand(0.1, 0.15);
    const petal = piece(hit, 'div', size);
    petal.style.height = `${size * 0.7}px`;
    petal.style.background = i % 3 ? '#e2264d' : '#ff5c7a';
    petal.style.borderRadius = '70% 0 70% 0';
    const x = rand(-0.7, 0.7) * hit.s;
    const sway = rand(10, 18);
    petal.animate(
      [
        { transform: `translate(calc(-50% + ${x}px), ${-hit.s * 0.3}px) rotate(0deg)`, opacity: 0 },
        { transform: `translate(calc(-50% + ${x + sway}px), ${hit.s * 0.1}px) rotate(90deg)`, opacity: 1, offset: 0.3 },
        { transform: `translate(calc(-50% + ${x - sway}px), ${hit.s * 0.5}px) rotate(200deg)`, opacity: 1, offset: 0.65 },
        { transform: `translate(calc(-50% + ${x}px), ${hit.s * 0.9}px) rotate(300deg)`, opacity: 0 },
      ],
      { duration: rand(1500, 2100), delay: i * 90, easing: 'ease-in-out', fill: 'both' },
    );
  }
}

/** Hearts rising off the seat. */
function hearts(hit: Hit, count: number, delay: number): void {
  for (let i = 0; i < count; i++) {
    const heart = image(hit, animatedSrc('fx-heart'), rand(0.3, 0.4));
    const x = (i - (count - 1) / 2) * hit.s * 0.38 + rand(-6, 6);
    heart.animate(
      [
        { transform: `translate(calc(-50% + ${x}px), -20%) scale(0.4)`, opacity: 0 },
        { transform: `translate(calc(-50% + ${x}px), -80%) scale(1)`, opacity: 1, offset: 0.25 },
        { transform: `translate(calc(-50% + ${x * 1.3}px), ${-hit.s * 1.1}px) scale(1)`, opacity: 0 },
      ],
      { duration: 1500, delay: delay + i * 180, easing: 'ease-out', fill: 'both' },
    );
  }
}

/** A couple of flies buzzing round a seat that has been hit with something nasty. */
function flies(hit: Hit, count: number, delay: number, duration: number): void {
  for (let i = 0; i < count; i++) {
    const fly = image(hit, animatedSrc('fx-fly'), 0.3);
    const r = hit.s * (0.5 + i * 0.12);
    const frames: Keyframe[] = [];
    const turns = 2.2;
    for (let k = 0; k <= 24; k++) {
      const t = k / 24;
      const a = (i ? Math.PI : 0) + t * turns * Math.PI * 2 * (i ? -1 : 1);
      // A lopsided loop over the head, never quite the same twice.
      const x = Math.cos(a) * r;
      const y = Math.sin(a * 2) * r * 0.35 - hit.s * 0.42 + Math.sin(a * 3) * 4;
      frames.push({
        transform: `translate(calc(-50% + ${x}px), calc(-50% + ${y}px)) scaleX(${Math.cos(a + Math.PI / 2) > 0 ? 1 : -1})`,
        opacity: t < 0.06 || t > 0.94 ? 0 : 1,
      });
    }
    fly.animate(frames, { duration, delay: delay + i * 120, easing: 'linear', fill: 'both' });
  }
}

/** Grey puffs rolling out from a blast. */
function smoke(hit: Hit, count: number): void {
  for (let i = 0; i < count; i++) {
    const puff = piece(hit, 'div', hit.s * rand(0.45, 0.7));
    puff.style.borderRadius = '50%';
    puff.style.background = 'radial-gradient(circle, rgb(120 120 120 / 85%) 0%, rgb(70 70 70 / 55%) 55%, transparent 72%)';
    const a = (i / count) * Math.PI * 2 + rand(-0.3, 0.3);
    const d = hit.s * rand(0.5, 0.85);
    puff.animate(
      [
        { transform: 'translate(-50%, -50%) scale(0.3)', opacity: 0 },
        { transform: 'translate(-50%, -50%) scale(0.8)', opacity: 0.95, offset: 0.15 },
        {
          transform: `translate(calc(-50% + ${Math.cos(a) * d}px), calc(-50% + ${Math.sin(a) * d - hit.s * 0.4}px)) scale(1.6)`,
          opacity: 0,
        },
      ],
      { duration: rand(1300, 1800), delay: 120, easing: 'ease-out', fill: 'both' },
    );
  }
}

/** A round burst of light. */
function flash(hit: Hit, color: string, scale: number, duration: number): void {
  const glow = piece(hit, 'div', hit.s * scale);
  glow.style.borderRadius = '50%';
  glow.style.background = `radial-gradient(circle, ${color} 0%, transparent 68%)`;
  glow.animate(
    [
      { transform: 'translate(-50%, -50%) scale(0.3)', opacity: 1 },
      { transform: 'translate(-50%, -50%) scale(1)', opacity: 0 },
    ],
    { duration, easing: 'ease-out', fill: 'forwards' },
  );
}

/** Knocks the picture about. */
function shake(el: HTMLElement | null, px: number, duration: number): void {
  if (!el) return;
  const frames: Keyframe[] = [];
  for (let k = 0; k <= 8; k++) {
    const fade = 1 - k / 8;
    const x = k === 8 ? 0 : (k % 2 ? -1 : 1) * px * fade;
    const y = k === 8 ? 0 : rand(-0.4, 0.4) * px * fade;
    frames.push({ transform: `translate(${x}px, ${y}px)` });
  }
  el.animate(frames, { duration, easing: 'ease-out' });
}

/** Out from the middle to (dx, dy), falling as it goes, spinning `spin` degrees, fading. */
function path(el: HTMLElement, dx: number, dy: number, fall: number, duration: number, spin: number): void {
  const frames: Keyframe[] = [];
  for (let k = 0; k <= 10; k++) {
    const t = k / 10;
    const ease = 1 - (1 - t) * (1 - t);
    frames.push({
      transform: `translate(calc(-50% + ${dx * ease}px), calc(-50% + ${dy * ease + fall * t * t}px)) rotate(${spin * t}deg)`,
      opacity: t < 0.6 ? 1 : 1 - (t - 0.6) / 0.4,
    });
  }
  el.animate(frames, { duration, easing: 'linear', fill: 'forwards' });
}

/**
 * A closed lumpy outline round (cx, cy): `lobes` bumps of radius about `r`, each a random
 * share of `rough` bigger or smaller, joined smoothly.
 */
function blob(cx: number, cy: number, r: number, lobes: number, rough: number): string {
  const points: [number, number][] = [];
  for (let i = 0; i < lobes; i++) {
    const a = (i / lobes) * Math.PI * 2 + rand(-0.15, 0.15);
    const d = r * (1 + rand(-rough, rough) * 0.6);
    points.push([cx + Math.cos(a) * d, cy + Math.sin(a) * d]);
  }
  // Through the midpoints, with each point as the control: a smooth closed curve.
  const mid = (a: [number, number], b: [number, number]) => [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2];
  const start = mid(points[points.length - 1], points[0]);
  let d = `M${start[0].toFixed(2)} ${start[1].toFixed(2)}`;
  for (let i = 0; i < points.length; i++) {
    const p = points[i];
    const m = mid(p, points[(i + 1) % points.length]);
    d += ` Q${p[0].toFixed(2)} ${p[1].toFixed(2)} ${m[0].toFixed(2)} ${m[1].toFixed(2)}`;
  }
  return d + 'Z';
}

function rand(min: number, max: number): number {
  return min + Math.random() * (max - min);
}
