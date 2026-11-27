import { CARD_ASPECT, CARD_BACKS, CardLike, cardBackSrc, cardImageSrc } from '../../shared/playing-card/playing-card.component';
import { isFourColorCard, paintFourColor } from '../../shared/playing-card/four-color-deck';
import { CHIP_DENOMINATIONS } from './table-canvas.model';

/**
 * The canvas table's artwork, painted once per page with the 2D canvas API.
 *
 * Cards come from the same deck images the DOM cards use, scaled down into one atlas:
 * the source images are 500 px wide, and a few dozen of those uploaded at full size
 * would spend tens of megabytes of video memory on cards drawn sixty pixels wide.
 * Chips, the dealer button and the soft shapes are drawn from scratch.
 */

/** A card's size in the atlas: wide enough for the largest board card on a 2x screen. */
export const CARD_W = 200;
export const CARD_H = Math.round(CARD_W * CARD_ASPECT);
/** Gap round each card, so a scaled-down mip level does not bleed into its neighbour. */
const CARD_PAD = 8;
const ATLAS_COLUMNS = 9;

const RANKS = ['TWO', 'THREE', 'FOUR', 'FIVE', 'SIX', 'SEVEN', 'EIGHT', 'NINE', 'TEN', 'JACK', 'QUEEN', 'KING', 'ACE'];
const SUITS = ['SPADES', 'HEARTS', 'DIAMONDS', 'CLUBS'];

export interface CardAtlas {
  canvas: HTMLCanvasElement;
  /** Top-left of each card in the atlas, by card key or `back:<colour>`. */
  frames: Map<string, { x: number; y: number }>;
}

let atlas: Promise<CardAtlas> | null = null;

/** The card atlas, painted on first use and shared by every table on the page. */
export function loadCardAtlas(): Promise<CardAtlas> {
  atlas ??= paintCardAtlas().catch(err => {
    atlas = null;
    throw err;
  });
  return atlas;
}

export function atlasKey(card: CardLike): string {
  return `${card.value}-${card.suit}`.toUpperCase();
}

/** A diamond or club as the four-color deck prints it. */
export function fourColorKey(card: CardLike): string {
  return '4c:' + atlasKey(card);
}

export function backKey(color: string): string {
  const match = CARD_BACKS.find(back => back.color.toLowerCase() === color.toLowerCase());
  return `back:${(match ?? CARD_BACKS[0]).color.toLowerCase()}`;
}

async function paintCardAtlas(): Promise<CardAtlas> {
  const entries: { key: string; src: string; back: boolean; recolor?: CardLike }[] = [];
  for (const suit of SUITS) {
    for (const value of RANKS) {
      const card = { suit, value };
      entries.push({ key: atlasKey(card), src: cardImageSrc(card)!, back: false });
      if (isFourColorCard(card)) {
        entries.push({ key: fourColorKey(card), src: cardImageSrc(card)!, back: false, recolor: card });
      }
    }
  }
  for (const back of CARD_BACKS) {
    entries.push({ key: backKey(back.color), src: cardBackSrc(back.color), back: true });
  }

  const images = await Promise.all(entries.map(entry => loadImage(entry.src)));

  const cellW = CARD_W + CARD_PAD * 2;
  const cellH = CARD_H + CARD_PAD * 2;
  const canvas = document.createElement('canvas');
  canvas.width = cellW * ATLAS_COLUMNS;
  canvas.height = cellH * Math.ceil(entries.length / ATLAS_COLUMNS);
  const ctx = canvas.getContext('2d');
  if (!ctx) throw new Error('2D canvas unavailable');
  ctx.imageSmoothingQuality = 'high';

  const frames = new Map<string, { x: number; y: number }>();
  entries.forEach((entry, i) => {
    const x = (i % ATLAS_COLUMNS) * cellW + CARD_PAD;
    const y = Math.floor(i / ATLAS_COLUMNS) * cellH + CARD_PAD;
    paintCard(ctx, entry.recolor ? paintFourColor(images[i], entry.recolor) : images[i], x, y, entry.back);
    frames.set(entry.key, { x, y });
  });
  return { canvas, frames };
}

