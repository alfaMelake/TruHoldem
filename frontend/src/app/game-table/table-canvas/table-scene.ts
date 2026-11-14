import { Application, Container, Graphics, Sprite } from 'pixi.js';
import { gsap } from 'gsap';

import { CardLike } from '../../shared/playing-card/playing-card.component';
import { loadCardAtlas } from './table-art';
import { Box, SceneAnchors, SceneSeat, SceneState, cardKey } from './table-canvas.model';
import { CardView, ChipStack, Destination, GOLD, destroyOnce, killTweens } from './scene-pieces';
import { Textures, makeTextures } from './scene-textures';

/**
 * The table's moving parts, drawn with Pixi: cards dealt, turned and thrown in, chips
 * bet, swept into the pot and pushed to the winner, the dealer button, the turn clock
 * and the win. Loaded on demand by the table canvas component; nothing else imports it,
 * so Pixi stays out of the main bundle and out of Jest.
 *
 * Each {@link TableScene.update} is the whole table as it now is. The scene works out
 * what changed since the last one and animates the difference, so it never has to be
 * told what happened -- the same way the DOM table is simply re-rendered from state.
 */

const TURN = 0x8a2be2;
const URGENT = 0xe5484d;

/** How long a card takes from the middle of the table to its seat. */
const DEAL_FLIGHT = 0.42;
/** Seconds between one card leaving the deck and the next. */
const DEAL_GAP = 0.09;
const FLIP = 0.26;
/** Seconds between the flop's cards turning over, left to right. */
const FLOP_STAGGER = 0.27;
/** Bets gather in the middle of the table, then go into the pot together. */
const GATHER = 0.3;
const GATHER_HOLD = 0.08;
const INTO_POT = 0.2;
/** Seconds swept chips take to reach the pot. */
const SWEEP = GATHER + GATHER_HOLD + INTO_POT;
/** The won pot: from the pile to the middle, then across to the winner. */
const PUSH_GATHER = 0.2;
const PUSH_FLIGHT = 0.45;
/** Opacity of a rabbit-hunt card, as the DOM draws it. */
const GHOST_ALPHA = 0.55;

/** A moment after the pot lands for the win to be seen before the table moves on. */
const WIN_BEAT = 0.8;
/** A pot this many big blinds or more is won with a shower of sparks. */
const BIG_POT_BLINDS = 40;

/** What to animate. Off, a kind of piece is put straight where it belongs. */
export interface SceneMotion {
  cards: boolean;
  chips: boolean;
}

export interface TableSceneOptions {
  /** The GPU took the context away; the DOM table takes over. */
  onContextLost: () => void;
}

interface Hand {
  hand: number | null;
  views: CardView[];
}

interface Dealt {
  view: CardView;
  box: Box;
  seat: SceneSeat;
  index: number;
  card: CardLike | null;
}

/** A board card on its way in; `from` is where it starts, under the card before it. */
interface Incoming {
  view: CardView;
  box: Box;
  index: number;
  from: Box;
}

/** A winner's ring, remembering the picture size it was drawn for. */
type GlowRing = Graphics & { drawnFor?: number };

type Discard = 'muck' | 'collect' | 'fade';

// ------------------------------------------------------------------- scene --

export class TableScene {
  /** Paints the art (once a page) and starts a renderer on a new canvas inside `host`. */
  static async create(host: HTMLElement, options: TableSceneOptions): Promise<TableScene> {
    const atlas = await loadCardAtlas();
    const app = new Application();
    await app.init({
      backgroundAlpha: 0,
      antialias: true,
      autoDensity: true,
      resolution: Math.min(window.devicePixelRatio || 1, 2),
      autoStart: false,
      sharedTicker: false,
      preference: 'webgl',
      width: Math.max(1, host.clientWidth),
      height: Math.max(1, host.clientHeight),
    });
    host.appendChild(app.canvas);
    return new TableScene(app, makeTextures(atlas), options);
  }

  private readonly potLayer = new Container();
  private readonly betLayer = new Container();
  private readonly boardLayer = new Container();
  private readonly holeLayer = new Container();
  private readonly dealerLayer = new Container();
  private readonly ring = new Graphics();
  private readonly winLayer = new Container();
  private readonly flyLayer = new Container();
  private readonly fxLayer = new Container();

  private prev: SceneState | null = null;
  private anchors: SceneAnchors | null = null;

  private readonly board = new Map<string, CardView>();
  private readonly hands = new Map<string, Hand>();
  private readonly bets = new Map<string, ChipStack>();
  private readonly pile: ChipStack;
  /** The pile catching up with chips still being swept in. */
  private pileCall: gsap.core.Tween | null = null;
  /** The pot on its way to the winners, once the last bets have been swept in. */
  private pushCall: gsap.core.Tween | null = null;
  /** The pot's label as last seen; it is gone from the DOM once the pot is pushed. */
  private lastPot: Box | null = null;
  private readonly dealer: Sprite;
  /** The gold ring round each seat that won the hand, until the next one is dealt. */
  private readonly glows = new Map<string, GlowRing>();

