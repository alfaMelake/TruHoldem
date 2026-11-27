import { Container, Graphics, PerspectiveMesh, Sprite, Texture } from 'pixi.js';
import { gsap } from 'gsap';

import { CardLike } from '../../shared/playing-card/playing-card.component';
import { CHIP, CHIP_FACE_Y, SHADOW_CARD, atlasKey, backKey, fourColorKey } from './table-art';
import { Blinds, Box, betColumns, chipColumns } from './table-canvas.model';
import { Textures } from './scene-textures';

/**
 * The pieces the table scene moves about: cards and chip stacks. Each knows how to draw
 * itself; where it goes and when is the scene's business.
 */

export const GOLD = 0xf5c542;

/** Eye distance for a card turning over, in card widths; smaller turns more steeply. */
const PERSPECTIVE = 2.5;

/** Where a piece is heading, so an update that does not move it leaves it alone. */
export interface Destination {
  x: number;
  y: number;
  rotation: number;
  alpha: number;
}

/** A card: a shadow under it, and the card itself on a mount that turns it over. */
export class CardView extends Container {
  /** What the card shows now. */
  card: CardLike | null = null;
  faceUp = false;
  /** On its way off the table, and no longer any seat's. */
  leaving = false;
  dest: Destination | null = null;

  private readonly shadow: Sprite;
  private readonly flipper = new Container();
  private readonly halo: Sprite;
  /** The card itself, drawn in perspective so it can turn over in depth. */
  private readonly body = new PerspectiveMesh({ texture: Texture.EMPTY, verticesX: 6, verticesY: 6 });
  private readonly edge = new Graphics();
  private highlighted = false;
  private pending: { card: CardLike | null; faceUp: boolean } | null = null;
  private flip: gsap.core.Timeline | null = null;
  private glow: gsap.core.Timeline | null = null;
  private w = 0;
  private h = 0;
  private liftValue = 0;
  private turnValue = 0;

  /**
   * @param busy told how long each turn or glow runs, so the scene keeps rendering
   *   until it is done
   */
  constructor(
    private readonly tex: Textures,
    private backColor: string,
    private readonly busy: (seconds: number) => void,
    readonly ghost = false,
  ) {
    super();
    this.shadow = new Sprite(tex.shadow);
    this.shadow.anchor.set(0.5);
    this.halo = new Sprite(tex.glow);
    this.halo.anchor.set(0.5);
    this.halo.tint = GOLD;
    this.halo.visible = false;
    this.body.tint = ghost ? 0xd6d6d6 : 0xffffff;
    this.edge.visible = false;
    this.flipper.addChild(this.halo, this.body, this.edge);
    this.addChild(this.shadow, this.flipper);
    this.refresh();
  }

  /** What the card will show once any turn under way is done. */
  get heading(): { card: CardLike | null; faceUp: boolean } {
    return this.pending ?? { card: this.card, faceUp: this.faceUp };
  }

  /** Raised off the felt, 0 to 1: the shadow drops away and softens as it rises. */
  get lift(): number {
    return this.liftValue;
  }

  set lift(value: number) {
    this.liftValue = value;
    this.layoutShadow();
  }

  /**
   * How far the card is turned about its upright axis, in radians: 0 flat on the felt,
   * towards +-pi/2 edge on. Positive brings its right edge up towards the eye.
   */
  get turn(): number {
    return this.turnValue;
  }

  set turn(value: number) {
    this.turnValue = value;
    this.layoutBody();
  }

  fit(w: number, h: number): void {
    if (Math.abs(w - this.w) < 0.25 && Math.abs(h - this.h) < 0.25) return;
    this.w = w;
    this.h = h;
    this.layoutBody();
    this.edge
      .clear()
      .roundRect(-w / 2, -h / 2, w, h, w * 0.06)
      .stroke({ width: Math.max(2, w * 0.04), color: GOLD, alignment: 0 });
    this.layoutShadow();
  }

  place(box: Box): void {
    this.position.set(box.x, box.y);
    this.rotation = box.rotation;
    this.scale.set(1);
  }

  setBack(color: string): void {
    if (color === this.backColor) return;
    this.backColor = color;
    this.refresh();
  }