/** One card: white stock with rounded corners, the art over it, and a hairline edge. */
function paintCard(
  ctx: CanvasRenderingContext2D,
  image: HTMLImageElement | HTMLCanvasElement,
  x: number,
  y: number,
  back: boolean,
): void {
  const radius = CARD_W * 0.06;
  ctx.save();
  roundRect(ctx, x, y, CARD_W, CARD_H, radius);
  ctx.clip();
  ctx.fillStyle = '#fff';
  ctx.fillRect(x, y, CARD_W, CARD_H);
  if (back) {
    // A back's art can be a shade taller than the faces (the red one is); cropped to the
    // same shape, as the DOM card does with object-fit: cover.
    const iw = 'naturalWidth' in image ? image.naturalWidth : image.width;
    const ih = 'naturalHeight' in image ? image.naturalHeight : image.height;
    const scale = Math.max(CARD_W / iw, CARD_H / ih);
    const w = iw * scale;
    const h = ih * scale;
    ctx.drawImage(image, x + (CARD_W - w) / 2, y + (CARD_H - h) / 2, w, h);
  } else {
    ctx.drawImage(image, x, y, CARD_W, CARD_H);
  }
  // A faint sheen, so the card reads as card stock rather than a flat picture.
  const sheen = ctx.createLinearGradient(x, y, x + CARD_W, y + CARD_H);
  sheen.addColorStop(0, 'rgba(255,255,255,0.22)');
  sheen.addColorStop(0.38, 'rgba(255,255,255,0)');
  sheen.addColorStop(0.7, 'rgba(0,0,0,0)');
  sheen.addColorStop(1, 'rgba(0,0,0,0.06)');
  ctx.fillStyle = sheen;
  ctx.fillRect(x, y, CARD_W, CARD_H);
  ctx.restore();

  ctx.save();
  roundRect(ctx, x + 0.75, y + 0.75, CARD_W - 1.5, CARD_H - 1.5, radius);
  ctx.strokeStyle = 'rgba(0,0,0,0.22)';
  ctx.lineWidth = 1.5;
  ctx.stroke();
  ctx.restore();
}

function loadImage(src: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const image = new Image();
    image.decoding = 'async';
    image.onload = () => resolve(image);
    image.onerror = () => reject(new Error(`Could not load ${src}`));
    image.src = src;
  });
}

// ------------------------------------------------------------------- chips --

/** Chip artwork geometry, in texture pixels: a disc seen from above at an angle. */
export const CHIP = {
  width: 96,
  rx: 44,
  ry: 25,
  /** Thickness of one chip's edge; also how far each chip in a stack sits above the last. */
  edge: 14,
  pad: 4,
} as const;
export const CHIP_HEIGHT = CHIP.pad * 2 + CHIP.ry * 2 + CHIP.edge;
/** Where the centre of a chip's top face is, as a fraction of the texture's height. */
export const CHIP_FACE_Y = (CHIP.pad + CHIP.ry) / CHIP_HEIGHT;

/** Face and stripe colours by denomination: the familiar casino set, in Stake's tones. */
const CHIP_COLOURS: Record<number, [face: string, stripe: string]> = {
  1: ['#e9edf1', '#3b82f6'],
  5: ['#e5484d', '#ffffff'],
  25: ['#1fb83a', '#ffffff'],
  100: ['#2a2e35', '#ffffff'],
  500: ['#8a2be2', '#ffffff'],
  1_000: ['#f5c542', '#3b2a05'],
  5_000: ['#ff8a3d', '#ffffff'],
  25_000: ['#ff5fa2', '#ffffff'],
  100_000: ['#00b8c8', '#ffffff'],
  500_000: ['#6d4cff', '#ffe27a'],
  1_000_000: ['#b8892a', '#fff4cf'],
};

/** One chip texture per denomination, keyed by value. */
export function paintChips(): Map<number, HTMLCanvasElement> {
  const chips = new Map<number, HTMLCanvasElement>();
  for (const value of CHIP_DENOMINATIONS) {
    const [face, stripe] = CHIP_COLOURS[value];
    chips.set(value, paintChip(face, stripe));
  }
  return chips;
}