  private turnId: string | null = null;
  private turnProgress: number | null = null;
  /** The clock as drawn, eased towards the server's figure between its updates. */
  private readonly ringValue = { v: 0 };
  private ringKey = '';

  /** Every animation the scene has started and not yet seen finish. */
  private readonly anims = new Set<gsap.core.Animation>();

  /** The table's big blind, which sizes a pot worth celebrating. */
  private bigBlind = 0;
  private running = true;
  private dirty = true;
  private busyUntil = 0;
  private destroyed = false;

  private constructor(
    private readonly app: Application,
    private readonly tex: Textures,
    private readonly options: TableSceneOptions,
  ) {
    this.pile = new ChipStack(tex, 8, 4);
    this.potLayer.addChild(this.pile);

    this.dealer = new Sprite(tex.dealer);
    this.dealer.anchor.set(0.5);
    this.dealer.visible = false;
    this.dealerLayer.addChild(this.dealer);

    // The clock goes round the picture, under the cards a seat holds over it.
    app.stage.addChild(
      this.potLayer,
      this.betLayer,
      this.ring,
      this.winLayer,
      this.boardLayer,
      this.holeLayer,
      this.dealerLayer,
      this.flyLayer,
      this.fxLayer,
    );

    app.canvas.addEventListener('webglcontextlost', this.onContextLost);
    gsap.ticker.add(this.frame);
  }

  // ---------------------------------------------------------------- public --

  /**
   * Brings the canvas to `state`, laid out at `anchors`. With `animate` off -- the first
   * draw, a resize, a table brought back on screen, reduced motion -- everything is put
   * straight where it belongs.
   */
  update(state: SceneState, anchors: SceneAnchors, motion: SceneMotion | boolean): number {
    if (this.destroyed) return 0;
    const prev = this.prev;
    const wants = typeof motion === 'boolean' ? { cards: motion, chips: motion } : motion;
    const cards = wants.cards && prev !== null;
    const chips = wants.chips && prev !== null;
    if (!cards && !chips) this.settle();

    this.resize(anchors.width, anchors.height);
    this.anchors = anchors;
    if (anchors.pot) this.lastPot = anchors.pot;
    this.bigBlind = state.bigBlind;
    if (state.fourColor !== this.tex.fourColor) {
      this.tex.fourColor = state.fourColor;
      for (const view of this.allCards()) view.refresh();
    }

    const newHand = prev !== null && state.handNumber !== prev.handNumber;
    const won = chips && prev !== null && !prev.finished && state.finished;

    // A board still coming out holds back anything that would give the result away.
    const revealed = this.syncBoard(state, anchors, cards, newHand);
    const swept = this.syncBets(state, anchors, chips);
    // The winning cards light up as the pot lands, not before.
    const landed = this.syncPot(state, anchors, chips, swept, won ? prev : null, revealed);
    const dealt = this.syncHands(state, anchors, cards, newHand, landed ?? revealed);
    this.syncDealer(state, anchors, cards);
    this.syncWin(state, anchors, chips);
    this.ringKey = '';

    this.prev = state;
    this.dirty = true;
    // How long this step's story runs: the board out, the pot home, the cards dealt.
    return Math.max(revealed, dealt, landed === null ? 0 : landed + WIN_BEAT);
  }

  /** The seat on the clock and how much of its time is left, 1 down to 0. */
  setTurn(id: string | null, progress: number | null): void {
    if (this.destroyed) return;
    const same = id === this.turnId;
    this.turnId = id;
    this.turnProgress = progress;
    gsap.killTweensOf(this.ringValue);
    if (progress === null) return;
    if (same && progress < this.ringValue.v && progress > this.ringValue.v - 0.2) {
      // Between two of the server's figures: ease down to the new one over the gap.
      gsap.to(this.ringValue, { v: progress, duration: 0.22, ease: 'none' });
    } else {
      this.ringValue.v = progress;
    }
    this.dirty = true;
  }

  /** A table out of sight draws nothing; the next update puts it straight. */
  setRunning(running: boolean): void {
    this.running = running;
    this.dirty = true;
  }

  destroy(): void {
    if (this.destroyed) return;
    this.destroyed = true;
    gsap.ticker.remove(this.frame);
    this.killAll();
    gsap.killTweensOf(this.ringValue);
    this.app.canvas.removeEventListener('webglcontextlost', this.onContextLost);
    this.app.destroy({ removeView: true }, { children: true });
  }

  // ------------------------------------------------------------- rendering --

  /**
   * Renders on demand: while something is moving, while a clock is running, or once
   * after a change. A table where nothing is happening costs nothing per frame.
   */
  private readonly frame = (): void => {
    if (!this.running || this.destroyed) return;
    const clock = this.drawRing();
    if (this.dirty || clock || performance.now() < this.busyUntil) {
      this.dirty = false;
      this.app.render();
    }
  };