  /** Shows `card` (or the back) at once, abandoning any turn under way. */
  setCard(card: CardLike | null, faceUp: boolean): void {
    this.stopFlip();
    this.pending = null;
    this.card = card;
    this.faceUp = faceUp && card !== null;
    this.refresh();
  }

  /**
   * Turns the card over to `card` face up (or to its back), after `delay` seconds: its
   * right edge comes up towards the eye until it is edge on, and the other side comes
   * down flat with its left edge leading. It rises a touch as it goes.
   */
  flipTo(card: CardLike | null, faceUp: boolean, delay: number, duration: number): void {
    this.stopFlip();
    this.pending = { card, faceUp };
    const half = duration / 2;
    this.flip = gsap.timeline({ delay, onComplete: () => { this.flip = null; } })
      .to(this, { turn: Math.PI / 2, duration: half, ease: 'power1.in' })
      .to(this.flipper.scale, { x: 1.06, y: 1.06, duration: half, ease: 'power1.out' }, 0)
      .add(() => {
        this.applyPending();
        this.turn = -Math.PI / 2;
      })
      .to(this, { turn: 0, duration: half, ease: 'power1.out' })
      .to(this.flipper.scale, { x: 1, y: 1, duration: half, ease: 'power1.in' }, '<');
    this.busy(delay + duration);
  }

  /** Abandons a turn under way, squaring the card up again. */
  stopFlip(): void {
    this.flip?.kill();
    this.flip = null;
    this.flipper.scale.set(1);
    this.turn = 0;
  }

  /** Ends a turn, a deal and a glow where they were heading. */
  finish(): void {
    this.stopFlip();
    this.applyPending();
    this.showHighlight();
    this.lift = 0;
    this.scale.set(1);
  }

  /**
   * The winning hand's gold edge, with a soft glow that pulses as it appears -- after
   * `delay` seconds, so a hand is not called the winner before the river is out.
   */
  setHighlight(on: boolean, animate: boolean, delay = 0): void {
    if (on === this.highlighted) return;
    this.highlighted = on;
    if (!on || !animate) {
      this.showHighlight();
      return;
    }
    this.stopGlow();
    this.edge.visible = false;
    this.halo.visible = false;
    this.halo.alpha = 0;
    this.glow = gsap.timeline({ delay, onComplete: () => { this.glow = null; } })
      .add(() => {
        this.edge.visible = true;
        this.halo.visible = true;
      })
      .to(this.halo, { alpha: 0.85, duration: 0.3, ease: 'power1.out' })
      .to(this.halo, { alpha: 0.35, duration: 0.45, ease: 'sine.inOut', yoyo: true, repeat: 3 })
      .to(this.halo, { alpha: 0.45, duration: 0.3 });
    this.busy(delay + this.glow.totalDuration());
  }

  override destroy(options?: Parameters<Container['destroy']>[0]): void {
    this.stopFlip();
    this.stopGlow();
    killTweens(this, this.scale);
    super.destroy(options);
  }

  /** The highlight as it stands, at rest. */
  private showHighlight(): void {
    this.stopGlow();
    this.edge.visible = this.highlighted;
    this.halo.visible = this.highlighted;
    this.halo.alpha = 0.45;
  }

  private stopGlow(): void {
    this.glow?.kill();
    this.glow = null;
  }

  private applyPending(): void {
    if (!this.pending || this.destroyed) return;
    this.card = this.pending.card;
    this.faceUp = this.pending.faceUp && this.card !== null;
    this.pending = null;
    this.refresh();
  }

  /** Draws the side showing again: after the deck's colours are changed, say. */
  refresh(): void {
    const card = this.faceUp ? this.card : null;
    const face = card
      ? (this.tex.fourColor ? this.tex.card(fourColorKey(card)) : undefined) ?? this.tex.card(atlasKey(card))
      : undefined;
    this.body.texture = face ?? this.tex.card(backKey(this.backColor)) ?? Texture.EMPTY;
  }

