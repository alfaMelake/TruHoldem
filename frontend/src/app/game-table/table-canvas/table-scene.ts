import { Application, Container, Graphics, Sprite } from 'pixi.js';
import { gsap } from 'gsap';

import { CardLike } from '../../shared/playing-card/playing-card.component';
import { loadCardAtlas } from './table-art';
import { Blinds, Box, SceneAnchors, SceneSeat, SceneState, TableCue, cardKey } from './table-canvas.model';
import { CardView, ChipStack, Destination, GOLD, destroyOnce, killTweens, stackFoot } from './scene-pieces';
import { Textures, makeTextures } from './scene-textures';

/**
 * The table's moving parts, drawn with Pixi: the deck brought out and dealt from, cards
 * turned and thrown in, chips bet, swept into the pot and pushed to the winner, the
 * dealer button and the win. Loaded on demand by the table canvas component; nothing
 * else imports it, so Pixi stays out of the main bundle and out of Jest.
 *
 * Each {@link TableScene.update} is the whole table as it now is. The scene works out
 * what changed since the last one and animates the difference, so it never has to be
 * told what happened -- the same way the DOM table is simply re-rendered from state.
 *
 * The turn clock is not drawn here: it is the fill of the seat's nameplate, in the DOM.
 */

/** How long a card takes from the deck to its seat. */
const DEAL_FLIGHT = 0.4;
/** Seconds between one card leaving the deck and the next. */
const DEAL_GAP = 0.11;
/** The deck coming out and being cut, before the first card leaves it. */
const DECK_IN = 0.55;
/** Cards drawn in the deck: enough to read as a deck, few enough to cost nothing. */
const DECK_CARDS = 5;
/** Half a turn and a bit: a card skimmed across the felt spins as it goes. */
const DEAL_SPIN = Math.PI * 0.6;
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
  /** The animation has reached a moment with a sound. */
  onCue?: (cue: TableCue) => void;
}

/**
 * The deal under way: when the first card left the deck, and each seat's place in the
 * order the cards go round. Your own two cards reach this browser in an update of their
 * own, which can come a moment after everybody else's; they are fitted into their place
 * in the round rather than dealt ahead of it.
 */
interface DealPlan {
  hand: number | null;
  /** When the first card leaves the deck, in seconds on the animations' own clock (`animClock`). */
  start: number;
  order: Map<string, number>;
  /** The deck the cards come off, while it is on the table. */
  deck: Container | null;
  /** How wide the deck's cards are drawn. */
  cardW: number;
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
  /** Where the pile stood when last seen; it is gone from the DOM once the pot is pushed. */
  private lastPile: Box | null = null;
  private readonly dealer: Sprite;
  /** The gold ring round each seat that won the hand, until the next one is dealt. */
  private readonly glows = new Map<string, GlowRing>();
  private deal: DealPlan | null = null;

  /** Every animation the scene has started and not yet seen finish. */
  private readonly anims = new Set<gsap.core.Animation>();

  /** The table's big blind, which sizes a pot worth celebrating. */
  private bigBlind = 0;
  /** The table's blinds, whose bets are drawn as red chips. */
  private blinds: Blinds = { small: 0, big: 0 };
  private running = true;
  private dirty = true;
  private busyUntil = 0;
  private destroyed = false;