  private readonly onContextLost = (event: Event): void => {
    event.preventDefault();
    this.options.onContextLost();
  };

  private resize(width: number, height: number): void {
    const screen = this.app.renderer.screen;
    if (Math.round(screen.width) !== Math.round(width) || Math.round(screen.height) !== Math.round(height)) {
      this.app.renderer.resize(Math.max(1, width), Math.max(1, height));
    }
  }

  /** Keeps the scene rendering until something `seconds` long has played out. */
  private readonly busy = (seconds: number): void => {
    this.busyUntil = Math.max(this.busyUntil, performance.now() + seconds * 1000 + 80);
  };

  private track<T extends gsap.core.Animation>(anim: T): T {
    this.anims.add(anim);
    if (this.anims.size > 150) {
      for (const done of this.anims) {
        if (done.totalProgress() >= 1) this.anims.delete(done);
      }
    }
    this.busy(anim.delay() + anim.totalDuration());
    return anim;
  }

  private to(target: object, vars: gsap.TweenVars): gsap.core.Tween {
    return this.track(gsap.to(target, vars));
  }

  /** A timeline, built by `build` so its whole length is known when it is tracked. */
  private play(vars: gsap.TimelineVars, build: (tl: gsap.core.Timeline) => void): gsap.core.Timeline {
    const tl = gsap.timeline(vars);
    build(tl);
    return this.track(tl);
  }

  private later(seconds: number, run: () => void): gsap.core.Tween {
    return this.track(gsap.delayedCall(seconds, () => {
      if (!this.destroyed) run();
    }));
  }

  /** Stops every animation in place. Nothing it was going to do afterwards happens. */
  private killAll(): void {
    for (const anim of this.anims) anim.kill();
    this.anims.clear();
    this.pileCall = null;
    this.pushCall = null;
    for (const view of this.allCards()) view.stopFlip();
  }

  /**
   * Ends every animation where it was heading and drops whatever was on its way off the
   * table. Called before the scene is put straight into place.
   */
  private settle(): void {
    this.killAll();
    for (const layer of [this.flyLayer, this.fxLayer]) {
      for (const child of layer.removeChildren()) child.destroy({ children: true });
    }
    for (const view of this.allCards()) {
      if (view.leaving) {
        view.destroy({ children: true });
      } else {
        view.finish();
      }
    }
    for (const child of [...this.betLayer.children]) {
      if ((child as ChipStack).leaving) child.destroy({ children: true });
    }
    for (const stack of this.bets.values()) stack.scale.set(1);
  }

  private allCards(): CardView[] {
    return [...this.boardLayer.children, ...this.holeLayer.children].filter(
      (child): child is CardView => child instanceof CardView,
    );
  }

  /**
   * Moves a piece to where it now belongs -- unless that is where it is already going, in
   * which case whatever is under way (a deal, a throw) is left to finish.
   */
  private moveTo(piece: Container & { dest: Destination | null }, dest: Destination, anim: boolean, duration = 0.3): void {
    const was = piece.dest;
    piece.dest = dest;
    if (!anim) {
      piece.position.set(dest.x, dest.y);
      piece.rotation = dest.rotation;
      piece.alpha = dest.alpha;
      return;
    }
    if (was && near(was, dest)) return;
    this.to(piece, { ...dest, duration, ease: 'power2.out', overwrite: 'auto' });
  }

  // ------------------------------------------------------------------ bets --