  /**
   * Lays the card out at its current turn. Each side is drawn as if turned in depth: the
   * edge nearer the eye taller, the whole narrower. The gold edge and glow narrow with it.
   */
  private layoutBody(): void {
    if (!this.w) return;
    // Never quite edge on: a quad with no width has no perspective to work out.
    const turn = Math.max(-1.53, Math.min(1.53, this.turnValue));
    const cos = Math.cos(turn);
    const sin = Math.sin(turn);
    const depth = this.w * PERSPECTIVE;
    const hw = this.w / 2;
    const hh = this.h / 2;
    const near = (x: number) => depth / (depth - x * sin);
    const left = near(-hw);
    const right = near(hw);
    this.body.setCorners(
      -hw * cos * left, -hh * left,
      hw * cos * right, -hh * right,
      hw * cos * right, hh * right,
      -hw * cos * left, hh * left,
    );
    this.edge.scale.x = cos;
    this.halo.width = this.w * 1.7 * cos;
    this.halo.height = this.h * 1.45;
  }

  private layoutShadow(): void {
    if (!this.w) return;
    const lift = this.liftValue;
    // The shadow art is a card of SHADOW_CARD's size with room round it for the blur.
    const grow = 1 + lift * 0.12;
    this.shadow.width = this.w * (this.tex.shadow.width / SHADOW_CARD.w) * grow;
    this.shadow.height = this.h * (this.tex.shadow.height / SHADOW_CARD.h) * grow;
    this.shadow.position.set(this.w * 0.02 * (1 + lift * 3), this.h * (0.035 + lift * 0.12));
    this.shadow.alpha = this.ghost ? 0.15 : 0.5 - lift * 0.22;
  }
}

/**
 * Where a stack's bottom chip goes for the stack to stand on the foot of `box`: the
 * middle of that chip's face, which is what a {@link ChipStack} is placed by.
 */
export function stackFoot(box: Box, chipW: number): number {
  const scale = chipW / CHIP.width;
  return box.y + box.h / 2 - (CHIP.ry + CHIP.edge + CHIP.pad) * scale;
}

/**
 * A stack of chips standing on its origin. A pile is a column per denomination, the
 * biggest on the origin and the rest growing left; a bet is laid out as {@link betColumns}
 * says, its columns side by side across the origin, the biggest on the left.
 */
export class ChipStack extends Container {
  amount = 0;
  /** The amount the stack is heading for, while chips are still in the air. */
  target = 0;
  leaving = false;
  dest: Destination | null = null;
  private chipW = 0;

  /** @param bet for a bet's stack, the table's blinds, which are drawn as red chips */
  constructor(
    private readonly tex: Textures,
    private readonly perColumn: number,
    private readonly maxColumns: number,
    private readonly bet: Blinds | null = null,
  ) {
    super();
  }

  setAmount(amount: number, chipW: number): void {
    if (this.destroyed) return;
    if (amount === this.amount && Math.abs(chipW - this.chipW) < 0.25) return;
    this.amount = amount;
    this.chipW = chipW;
    for (const child of this.removeChildren()) child.destroy();

    const scale = chipW / CHIP.width;
    const step = CHIP.edge * scale;
    const columns = this.bet
      ? betColumns(amount, this.bet, this.perColumn)
      : chipColumns(amount, this.perColumn, this.maxColumns);
    // Where the first column stands, in columns from the origin.
    const first = this.bet ? -(columns.length - 1) / 2 : 0;
    const across = this.bet ? 1 : -1;
    columns.forEach((column, i) => {
      column.forEach((value, j) => {
        const chip = new Sprite(this.tex.chips.get(value));
        chip.anchor.set(0.5, CHIP_FACE_Y);
        chip.scale.set(scale);
        // A chip or two sits a touch off true, as in a real stack -- the same each time,
        // so the stack does not shuffle whenever it is redrawn.
        chip.x = (first + across * i) * chipW * 0.96 + (((i * 7 + j * 13) % 5) - 2) * chipW * 0.012;
        chip.y = -j * step;
        this.addChild(chip);
      });
    });
  }

  override destroy(options?: Parameters<Container['destroy']>[0]): void {
    killTweens(this, this.scale);
    super.destroy(options);
  }
}

/**
 * Stops every tween of each target, including tweens that have not started yet.
 *
 * Each target is killed on its own. Given `[card, card.scale]` together, GSAP only stops a
 * tween that has not started if it animates both, so a deal still waiting on its delay
 * would carry on and move a card that has since been destroyed.
 */
export function killTweens(...targets: object[]): void {
  for (const target of targets) gsap.killTweensOf(target);
}

export function destroyOnce(node: Container): void {
  if (!node.destroyed) node.destroy({ children: true });
}
