import { CanvasSource, Rectangle, Texture } from 'pixi.js';

import { CARD_H, CARD_W, CardAtlas, paintCardShadow, paintChips, paintDealerButton, paintGlow } from './table-art';

/** The scene's textures, shared by every piece a renderer draws. */
export interface Textures {
  card(key: string): Texture | undefined;
  chips: Map<number, Texture>;
  dealer: Texture;
  shadow: Texture;
  glow: Texture;
  /** Diamonds and clubs drawn from the four-color frames; the scene keeps it in step. */
  fourColor: boolean;
}

interface Art {
  chips: Map<number, HTMLCanvasElement>;
  dealer: HTMLCanvasElement;
  shadow: HTMLCanvasElement;
  glow: HTMLCanvasElement;
}

let art: Art | null = null;

/** This renderer's textures, over artwork painted once and shared by every table. */
export function makeTextures(atlas: CardAtlas): Textures {
  art ??= { chips: paintChips(), dealer: paintDealerButton(), shadow: paintCardShadow(), glow: paintGlow() };
  const source = (canvas: HTMLCanvasElement) =>
    new CanvasSource({ resource: canvas, autoGenerateMipmaps: true, scaleMode: 'linear' });

  const atlasSource = source(atlas.canvas);
  const cards = new Map<string, Texture>();
  for (const [key, { x, y }] of atlas.frames) {
    cards.set(key, new Texture({ source: atlasSource, frame: new Rectangle(x, y, CARD_W, CARD_H) }));
  }
  const chips = new Map<number, Texture>();
  for (const [value, canvas] of art.chips) chips.set(value, new Texture({ source: source(canvas) }));

  return {
    card: key => cards.get(key),
    chips,
    dealer: new Texture({ source: source(art.dealer) }),
    shadow: new Texture({ source: source(art.shadow) }),
    glow: new Texture({ source: source(art.glow) }),
    fourColor: false,
  };
}
