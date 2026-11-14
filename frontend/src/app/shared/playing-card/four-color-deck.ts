import { Injectable, signal } from '@angular/core';

import { CardLike, cardImageSrc } from './playing-card.component';

/**
 * The four-color deck: diamonds blue and clubs green, the way online poker rooms print
 * them so a flush draw never hides in two suits of the same colour.
 *
 * The deck only ships red and black, so the two suits are recoloured from those images
 * on a 2D canvas. Pip cards are recoloured all over; on a court card only the corner
 * indices change, since the picture's own reds and blacks belong to its costume.
 */

export const FOUR_COLOR_SUITS: Record<string, [number, number, number]> = {
  DIAMONDS: [21, 101, 192],
  CLUBS: [27, 138, 58],
};

const COURT = new Set(['JACK', 'QUEEN', 'KING', 'J', 'Q', 'K']);

/** The corner index on a court card, as a share of the card: rank and suit pip. */
const CORNER_W = 0.125;
const CORNER_H = 0.215;
/** The card's printed border, left alone so a club's edge does not turn green. */
const EDGE = 0.012;

/** Whether the card is one the four-color deck prints differently. */
export function isFourColorCard(card: CardLike | null | undefined): boolean {
  return !!card && String(card.suit).toUpperCase() in FOUR_COLOR_SUITS;
}

/**
 * The card's image recoloured, drawn at `width` x `height` (its own size by default).
 * Returns the canvas unchanged for a suit the four-color deck keeps.
 */
export function paintFourColor(
  image: CanvasImageSource & { naturalWidth?: number; naturalHeight?: number },
  card: CardLike,
  width = image.naturalWidth ?? 0,
  height = image.naturalHeight ?? 0,
): HTMLCanvasElement {
  const canvas = document.createElement('canvas');
  canvas.width = width;
  canvas.height = height;
  const ctx = canvas.getContext('2d', { willReadFrequently: true });
  if (!ctx) throw new Error('2D canvas unavailable');
  ctx.drawImage(image, 0, 0, width, height);
  const target = FOUR_COLOR_SUITS[String(card.suit).toUpperCase()];
  if (!target) return canvas;

  const pixels = ctx.getImageData(0, 0, width, height);
  recolor(pixels.data, width, height, target, String(card.suit).toUpperCase() === 'DIAMONDS',
    COURT.has(String(card.value).toUpperCase()));
  ctx.putImageData(pixels, 0, 0);
  return canvas;
}

/**
 * Recolours ink on white in place: red ink for diamonds, black for clubs. Each pixel is
 * read as how much ink covers white -- which keeps the anti-aliased edges smooth -- and
 * repainted as that much of `target`.
 */
export function recolor(
  data: Uint8ClampedArray,
  width: number,
  height: number,
  target: [number, number, number],
  red: boolean,
  cornersOnly: boolean,
): void {
  const edgeX = Math.ceil(width * EDGE);
  const edgeY = Math.ceil(height * EDGE);
  const cornerW = width * CORNER_W;
  const cornerH = height * CORNER_H;

  for (let y = edgeY; y < height - edgeY; y++) {
    for (let x = edgeX; x < width - edgeX; x++) {
      if (cornersOnly) {
        const topLeft = x < cornerW && y < cornerH;
        const bottomRight = x >= width - cornerW && y >= height - cornerH;
        if (!topLeft && !bottomRight) continue;
      }
      const i = (y * width + x) * 4;
      if (data[i + 3] === 0) continue;
      const r = data[i];
      const g = data[i + 1];
      const b = data[i + 2];
      let ink: number;
      if (red) {
        // Red on white: red stays high while green and blue fall together.
        if (r - Math.max(g, b) < 24 || Math.abs(g - b) > 40) continue;
        ink = (255 - (g + b) / 2) / 255;
      } else {
        // Black on white: grey all the way, darker for more ink.
        if (Math.max(r, g, b) - Math.min(r, g, b) > 24) continue;
        ink = (255 - (r + g + b) / 3) / 255;
      }
      if (ink < 0.04) continue;
      data[i] = Math.round(255 + (target[0] - 255) * ink);
      data[i + 1] = Math.round(255 + (target[1] - 255) * ink);
      data[i + 2] = Math.round(255 + (target[2] - 255) * ink);
    }
  }
}

/**
 * Four-color faces for the DOM's cards, made on first use and kept as object URLs.
 * Until a face is ready -- or if it cannot be made at all -- the deck's own image shows.
 */
@Injectable({ providedIn: 'root' })
export class FourColorDeckService {
  private readonly faces = signal<ReadonlyMap<string, string>>(new Map());
  private readonly requested = new Set<string>();

  /** The four-color image for `card`, or null while it is being made or for a suit it keeps. */
  src(card: CardLike | null | undefined): string | null {
    if (!card || !isFourColorCard(card)) return null;
    const original = cardImageSrc(card);
    if (!original) return null;
    const ready = this.faces().get(original);
    if (ready) return ready;
    this.make(original, card);
    return null;
  }

  private make(original: string, card: CardLike): void {
    if (this.requested.has(original) || typeof document === 'undefined' || typeof URL.createObjectURL !== 'function') {
      return;
    }
    this.requested.add(original);
    const image = new Image();
    image.onload = () => {
      try {
        paintFourColor(image, card).toBlob(blob => {
          if (!blob) return;
          const url = URL.createObjectURL(blob);
          this.faces.update(faces => new Map(faces).set(original, url));
        });
      } catch {
        // No 2D canvas: the deck's own colours it is.
      }
    };
    image.src = original;
  }
}
