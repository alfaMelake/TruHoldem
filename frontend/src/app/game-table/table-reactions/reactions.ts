/**
 * What a player can send across the table: an emote, shown on their own seat, or a
 * throwable, thrown at somebody else's. The server knows the same names and refuses any
 * other.
 *
 * The art is Google's Noto Emoji (see assets/emotes/ATTRIBUTION.md): a still SVG for
 * pickers and anything in flight, and an animated WebP for an emote once it has loaded.
 */

export type ReactionKind = 'EMOTE' | 'THROW';

export type EmoteId =
  | 'laugh' | 'cool' | 'think' | 'angry' | 'cry' | 'shock'
  | 'sweat' | 'sleep' | 'money' | 'party' | 'clap' | 'fire';

export type ThrowableId = 'poop' | 'tomato' | 'egg' | 'fish' | 'bomb' | 'beer' | 'rose' | 'kiss';

export interface EmoteSpec {
  id: EmoteId;
  label: string;
}

export interface ThrowableSpec {
  id: ThrowableId;
  label: string;
  /** Turns over as it flies: food and fish tumble, a rose or a kiss floats. */
  spin: number;
}

export const EMOTES: readonly EmoteSpec[] = [
  { id: 'laugh', label: 'Laughing' },
  { id: 'cool', label: 'Cool' },
  { id: 'think', label: 'Thinking' },
  { id: 'angry', label: 'Angry' },
  { id: 'cry', label: 'Crying' },
  { id: 'shock', label: 'Shocked' },
  { id: 'sweat', label: 'Phew' },
  { id: 'sleep', label: 'Sleepy' },
  { id: 'money', label: 'Money' },
  { id: 'party', label: 'Party' },
  { id: 'clap', label: 'Applause' },
  { id: 'fire', label: 'On fire' },
];

export const THROWABLES: readonly ThrowableSpec[] = [
  { id: 'poop', label: 'Poop', spin: 1.5 },
  { id: 'tomato', label: 'Tomato', spin: 1.25 },
  { id: 'egg', label: 'Egg', spin: 2 },
  { id: 'fish', label: 'Fish', spin: 1.75 },
  { id: 'bomb', label: 'Bomb', spin: 0.75 },
  { id: 'beer', label: 'Cheers', spin: 0 },
  { id: 'rose', label: 'Rose', spin: 0 },
  { id: 'kiss', label: 'Kiss', spin: 0 },
];

const EMOTE_IDS = new Set<string>(EMOTES.map(e => e.id));
const THROWABLE_IDS = new Set<string>(THROWABLES.map(t => t.id));

export function isEmote(id: string): id is EmoteId {
  return EMOTE_IDS.has(id);
}

export function isThrowable(id: string): id is ThrowableId {
  return THROWABLE_IDS.has(id);
}

export function throwable(id: ThrowableId): ThrowableSpec {
  return THROWABLES.find(t => t.id === id)!;
}

/** The still picture of an emote or throwable. */
export function stillSrc(id: EmoteId | ThrowableId): string {
  return `assets/emotes/svg/${id}.svg`;
}

/** An emote's animation, or one of the animated effects a throwable lands with. */
export function animatedSrc(id: EmoteId | 'fx-fly' | 'fx-boom' | 'fx-heart'): string {
  return `assets/emotes/${id}.webp`;
}

/** A reaction as the server broadcasts it. */
export interface TableReactionDto {
  id: string;
  tableId: string;
  kind: ReactionKind;
  item: string;
  fromPlayerId: string;
  fromName: string;
  targetPlayerId: string | null;
  clientId: string | null;
  sentAt: string;
}