function paintChip(face: string, stripe: string): HTMLCanvasElement {
  const { width, rx, ry, edge, pad } = CHIP;
  const canvas = sized(width, CHIP_HEIGHT);
  const ctx = canvas.getContext('2d')!;
  const cx = width / 2;
  const cy = pad + ry;

  // The edge: the lower half of the disc, dropped by its thickness.
  ctx.fillStyle = shade(face, -0.38);
  ctx.beginPath();
  ctx.ellipse(cx, cy + edge, rx, ry, 0, 0, Math.PI);
  ctx.lineTo(cx - rx, cy);
  ctx.ellipse(cx, cy, rx, ry, 0, Math.PI, 0, true);
  ctx.closePath();
  ctx.fill();

  // Stripes round the edge, foreshortened towards the sides.
  ctx.fillStyle = stripe;
  ctx.globalAlpha = 0.9;
  for (let k = 0; k < 6; k++) {
    const a = ((k + 0.5) / 6) * Math.PI;
    const half = 0.11;
    const x1 = cx + rx * Math.cos(a - half);
    const x2 = cx + rx * Math.cos(a + half);
    const y1 = cy + ry * Math.sin(a - half);
    const y2 = cy + ry * Math.sin(a + half);
    ctx.beginPath();
    ctx.moveTo(x1, y1 + 1);
    ctx.lineTo(x2, y2 + 1);
    ctx.lineTo(x2, y2 + edge - 1);
    ctx.lineTo(x1, y1 + edge - 1);
    ctx.closePath();
    ctx.fill();
  }
  ctx.globalAlpha = 1;

  // The top face.
  ctx.fillStyle = face;
  ctx.beginPath();
  ctx.ellipse(cx, cy, rx, ry, 0, 0, Math.PI * 2);
  ctx.fill();

  // Inlaid dashes round the rim of the face.
  ctx.fillStyle = stripe;
  for (let k = 0; k < 6; k++) {
    const a = (k / 6) * Math.PI * 2 + Math.PI / 12;
    const half = 0.17;
    const outer = 0.97;
    const inner = 0.74;
    ctx.beginPath();
    ctx.moveTo(cx + rx * outer * Math.cos(a - half), cy + ry * outer * Math.sin(a - half));
    ctx.ellipse(cx, cy, rx * outer, ry * outer, 0, a - half, a + half);
    ctx.lineTo(cx + rx * inner * Math.cos(a + half), cy + ry * inner * Math.sin(a + half));
    ctx.ellipse(cx, cy, rx * inner, ry * inner, 0, a + half, a - half, true);
    ctx.closePath();
    ctx.fill();
  }

  // The centre inlay, and a dashed ring round it.
  ctx.fillStyle = shade(face, 0.1);
  ctx.beginPath();
  ctx.ellipse(cx, cy, rx * 0.56, ry * 0.56, 0, 0, Math.PI * 2);
  ctx.fill();
  ctx.strokeStyle = stripe;
  ctx.globalAlpha = 0.65;
  ctx.lineWidth = 2;
  ctx.setLineDash([4, 4]);
  ctx.beginPath();
  ctx.ellipse(cx, cy, rx * 0.56, ry * 0.56, 0, 0, Math.PI * 2);
  ctx.stroke();
  ctx.setLineDash([]);
  ctx.globalAlpha = 1;

  // Light from the top left, and a dark hairline round the whole chip.
  const light = ctx.createRadialGradient(cx - rx * 0.4, cy - ry * 0.6, 0, cx - rx * 0.4, cy - ry * 0.6, rx * 1.2);
  light.addColorStop(0, 'rgba(255,255,255,0.32)');
  light.addColorStop(1, 'rgba(255,255,255,0)');
  ctx.fillStyle = light;
  ctx.beginPath();
  ctx.ellipse(cx, cy, rx, ry, 0, 0, Math.PI * 2);
  ctx.fill();

  ctx.strokeStyle = 'rgba(0,0,0,0.35)';
  ctx.lineWidth = 1.5;
  ctx.beginPath();
  ctx.ellipse(cx, cy, rx, ry, 0, 0, Math.PI * 2);
  ctx.stroke();
  ctx.beginPath();
  ctx.ellipse(cx, cy + edge, rx, ry, 0, 0, Math.PI);
  ctx.stroke();

  return canvas;
}