  /**
   * Chips in front of each seat. A new or bigger bet is thrown in from the seat; a bet
   * that has gone -- the betting round is over -- is swept into the pot.
   *
   * @returns whether any were swept
   */
  private syncBets(state: SceneState, anchors: SceneAnchors, anim: boolean): boolean {
    let swept = false;
    const live = new Set<string>();
    const pot = this.pilePoint(anchors);

    for (const seat of state.seats) {
      const at = anchors.seats.get(seat.id);
      const box = at?.bet;
      if (seat.bet <= 0 || !box || !at) continue;
      live.add(seat.id);

      const chipW = chipWidth(box);
      const dest = { x: box.x, y: box.y + box.h * 0.3, rotation: 0, alpha: seat.dim };
      let stack = this.bets.get(seat.id);

      if (!stack) {
        stack = new ChipStack(this.tex, 6, 3);
        stack.setAmount(seat.bet, chipW);
        stack.target = seat.bet;
        this.betLayer.addChild(stack);
        this.bets.set(seat.id, stack);
        if (anim) {
          // Thrown in from the seat.
          stack.position.set(at.avatar.x, at.avatar.y);
          stack.alpha = 0;
          stack.scale.set(0.7);
          this.to(stack.scale, { x: 1, y: 1, duration: 0.38, ease: 'back.out(1.6)' });
          this.moveTo(stack, dest, true, 0.38);
        } else {
          this.moveTo(stack, dest, false);
        }
        continue;
      }

      const added = seat.bet - stack.target;
      stack.target = seat.bet;
      if (anim && added > 0) {
        // The raise goes in as its own few chips and joins the stack when it lands.
        const joined = stack;
        this.throwChips(added, at.avatar, dest, chipW, () => joined.setAmount(joined.target, chipW));
      } else {
        stack.setAmount(seat.bet, chipW);
      }
      this.moveTo(stack, dest, anim, 0.25);
    }

    for (const [id, stack] of this.bets) {
      if (live.has(id)) continue;
      this.bets.delete(id);
      stack.leaving = true;
      const done = () => destroyOnce(stack);
      if (anim && state.seats.some(seat => seat.id === id)) {
        gsap.killTweensOf(stack);
        // Every bet meets in the middle, and they go into the pot as one.
        const meet = gatherPoint(anchors);
        this.play({ delay: 0.05, onComplete: done }, tl => tl
          .to(stack, { x: meet.x, y: meet.y, duration: GATHER - 0.05, ease: 'power2.inOut' })
          .to(stack, { x: pot.x, y: pot.y, duration: INTO_POT, ease: 'power2.in' }, `+=${GATHER_HOLD}`)
          .to(stack, { alpha: 0, duration: 0.1 }, '-=0.08'));
        swept = true;
      } else if (anim) {
        this.to(stack, { alpha: 0, duration: 0.2, overwrite: true, onComplete: done });
      } else {
        done();
      }
    }
    return swept;
  }

  /** A handful of chips thrown from a seat to where its bet sits. */
  private throwChips(amount: number, from: Box, to: { x: number; y: number }, chipW: number, landed: () => void): void {
    const chips = new ChipStack(this.tex, 4, 2);
    chips.setAmount(amount, chipW);
    chips.position.set(from.x, from.y);
    chips.alpha = 0;
    this.flyLayer.addChild(chips);
    this.play({
      onComplete: () => {
        destroyOnce(chips);
        landed();
        this.dirty = true;
      },
    }, tl => tl
      .to(chips, { alpha: 1, duration: 0.08 })
      .to(chips, { x: to.x, y: to.y, duration: 0.34, ease: 'power2.out' }, 0));
  }

  // ------------------------------------------------------------------- pot --

  /** Where the pot's chips sit: to the left of its label, or the middle if it has none. */
  private pilePoint(anchors: SceneAnchors): { x: number; y: number; chipW: number } {
    const pot = anchors.pot ?? this.lastPot;
    if (!pot) return { x: anchors.centre.x, y: anchors.centre.y, chipW: 22 };
    const chipW = Math.max(18, Math.min(32, pot.h));
    return { x: pot.x - pot.w / 2 - chipW * 0.8, y: pot.y + pot.h * 0.28, chipW };
  }

  /**
   * The chips already in the pot: the whole pot less what is still in front of the seats.
   * When the hand has just been won they go, swept bets and all, to the winners.
   *
   * @returns seconds until the won pot reaches the winners, or null when none is going
   */
  private syncPot(
    state: SceneState,
    anchors: SceneAnchors,
    anim: boolean,
    swept: boolean,
    wonFrom: SceneState | null,
    revealed: number,
  ): number | null {
    const point = this.pilePoint(anchors);
    if (anim) {
      this.to(this.pile, { x: point.x, y: point.y, duration: 0.25, overwrite: 'auto' });
    } else {
      this.pile.position.set(point.x, point.y);
    }

    const winners = state.seats.filter(seat => seat.winner && anchors.seats.has(seat.id));
    if (wonFrom && winners.length > 0) {
      this.pileCall?.kill();
      this.pileCall = null;
      const total = Math.max(wonFrom.pot, state.winningAmount, this.pile.amount);
      // Once the last bets are in and the board is out: never ahead of the river.
      const wait = Math.max(swept ? SWEEP : 0.1, revealed > 0 ? revealed + 0.2 : 0);
      this.pushCall = this.later(wait, () => this.pushPot(total, winners, point.chipW));
      return wait + PUSH_GATHER + PUSH_FLIGHT;
    }
    // The pot is already on its way to whoever won it.
    if (this.pushCall) return null;

    const inFront = state.seats.reduce((sum, seat) => sum + Math.max(0, seat.bet), 0);
    const target = Math.max(0, state.pot - inFront);
    this.pileCall?.kill();
    this.pileCall = null;
    if (anim && swept && target > this.pile.amount) {
      this.pileCall = this.later(SWEEP, () => {
        this.pileCall = null;
        this.pile.setAmount(target, point.chipW);
        this.dirty = true;
      });
    } else {
      this.pile.setAmount(target, point.chipW);
    }
    return null;
  }