  private constructor(
    private readonly app: Application,
    private readonly tex: Textures,
    private readonly options: TableSceneOptions,
  ) {
    // What the betting rounds before this one put in the pot: a pile of a column or two
    // under the board, beside its amount. Bets are swept into it, and the pot is pushed
    // from it to whoever wins.
    this.pile = new ChipStack(tex, 5, 2);
    this.potLayer.addChild(this.pile);

    this.dealer = new Sprite(tex.dealer);
    this.dealer.anchor.set(0.5);
    this.dealer.visible = false;
    this.dealerLayer.addChild(this.dealer);

    app.stage.addChild(
      this.potLayer,
      this.betLayer,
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
    if (anchors.pile) this.lastPile = anchors.pile;
    this.bigBlind = state.bigBlind;
    if (state.smallBlind !== this.blinds.small || state.bigBlind !== this.blinds.big) {
      this.blinds = { small: state.smallBlind, big: state.bigBlind };
    }
    if (state.fourColor !== this.tex.fourColor) {
      this.tex.fourColor = state.fourColor;
      for (const view of this.allCards()) view.refresh();
    }

    const newHand = prev !== null && state.handNumber !== prev.handNumber;
    const won = chips && prev !== null && !prev.finished && state.finished;

    // A board still coming out holds back anything that would give the result away.
    const revealed = this.syncBoard(state, anchors, cards, newHand);
    const swept = this.syncBets(state, anchors, chips, newHand);
    // The winning cards light up as the pot lands, not before.
    const landed = this.syncPot(state, anchors, chips, swept, won ? prev : null, revealed);
    const dealt = this.syncHands(state, anchors, cards, newHand, landed ?? revealed);
    this.syncDealer(state, anchors, cards);
    this.syncWin(state, anchors, chips);

    this.prev = state;
    this.dirty = true;
    // How long this step's story runs: the board out, the pot home, the cards dealt.
    return Math.max(revealed, dealt, landed === null ? 0 : landed + WIN_BEAT);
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
    this.app.canvas.removeEventListener('webglcontextlost', this.onContextLost);
    this.app.destroy({ removeView: true }, { children: true });
  }

  // ------------------------------------------------------------- rendering --

  /**
   * Renders on demand: while something is moving, or once after a change. A table where
   * nothing is happening costs nothing per frame.
   */
  private readonly frame = (): void => {
    if (!this.running || this.destroyed) return;
    if (this.dirty || animClock() < this.busyUntil) {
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

  /**
   * Keeps the scene rendering until something `seconds` long has played out -- counted on
   * the animations' own clock, which falls behind the wall clock whenever a frame stalls
   * (see `animClock`). Counted on the wall clock, a stall of half a second ended the
   * rendering while the animations still had that long to run, and left a deal frozen
   * half-way, cards in the air and your own face down, until the table next changed.
   */
  private readonly busy = (seconds: number): void => {
    this.busyUntil = Math.max(this.busyUntil, animClock() + seconds + 0.08);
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
    if (this.deal?.deck) destroyOnce(this.deal.deck);
    this.deal = null;
    for (const view of this.allCards()) view.stopFlip();
  }

  private cue(cue: TableCue): void {
    if (!this.destroyed) this.options.onCue?.(cue);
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
  private syncBets(state: SceneState, anchors: SceneAnchors, anim: boolean, newHand: boolean): boolean {
    let swept = false;
    let blinds = false;
    const live = new Set<string>();
    const pot = this.pilePoint(anchors);

    for (const seat of state.seats) {
      const at = anchors.seats.get(seat.id);
      const box = at?.bet;
      if (seat.bet <= 0 || !box || !at) continue;
      live.add(seat.id);

      const chipW = chipWidth(box);
      const dest = { x: box.x, y: stackFoot(box, chipW), rotation: 0, alpha: seat.dim };
      let stack = this.bets.get(seat.id);

      if (!stack) {
        // Short columns standing on the amount: the figure says how much, and a tall pile
        // of chips only stood over the cards and the seats beside it.
        stack = new ChipStack(this.tex, 5, 2, this.blinds);
        stack.setAmount(seat.bet, chipW);
        stack.target = seat.bet;
        this.betLayer.addChild(stack);
        this.bets.set(seat.id, stack);
        if (anim) {
          // Thrown in from the seat.
          blinds ||= newHand;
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
    // A bet has a sound of its own, played with the action; the blinds and the sweep do not.
    if (blinds || swept) this.cue('chips');
    return swept;
  }

  /** A handful of chips thrown from a seat to where its bet sits. */
  private throwChips(amount: number, from: Box, to: { x: number; y: number }, chipW: number, landed: () => void): void {
    const chips = new ChipStack(this.tex, 3, 1);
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

  /**
   * Where chips go into the pot and come out of it: the pile under the board, where it
   * stands or last stood, or the middle of the table before there has been one.
   */
  private pilePoint(anchors: SceneAnchors): { x: number; y: number; chipW: number } {
    const pile = anchors.pile ?? this.lastPile;
    if (!pile) return { x: anchors.centre.x, y: anchors.centre.y, chipW: 16 };
    const chipW = chipWidth(pile);
    return { x: pile.x, y: stackFoot(pile, chipW), chipW };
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
    this.cue('chips');

    winners.forEach((seat, i) => {
      const avatar = anchors.seats.get(seat.id)?.avatar;
      if (!avatar) return;
      const chips = new ChipStack(this.tex, 4, 3);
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

    // Run twice, the second run's cards come last, so each is drawn over the first run's
    // card it sits under.
    const wanted = [
      ...state.board.map(card => ({ card, ghost: false, run: 1 })),
      ...state.rabbit.map(card => ({ card, ghost: true, run: 1 })),
      ...(state.secondRun ?? []).map(card => ({ card, ghost: false, run: 2 })),
    ];
    const keep = new Set<string>();
    const incoming: Incoming[] = [];

    wanted.forEach(({ card, ghost, run }, index) => {
      const box = anchors.board[index];
      if (!box) return;
      const key = `${ghost ? 'rabbit' : run === 2 ? 'run2' : 'board'}:${cardKey(card)}`;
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
      this.later(delay, () => this.cue('flop'));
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
      this.later(delay, () => this.cue('board'));
      view.flipTo(view.card, true, delay + 0.45, FLIP);
      delay += 0.45 + FLIP + 0.15;
    }
    this.busy(delay);
    return delay;
  }

  // ------------------------------------------------------------ hole cards --

  /**
   * Every seat's hole cards. A new hand is dealt off a deck in the middle, a card at a
   * time round the table from the left of the button; your own turn over as they land.
   * A seat that folds throws its cards in; cards turned over at showdown flip where they
   * lie.
   *
   * @returns seconds until the last card dealt has landed, 0 when none are dealt
   */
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

    return dealing.length ? this.dealHoleCards(state, anchors, dealing, newHand) : 0;
  }

  /**
   * Deals the cards in `dealing`. A new hand puts the deck down in the middle and cuts it,
   * then pitches a card to each seat in turn and goes round again, each card spinning off
   * the deck to land by its seat. Cards that reach this browser after the deal has begun
   * -- your own, a moment behind everybody else's -- go out in their place in the round.
   *
   * @returns seconds until the last of them has landed
   */
  private dealHoleCards(state: SceneState, anchors: SceneAnchors, dealing: Dealt[], newHand: boolean): number {
    if (newHand || !this.deal || this.deal.hand !== state.handNumber) {
      this.deal = this.planDeal(state, anchors, dealing, newHand);
    }
    const plan = this.deal;
    const seats = Math.max(1, plan.order.size);
    const now = animClock();
    const from = this.deckTop(plan, anchors);
    let extra = 0;
    let last = 0;

    for (const { view, box, seat, index, card } of dealing) {
      const place = plan.order.get(seat.id);
      // A seat the plan did not expect is dealt after everybody else.
      const slot = place === undefined ? seats * 2 + extra++ : index * seats + place;
      const delay = Math.max(0.05, plan.start + slot * DEAL_GAP - now);
      // Spun the way the card is thrown: clockwise to the right of the deck, anticlockwise to its left.
      const spin = box.x < from.x ? -DEAL_SPIN : DEAL_SPIN;

      view.position.set(from.x, from.y);
      view.rotation = box.rotation - spin;
      view.scale.set(from.w / box.w);
      view.alpha = 0;
      view.lift = 1;
      this.play({ delay }, tl => tl
        .to(view, { alpha: seat.dim, duration: 0.04 })
        .to(view, { x: box.x, y: box.y, duration: DEAL_FLIGHT, ease: 'power3.out' }, 0)
        .to(view, { rotation: box.rotation, duration: DEAL_FLIGHT, ease: 'power2.out' }, 0)
        .to(view.scale, { x: 1, y: 1, duration: DEAL_FLIGHT, ease: 'power2.out' }, 0)
        .to(view, { lift: 0, duration: DEAL_FLIGHT * 0.8, ease: 'power2.in' }, 0.1));
      this.later(delay, () => this.cue('deal'));
      if (card) view.flipTo(card, true, delay + DEAL_FLIGHT + 0.04, FLIP);
      last = Math.max(last, delay + DEAL_FLIGHT);
    }
    return last;
  }

  /**
   * Who is dealt in and in what order: every seat holding cards, and your own if it is in
   * the hand, round from the left of the button. A new hand brings the deck out first.
   */
  private planDeal(state: SceneState, anchors: SceneAnchors, dealing: Dealt[], newHand: boolean): DealPlan {
    const button = state.seats.find(seat => seat.id === state.dealerId)?.seat ?? -1;
    const count = Math.max(1, state.seatCount);
    const fromButton = (seat: SceneSeat) => (((seat.seat - button - 1) % count) + count) % count;
    const inHand = state.seats
      .filter(seat => seat.cards.length > 0 || (seat.hero && !seat.folded && seat.dim === 1))
      .sort((a, b) => fromButton(a) - fromButton(b));
    const order = new Map(inHand.map((seat, i) => [seat.id, i]));

    // A new hand waits for the last one's cards to be gathered in. The deck's cards are
    // the size of the smallest being dealt, and grow on the way to a bigger place.
    const lead = newHand ? 0.3 : 0.05;
    const cardW = Math.min(...dealing.map(({ box }) => box.w));
    const deck = newHand ? this.bringOutDeck(state, anchors, dealing, cardW, lead) : null;
    const start = animClock() + lead + (deck ? DECK_IN : 0);
    if (deck) {
      // Put away once the last card is off it.
      const empty = lead + DECK_IN + (order.size * 2 - 1) * DEAL_GAP + 0.08;
      this.play({ delay: empty, onComplete: () => destroyOnce(deck) }, tl => tl
        .to(deck, { alpha: 0, duration: 0.2, ease: 'power1.in' })
        .to(deck.scale, { x: 0.85, y: 0.85, duration: 0.2, ease: 'power1.in' }, 0));
    }
    return { hand: state.handNumber, start, order, deck, cardW };
  }

  /**
   * The deck put down in the middle of the table, a hole card's size, and cut: the top
   * few cards slide off to the side and back as the shuffle is heard.
   */
  private bringOutDeck(state: SceneState, anchors: SceneAnchors, dealing: Dealt[], w: number, lead: number): Container {
    const h = w * (dealing[0].box.h / dealing[0].box.w);
    const deck = new Container();
    deck.position.set(anchors.centre.x, anchors.centre.y);
    deck.alpha = 0;
    deck.scale.set(0.7);
    const cards: CardView[] = [];
    for (let i = 0; i < DECK_CARDS; i++) {
      const card = new CardView(this.tex, state.backColor, this.busy);
      card.fit(w, h);
      card.setCard(null, false);
      // Each a hair up and to the left of the one under it, so the pile has a thickness.
      card.position.set(-i * 0.6, -i * 0.9);
      deck.addChild(card);
      cards.push(card);
    }
    // Under the hole cards, so each card dealt comes off the top of it.
    this.boardLayer.addChild(deck);

    this.later(lead, () => this.cue('shuffle'));
    this.play({ delay: lead }, tl => {
      tl.to(deck, { alpha: 1, duration: 0.15 })
        .to(deck.scale, { x: 1, y: 1, duration: 0.25, ease: 'back.out(1.7)' }, 0);
      cards.slice(-2).forEach((card, i) => {
        const { x, y } = card.position;
        tl.to(card, { x: x + w * 0.62, y: y - h * 0.04, rotation: 0.1, duration: 0.13, ease: 'power2.out' }, 0.2 + i * 0.04)
          .to(card, { x, y, rotation: 0, duration: 0.13, ease: 'power2.in' }, 0.36 + i * 0.04);
      });
    });
    return deck;
  }

  /** Where dealt cards leave from, and how wide they are there: the deck's top card. */
  private deckTop(plan: DealPlan, anchors: SceneAnchors): { x: number; y: number; w: number } {
    const deck = plan.deck && !plan.deck.destroyed ? plan.deck : null;
    const top = deck?.children[deck.children.length - 1];
    if (!deck || !top) return { x: anchors.centre.x, y: anchors.centre.y, w: plan.cardW * 0.6 };
    return { x: deck.x + top.x, y: deck.y + top.y, w: plan.cardW };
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

/** A chip's width, from the slot the DOM keeps for a stack: one chip wide. */
function chipWidth(box: Box): number {
  return Math.max(10, box.w);
}

function near(a: Destination, b: Destination): boolean {
  return Math.abs(a.x - b.x) < 0.5 && Math.abs(a.y - b.y) < 0.5
    && Math.abs(a.rotation - b.rotation) < 0.002 && Math.abs(a.alpha - b.alpha) < 0.01;
}

/**
 * Now, in seconds, on the clock the animations themselves run on: GSAP's. After a frame
 * that stalls for long (half a second, by default), GSAP counts it as a single short frame
 * so nothing jumps, and from then on runs behind the wall clock. Anything timed against the
 * animations -- how long to keep rendering, when a card leaves the deck -- is timed on it.
 */
function animClock(): number {
  return gsap.ticker.time;
}