// ---------------------------------------------------------------- the rest --

/** The dealer button: an ivory puck with a D on it. Drawn at 4x for a 20px button. */
export function paintDealerButton(): HTMLCanvasElement {
  const size = 96;
  const canvas = sized(size, size);
  const ctx = canvas.getContext('2d')!;
  const c = size / 2;
  const r = size / 2 - 10;

  ctx.save();
  ctx.shadowColor = 'rgba(0,0,0,0.55)';
  ctx.shadowBlur = 8;
  ctx.shadowOffsetY = 3;
  const body = ctx.createRadialGradient(c - r * 0.25, c - r * 0.3, r * 0.1, c, c, r);
  body.addColorStop(0, '#ffffff');
  body.addColorStop(1, '#cfd6dc');
  ctx.fillStyle = body;
  ctx.beginPath();
  ctx.arc(c, c, r, 0, Math.PI * 2);
  ctx.fill();
  ctx.restore();

  ctx.strokeStyle = '#9aa6b0';
  ctx.lineWidth = 7;
  ctx.beginPath();
  ctx.arc(c, c, r - 3.5, 0, Math.PI * 2);
  ctx.stroke();

  ctx.fillStyle = '#14161f';
  ctx.font = '900 40px system-ui, -apple-system, "Segoe UI", Roboto, sans-serif';
  ctx.textAlign = 'center';
  ctx.textBaseline = 'middle';
  ctx.fillText('D', c, c + 2);
  return canvas;
}

/** The card a card's shadow is painted for, in texture pixels, inside its blur margin. */
export const SHADOW_CARD = { w: 100, h: Math.round(100 * CARD_ASPECT) } as const;

/** A soft drop shadow for a card: the shadow alone, the card itself drawn off-canvas. */
export function paintCardShadow(): HTMLCanvasElement {
  const { w, h } = SHADOW_CARD;
  const blur = 14;
  const canvas = sized(w + blur * 4, h + blur * 4);
  const ctx = canvas.getContext('2d')!;
  const away = 10_000;
  ctx.shadowColor = 'rgba(0,0,0,0.6)';
  ctx.shadowBlur = blur;
  ctx.shadowOffsetX = away;
  roundRect(ctx, blur * 2 - away, blur * 2, w, h, w * 0.06);
  ctx.fill();
  return canvas;
}

/** A soft round glow, white, for tinting into sparks and halos. */
export function paintGlow(): HTMLCanvasElement {
  const size = 64;
  const canvas = sized(size, size);
  const ctx = canvas.getContext('2d')!;
  const g = ctx.createRadialGradient(size / 2, size / 2, 0, size / 2, size / 2, size / 2);
  g.addColorStop(0, 'rgba(255,255,255,1)');
  g.addColorStop(0.35, 'rgba(255,255,255,0.65)');
  g.addColorStop(1, 'rgba(255,255,255,0)');
  ctx.fillStyle = g;
  ctx.fillRect(0, 0, size, size);
  return canvas;
}

function sized(width: number, height: number): HTMLCanvasElement {
  const canvas = document.createElement('canvas');
  canvas.width = width;
  canvas.height = height;
  return canvas;
}

function roundRect(ctx: CanvasRenderingContext2D, x: number, y: number, w: number, h: number, r: number): void {
  ctx.beginPath();
  ctx.moveTo(x + r, y);
  ctx.arcTo(x + w, y, x + w, y + h, r);
  ctx.arcTo(x + w, y + h, x, y + h, r);
  ctx.arcTo(x, y + h, x, y, r);
  ctx.arcTo(x, y, x + w, y, r);
  ctx.closePath();
}

/** A hex colour lightened (amount > 0) or darkened (amount < 0). */
function shade(hex: string, amount: number): string {
  const n = parseInt(hex.slice(1), 16);
  const channel = (shift: number) => {
    const v = (n >> shift) & 0xff;
    const t = amount < 0 ? 0 : 255;
    return Math.round(v + (t - v) * Math.abs(amount));
  };
  return `rgb(${channel(16)}, ${channel(8)}, ${channel(0)})`;
}