  /** The pot pushed to the winners: a share each, flying from the middle to their seat. */
  private pushPot(total: number, winners: SceneSeat[], chipW: number): void {
    this.pushCall = null;
    const anchors = this.anchors;
    if (!anchors) return;
    const from = { x: this.pile.x, y: this.pile.y };
    this.pile.setAmount(0, chipW);
    const share = Math.floor(total / winners.length);

    winners.forEach((seat, i) => {
      const avatar = anchors.seats.get(seat.id)?.avatar;
      if (!avatar) return;
      const chips = new ChipStack(this.tex, 8, 4);
      chips.setAmount(share, chipW);
      chips.position.set(from.x, from.y);
      this.flyLayer.addChild(chips);
      const meet = gatherPoint(anchors);
      this.play({
        delay: i * 0.1,
        onComplete: () => {
          destroyOnce(chips);
          this.celebrate(seat.id, avatar, share);
        },
      }, tl => tl
        // Out into the middle first, then across to the seat.
        .to(chips, { x: meet.x, y: meet.y, duration: PUSH_GATHER, ease: 'power1.out' })
        // To the foot of the picture, where the stack is: the cards a seat holds up
        // over its picture would hide the chips arriving.
        .to(chips, { x: avatar.x, y: avatar.y + avatar.h * 0.45, duration: PUSH_FLIGHT, ease: 'power2.inOut' })
        .to(chips.scale, { x: 0.8, y: 0.8, duration: PUSH_FLIGHT, ease: 'power1.in' }, PUSH_GATHER)
        .to(chips, { alpha: 0, duration: 0.12 }, '-=0.1'));
    });
    this.dirty = true;
  }

  /** The winner's gold ring lights up as the pot lands, and stays until the next hand. */
  private celebrate(id: string, avatar: Box, won: number): void {
    if (this.destroyed || this.glows.has(id)) return;
    if (this.bigBlind > 0 && won >= this.bigBlind * BIG_POT_BLINDS) this.sparkle(avatar);
    const glow = makeGlowRing(avatar);
    glow.alpha = 0;
    this.winLayer.addChild(glow);
    this.glows.set(id, glow);
    this.play({}, tl => tl
      .to(glow, { alpha: 1, duration: 0.2, ease: 'power1.out' })
      .to(glow, { alpha: 0.6, duration: 0.45, ease: 'sine.inOut', yoyo: true, repeat: 3 })
      .to(glow, { alpha: 0.85, duration: 0.25 }));
  }

  /** A burst of gold sparks off a seat that has just taken a big pot. */
  private sparkle(avatar: Box): void {
    const count = 26;
    for (let i = 0; i < count; i++) {
      const spark = new Sprite(this.tex.glow);
      spark.anchor.set(0.5);
      spark.tint = GOLD;
      spark.blendMode = 'add';
      const size = avatar.w * (0.08 + ((i * 37) % 10) / 100);
      spark.width = spark.height = size;
      spark.position.set(avatar.x, avatar.y);
      this.fxLayer.addChild(spark);
      // Spread evenly round the seat, each a little further or nearer than the last.
      const angle = (i / count) * Math.PI * 2 + (i % 3) * 0.15;
      const reach = avatar.w * (0.9 + ((i * 53) % 7) / 10);
      this.play({ onComplete: () => destroyOnce(spark) }, tl => tl
        .to(spark, {
          x: avatar.x + Math.cos(angle) * reach,
          y: avatar.y + Math.sin(angle) * reach + avatar.h * 0.25,
          duration: 0.9,
          ease: 'power2.out',
        })
        .to(spark, { alpha: 0, duration: 0.5, ease: 'power1.in' }, 0.4));
    }
  }

  /**
   * Keeps the winners' rings on their seats until the hand is over. Put straight, a
   * finished hand shows them at once: the pot they were waiting on is already pushed.
   */
  private syncWin(state: SceneState, anchors: SceneAnchors, anim: boolean): void {
    const winners = new Set(state.finished ? state.seats.filter(seat => seat.winner).map(seat => seat.id) : []);
    for (const [id, glow] of this.glows) {
      const avatar = winners.has(id) ? anchors.seats.get(id)?.avatar : undefined;
      if (avatar) {
        placeGlowRing(glow, avatar);
        if (!anim) glow.alpha = 0.85;
        continue;
      }
      this.glows.delete(id);
      if (anim) {
        this.to(glow, { alpha: 0, duration: 0.2, overwrite: true, onComplete: () => destroyOnce(glow) });
      } else {
        destroyOnce(glow);
      }
    }
    if (anim) return;
    for (const id of winners) {
      const avatar = anchors.seats.get(id)?.avatar;
      if (!avatar || this.glows.has(id)) continue;
      const glow = makeGlowRing(avatar);
      glow.alpha = 0.85;
      this.winLayer.addChild(glow);
      this.glows.set(id, glow);
    }
  }

  // ----------------------------------------------------------------- board --

