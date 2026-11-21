import { ThrowableId } from './reactions';

/**
 * The throwables' sounds, made with Web Audio rather than recorded: short enough that a
 * few oscillators and a burst of noise do the job, and nothing to download.
 *
 * Each recipe connects its nodes to `out` and schedules them from `at`.
 */
export type Recipe = (ctx: AudioContext, out: AudioNode, at: number) => void;

let noiseBuffer: AudioBuffer | null = null;

function noise(ctx: AudioContext): AudioBufferSourceNode {
  if (!noiseBuffer || noiseBuffer.sampleRate !== ctx.sampleRate) {
    noiseBuffer = ctx.createBuffer(1, ctx.sampleRate, ctx.sampleRate);
    const data = noiseBuffer.getChannelData(0);
    for (let i = 0; i < data.length; i++) data[i] = Math.random() * 2 - 1;
  }
  const source = ctx.createBufferSource();
  source.buffer = noiseBuffer;
  return source;
}

/** A gain that rises in `attack` seconds to `peak` and dies away over `decay`. */
function envelope(ctx: AudioContext, at: number, peak: number, attack: number, decay: number): GainNode {
  const gain = ctx.createGain();
  gain.gain.setValueAtTime(0.0001, at);
  gain.gain.exponentialRampToValueAtTime(peak, at + attack);
  gain.gain.exponentialRampToValueAtTime(0.0001, at + attack + decay);
  return gain;
}

/** Filtered noise through an envelope: the body of most of these sounds. */
function burst(
  ctx: AudioContext, out: AudioNode, at: number,
  type: BiquadFilterType, from: number, to: number, peak: number, attack: number, decay: number,
): void {
  const source = noise(ctx);
  const filter = ctx.createBiquadFilter();
  filter.type = type;
  filter.frequency.setValueAtTime(from, at);
  filter.frequency.exponentialRampToValueAtTime(to, at + attack + decay);
  const gain = envelope(ctx, at, peak, attack, decay);
  source.connect(filter).connect(gain).connect(out);
  source.start(at);
  source.stop(at + attack + decay + 0.05);
}

/** A pitched tone sliding from one note to another. */
function tone(
  ctx: AudioContext, out: AudioNode, at: number,
  type: OscillatorType, from: number, to: number, peak: number, attack: number, decay: number,
): void {
  const osc = ctx.createOscillator();
  osc.type = type;
  osc.frequency.setValueAtTime(from, at);
  osc.frequency.exponentialRampToValueAtTime(to, at + attack + decay);
  const gain = envelope(ctx, at, peak, attack, decay);
  osc.connect(gain).connect(out);
  osc.start(at);
  osc.stop(at + attack + decay + 0.05);
}

/** Something thrown across the table, for `seconds`. */
export function whoosh(seconds: number): Recipe {
  return (ctx, out, at) => burst(ctx, out, at, 'bandpass', 500, 1600, 0.35, seconds * 0.55, seconds * 0.45);
}

const SPLAT: Recipe = (ctx, out, at) => {
  burst(ctx, out, at, 'lowpass', 1400, 300, 0.9, 0.005, 0.28);
  tone(ctx, out, at, 'sine', 150, 55, 0.6, 0.005, 0.16);
};

const CRACK: Recipe = (ctx, out, at) => {
  burst(ctx, out, at, 'highpass', 2500, 1800, 0.6, 0.002, 0.06);
  SPLAT(ctx, out, at + 0.03);
};

const SLAP: Recipe = (ctx, out, at) => {
  burst(ctx, out, at, 'bandpass', 2200, 900, 1, 0.002, 0.12);
  burst(ctx, out, at + 0.06, 'lowpass', 900, 300, 0.4, 0.01, 0.2);
};

const BOOM: Recipe = (ctx, out, at) => {
  burst(ctx, out, at, 'lowpass', 900, 60, 1, 0.01, 1.1);
  tone(ctx, out, at, 'sine', 110, 30, 0.9, 0.01, 0.7);
};

const CLINK: Recipe = (ctx, out, at) => {
  tone(ctx, out, at, 'sine', 2093, 2080, 0.35, 0.003, 0.5);
  tone(ctx, out, at + 0.07, 'sine', 2637, 2620, 0.3, 0.003, 0.45);
  burst(ctx, out, at + 0.15, 'highpass', 3000, 5000, 0.12, 0.05, 0.35);
};

const CHIME: Recipe = (ctx, out, at) => {
  tone(ctx, out, at, 'sine', 1047, 1047, 0.22, 0.01, 0.7);
  tone(ctx, out, at + 0.09, 'sine', 1319, 1319, 0.2, 0.01, 0.7);
  tone(ctx, out, at + 0.18, 'sine', 1568, 1568, 0.18, 0.01, 0.8);
};

const KISS: Recipe = (ctx, out, at) => {
  burst(ctx, out, at, 'bandpass', 1500, 2500, 0.5, 0.005, 0.06);
  tone(ctx, out, at + 0.04, 'sine', 520, 880, 0.25, 0.02, 0.14);
};

/** An emote popping up on a seat. */
export const POP: Recipe = (ctx, out, at) => tone(ctx, out, at, 'sine', 480, 920, 0.25, 0.005, 0.09);

export const IMPACT_SOUNDS: Record<ThrowableId, Recipe> = {
  poop: SPLAT,
  tomato: SPLAT,
  egg: CRACK,
  fish: SLAP,
  bomb: BOOM,
  beer: CLINK,
  rose: CHIME,
  kiss: KISS,
};