  /**
   * The board. A flop comes out as a stack that fans across its three places and turns
   * over card by card; the turn and the river each drop in on their own. Rabbit-hunt
   * cards fade in, faded.
   *
   * @returns seconds until the last new card is face up, 0 when none are coming
   */
  private syncBoard(state: SceneState, anchors: SceneAnchors, anim: boolean, newHand: boolean): number {
    if (newHand) {
      this.discard([...this.board.values()], anim, 'collect', anchors);
      this.board.clear();
    }

    const wanted = [
      ...state.board.map(card => ({ card, ghost: false })),
      ...state.rabbit.map(card => ({ card, ghost: true })),
    ];
    const keep = new Set<string>();
    const incoming: Incoming[] = [];

    wanted.forEach(({ card, ghost }, index) => {
      const box = anchors.board[index];
      if (!box) return;
      const key = `${ghost ? 'rabbit' : 'board'}:${cardKey(card)}`;
      keep.add(key);
      const alpha = ghost ? GHOST_ALPHA : 1;
      let view = this.board.get(key);

      if (!view) {
        view = new CardView(this.tex, state.backColor, this.busy, ghost);
        view.fit(box.w, box.h);
        this.boardLayer.addChild(view);
        this.board.set(key, view);
        if (anim && !ghost) {
          view.setCard(card, false);
          view.dest = { x: box.x, y: box.y, rotation: box.rotation, alpha };
          incoming.push({ view, box, index, from: anchors.board[index - 1] ?? box });
        } else {
          view.setCard(card, true);
          view.place(box);
          view.alpha = anim ? 0 : alpha;
          this.moveTo(view, { x: box.x, y: box.y, rotation: box.rotation, alpha }, anim);
        }
        return;
      }

      view.setBack(state.backColor);
      view.fit(box.w, box.h);
      if (!anim) view.setCard(card, true);
      this.moveTo(view, { x: box.x, y: box.y, rotation: box.rotation, alpha }, anim, 0.25);
    });

    for (const [key, view] of this.board) {
      if (keep.has(key)) continue;
      this.board.delete(key);
      this.discard([view], anim, 'fade', anchors);
    }

    return incoming.length ? this.dealBoard(incoming, newHand ? 0.3 : 0) : 0;
  }

  /** @returns seconds until the last of these cards is face up */
  private dealBoard(incoming: Incoming[], startDelay: number): number {
    const flop = incoming.filter(card => card.index < 3);
    const later = incoming.filter(card => card.index >= 3);
    let delay = startDelay;

    if (flop.length) {
      // The flop lands as one stack on its last place; the others slide out from under
      // it to the left, then all three turn over in turn, left to right.
      const origin = flop[flop.length - 1].box;
      flop.forEach(({ view, box }, k) => {
        view.position.set(origin.x, origin.y);
        view.rotation = origin.rotation;
        view.alpha = 0;
        view.scale.set(0.85);
        view.lift = 1;
        const slide = 0.08 + k * 0.12;
        this.play({ delay }, tl => tl
          .to(view, { alpha: 1, duration: 0.1 })
          .to(view.scale, { x: 1, y: 1, duration: 0.25, ease: 'power2.out' }, 0)
          .to(view, { x: box.x, y: box.y, rotation: box.rotation, duration: 0.25, ease: 'power2.out' }, slide)
          .to(view, { lift: 0, duration: 0.25 }, slide));
        view.flipTo(view.card, true, delay + 0.4 + k * FLOP_STAGGER, FLIP);
      });
      delay += 0.4 + (flop.length - 1) * FLOP_STAGGER + FLIP;
    }

    for (const { view, box, from } of later) {
      // Out from under the card before it, a beat on its back, then over.
      view.position.set(from.x, from.y);
      view.rotation = from.rotation;
      view.alpha = 0;
      view.lift = 1;
      this.play({ delay }, tl => tl
        .to(view, { alpha: 1, duration: 0.06 })
        .to(view, { x: box.x, y: box.y, rotation: box.rotation, duration: 0.22, ease: 'power2.out' }, 0)
        .to(view, { lift: 0, duration: 0.22 }, 0));
      view.flipTo(view.card, true, delay + 0.45, FLIP);
      delay += 0.45 + FLIP + 0.15;
    }
    this.busy(delay);
    return delay;
  }

  // ------------------------------------------------------------ hole cards --

  /**
   * Every seat's hole cards. A new hand is dealt from the middle a card at a time, round
   * the table from the left of the button; your own turn over as they land. A seat that
   * folds throws its cards in; cards turned over at showdown flip where they lie.
   */
  /** @returns seconds until the last card dealt has landed, 0 when none are dealt */
  private syncHands(state: SceneState, anchors: SceneAnchors, anim: boolean, newHand: boolean, revealed: number): number {
    const dealing: Dealt[] = [];
    const present = new Set<string>();

    for (const seat of state.seats) {
      const boxes = anchors.seats.get(seat.id)?.cards ?? [];
      let entry = this.hands.get(seat.id);

      if (entry && entry.hand !== state.handNumber) {
        this.discard(entry.views, anim, 'collect', anchors);
        this.hands.delete(seat.id);
        entry = undefined;
      }

      const want = seat.cards;
      if (want.length === 0 || boxes.length < want.length) {
        if (entry) {
          this.discard(entry.views, anim, seat.folded && !state.finished ? 'muck' : 'fade', anchors);
          this.hands.delete(seat.id);
        }
        continue;
      }
      present.add(seat.id);

      if (entry && entry.views.length !== want.length) {
        this.discard(entry.views, anim, 'fade', anchors);
        entry = undefined;
      }

      if (!entry) {
        const views = want.map((card, index) => {
          const box = boxes[index];
          const view = new CardView(this.tex, state.backColor, this.busy);
          view.fit(box.w, box.h);
          view.setHighlight(seat.highlight, false);
          this.holeLayer.addChild(view);
          const dest = { x: box.x, y: box.y, rotation: box.rotation, alpha: seat.dim };
          if (anim) {
            view.setCard(card, false);
            view.dest = dest;
            dealing.push({ view, box, seat, index, card });
          } else {
            view.setCard(card, card !== null);
            this.moveTo(view, dest, false);
          }
          return view;
        });
        this.hands.set(seat.id, { hand: state.handNumber, views });
        continue;
      }

      entry.views.forEach((view, index) => {
        const card = want[index];
        const box = boxes[index];
        view.setBack(state.backColor);
        view.fit(box.w, box.h);
        if (!anim) {
          view.setCard(card, card !== null);
        } else if (cardKey(card) !== cardKey(view.heading.card) || (card !== null) !== view.heading.faceUp) {
          view.flipTo(card, card !== null, index * 0.08, FLIP);
        }
        this.moveTo(view, { x: box.x, y: box.y, rotation: box.rotation, alpha: seat.dim }, anim);
        view.setHighlight(seat.highlight, anim, revealed);
      });
    }

    for (const [id, entry] of this.hands) {
      if (present.has(id)) continue;
      this.discard(entry.views, anim, 'fade', anchors);
      this.hands.delete(id);
    }

    return dealing.length ? this.dealHoleCards(state, anchors, dealing, newHand ? 0.3 : 0.05) : 0;
  }

  /** @returns seconds until the last of them has landed */
  private dealHoleCards(state: SceneState, anchors: SceneAnchors, dealing: Dealt[], startDelay: number): number {
    const button = state.seats.find(seat => seat.id === state.dealerId)?.seat ?? -1;
    const count = Math.max(1, state.seatCount);
    const fromButton = (seat: SceneSeat) => (((seat.seat - button - 1) % count) + count) % count;
    // A card to every seat, then the second round: the order a dealer pitches them.
    dealing.sort((a, b) => a.index - b.index || fromButton(a.seat) - fromButton(b.seat));
    const { x, y } = anchors.centre;

    dealing.forEach(({ view, box, seat, card }, k) => {
      const delay = startDelay + k * DEAL_GAP;
      view.position.set(x, y);
      view.rotation = -0.4;
      view.scale.set(0.55);
      view.alpha = 0;
      view.lift = 1;
      this.play({ delay }, tl => tl
        .to(view, { alpha: seat.dim, duration: 0.1 })
        .to(view, { x: box.x, y: box.y, rotation: box.rotation, duration: DEAL_FLIGHT, ease: 'power3.out' }, 0)
        .to(view.scale, { x: 1, y: 1, duration: DEAL_FLIGHT, ease: 'power3.out' }, 0)
        .to(view, { lift: 0, duration: DEAL_FLIGHT * 0.8, ease: 'power2.in' }, 0.1));
      if (card) view.flipTo(card, true, delay + DEAL_FLIGHT + 0.04, FLIP);
    });
    return startDelay + (dealing.length - 1) * DEAL_GAP + DEAL_FLIGHT;
  }

  /** Cards leaving the table: thrown into the middle, gathered up, or simply faded. */
  private discard(views: CardView[], anim: boolean, how: Discard, anchors: SceneAnchors): void {
    const { x, y } = anchors.centre;
    views.forEach((view, i) => {
      view.leaving = true;
      if (!anim) {
        destroyOnce(view);
        return;
      }
      killTweens(view, view.scale);
      const done = () => destroyOnce(view);
      if (how === 'muck') {
        // Gone almost at once: a short drift towards the middle as they fade.
        this.play({ delay: i * 0.03, onComplete: done }, tl => tl
          .to(view, { x: view.x + (x - view.x) * 0.2, y: view.y + (y - view.y) * 0.2, duration: 0.2, ease: 'power1.in' })
          .to(view.scale, { x: 0.8, y: 0.8, duration: 0.2, ease: 'power1.in' }, 0)
          .to(view, { alpha: 0, duration: 0.2, ease: 'power1.in' }, 0));
      } else if (how === 'collect') {
        this.play({ onComplete: done }, tl => tl
          .to(view, { x: view.x + (x - view.x) * 0.35, y: view.y + (y - view.y) * 0.35, duration: 0.28, ease: 'power1.in' })
          .to(view, { alpha: 0, duration: 0.28, ease: 'power1.in' }, 0));
      } else {
        this.to(view, { alpha: 0, duration: 0.22, onComplete: done });
      }
    });
  }

  // ---------------------------------------------------------------- button --

  /** The dealer button, which slides from seat to seat as it moves round. */
  private syncDealer(state: SceneState, anchors: SceneAnchors, anim: boolean): void {
    const box = state.dealerId ? anchors.seats.get(state.dealerId)?.dealer : null;
    const dealer = this.dealer;
    if (!box) {
      if (dealer.visible && anim) {
        this.to(dealer, { alpha: 0, duration: 0.2, overwrite: true, onComplete: () => { dealer.visible = false; } });
      } else {
        dealer.visible = false;
      }
      return;
    }
    // The art leaves room round the puck for its shadow.
    dealer.width = dealer.height = box.w * (96 / 76);
    if (anim && dealer.visible) {
      this.to(dealer, { x: box.x, y: box.y, alpha: 1, duration: 0.55, ease: 'power2.inOut', overwrite: true });
    } else {
      dealer.visible = true;
      dealer.position.set(box.x, box.y);
      dealer.alpha = anim ? 0 : 1;
      if (anim) this.to(dealer, { alpha: 1, duration: 0.25, overwrite: true });
    }
  }

  // ---------------------------------------------------------------- clock --

  /**
   * The turn clock: a ring round the acting seat's picture that empties as its time runs
   * out, red for the last quarter. Drawn only while a clock is running.
   *
   * @returns whether it was redrawn, which needs a render
   */
  private drawRing(): boolean {
    const avatar = this.turnId ? this.anchors?.seats.get(this.turnId)?.avatar : undefined;
    if (!avatar || this.turnProgress === null) {
      if (this.ring.visible) {
        this.ring.clear();
        this.ring.visible = false;
        this.ringKey = '';
        return true;
      }
      return false;
    }

    const value = Math.max(0, Math.min(1, this.ringValue.v));
    const radius = avatar.w / 2 + 5;
    const key = `${this.turnId}:${value.toFixed(3)}:${avatar.x.toFixed(1)}:${avatar.y.toFixed(1)}:${radius.toFixed(1)}`;
    if (key === this.ringKey) return false;
    this.ringKey = key;

    const start = -Math.PI / 2;
    this.ring.visible = true;
    this.ring.position.set(avatar.x, avatar.y);
    this.ring
      .clear()
      .circle(0, 0, radius)
      .stroke({ width: 3, color: 0xffffff, alpha: 0.14 });
    if (value > 0) {
      this.ring
        .moveTo(Math.cos(start) * radius, Math.sin(start) * radius)
        .arc(0, 0, radius, start, start + Math.PI * 2 * value)
        .stroke({ width: 3.5, color: value < 0.25 ? URGENT : TURN, cap: 'round' });
    }
    return true;
  }
}

/** Where bets meet on their way into the pot: just below the middle of the board. */
function gatherPoint(anchors: SceneAnchors): { x: number; y: number } {
  const card = anchors.board[0];
  if (!card) return anchors.centre;
  return { x: anchors.centre.x, y: card.y + card.h * 0.75 };
}

/** A gold ring round a seat's picture, with a softer one outside it for the glow. */
function makeGlowRing(avatar: Box): GlowRing {
  const ring = new Graphics() as GlowRing;
  const radius = avatar.w / 2 + 4;
  ring
    .circle(0, 0, radius + 4).stroke({ width: 8, color: GOLD, alpha: 0.25 })
    .circle(0, 0, radius + 1.5).stroke({ width: 4, color: GOLD, alpha: 0.45 })
    .circle(0, 0, radius).stroke({ width: 2.5, color: GOLD });
  ring.position.set(avatar.x, avatar.y);
  ring.drawnFor = avatar.w;
  return ring;
}

/** Moves a ring to its seat, scaled for a picture resized since it was drawn. */
function placeGlowRing(ring: GlowRing, avatar: Box): void {
  ring.position.set(avatar.x, avatar.y);
  ring.scale.set(avatar.w / (ring.drawnFor || avatar.w));
}

/** A bet's chip size, from the slot the DOM keeps for it. */
function chipWidth(box: Box): number {
  return Math.max(16, box.w * 1.35);
}

function near(a: Destination, b: Destination): boolean {
  return Math.abs(a.x - b.x) < 0.5 && Math.abs(a.y - b.y) < 0.5
    && Math.abs(a.rotation - b.rotation) < 0.002 && Math.abs(a.alpha - b.alpha) < 0.01;
}
