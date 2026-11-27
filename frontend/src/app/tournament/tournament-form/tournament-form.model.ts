import {
  BlindStructureType,
  CreateTournamentRequest,
  MAX_SEATS_PER_TABLE,
  MAX_SIT_AND_GO_SEATS,
  TournamentDetail,
  TournamentType,
} from '../../model/tournament';

/** One level of a custom structure as the form edits it: the ante is the big blind, or none. */
export interface LevelRow {
  smallBlind: number;
  bigBlind: number;
  bbAnte: boolean;
}

/** Everything the tournament form edits. Turned into the server's request by {@link toRequest}. */
export interface TournamentFormModel {
  name: string;
  description: string;
  type: TournamentType;
  buyIn: number;
  startingChips: number;
  minPlayers: number;
  maxPlayers: number;
  seatsPerTable: number;
  blindMode: 'preset' | 'custom';
  blindStructureType: BlindStructureType;
  levelDurationMinutes: number | null;
  levels: LevelRow[];
  startMode: 'manual' | 'scheduled';
  /** A datetime-local value, in the browser's time zone. */
  scheduledStart: string;
  registrationOpens: string;
  lateRegistrationLevels: number;
  breakEveryLevels: number;
  breakDurationMinutes: number;
  rebuyAmount: number;
  rebuyDeadlineLevel: number;
  maxRebuys: number;
  addOnAmount: number;
  addOnChips: number;
  maxReentries: number;
  payoutMode: 'default' | 'custom';
  /** Percentages of the prize pool, first place first. */
  payouts: number[];
  waitlistEnabled: boolean;
  timeBankSeconds: number;
}

export interface FormatPreset {
  label: string;
  hint: string;
  apply: Partial<TournamentFormModel>;
}

/** The four formats, with the usual online settings for each. */
export const FORMAT_PRESETS: FormatPreset[] = [
  { label: 'Sit & Go', hint: 'One table, starts when full', apply: {
    type: 'SIT_AND_GO', minPlayers: 6, maxPlayers: 6, seatsPerTable: 6, blindStructureType: 'TURBO',
    startingChips: 1500, lateRegistrationLevels: 0, breakEveryLevels: 0, startMode: 'manual' } },
  { label: 'Freezeout', hint: 'One stack, no rebuys', apply: {
    type: 'FREEZEOUT', minPlayers: 2, maxPlayers: 27, seatsPerTable: 9, blindStructureType: 'STANDARD',
    startingChips: 3000, lateRegistrationLevels: 2, breakEveryLevels: 4 } },
  { label: 'Rebuy', hint: 'Rebuys early, add-on at the break', apply: {
    type: 'REBUY', minPlayers: 2, maxPlayers: 27, seatsPerTable: 9, blindStructureType: 'STANDARD',
    startingChips: 1500, lateRegistrationLevels: 2, breakEveryLevels: 4 } },
  { label: 'Re-entry', hint: 'Bust, and buy a new entry', apply: {
    type: 'REENTRY', minPlayers: 2, maxPlayers: 27, seatsPerTable: 9, blindStructureType: 'STANDARD',
    startingChips: 3000, lateRegistrationLevels: 4, breakEveryLevels: 4, maxReentries: 2 } },
];

/** A custom structure to start from: doubling-ish steps, the big blind ante from level 4. */
export function starterLevels(): LevelRow[] {
  const blinds: [number, number][] = [
    [10, 20], [15, 30], [25, 50], [50, 100], [75, 150], [100, 200],
    [150, 300], [200, 400], [300, 600], [400, 800], [500, 1000], [600, 1200],
  ];
  return blinds.map(([smallBlind, bigBlind], i) => ({ smallBlind, bigBlind, bbAnte: i >= 3 }));
}

/** The next level after `last`: about half as big again, rounded to a figure a dealer would use. */
export function nextLevel(last: LevelRow | undefined): LevelRow {
  if (!last) return { smallBlind: 10, bigBlind: 20, bbAnte: false };
  const bigBlind = niceRound(last.bigBlind * 1.5);
  return { smallBlind: Math.max(1, Math.floor(bigBlind / 2)), bigBlind, bbAnte: last.bbAnte };
}

/** Rounds up to 1, 1.5, 2, 2.5, 3, 4, 5, 6 or 8 times a power of ten. */
export function niceRound(value: number): number {
  if (value <= 2) return Math.max(1, Math.ceil(value));
  const steps = [1, 1.5, 2, 2.5, 3, 4, 5, 6, 8, 10];
  const power = Math.pow(10, Math.floor(Math.log10(value)));
  const step = steps.find(s => s * power >= value - 1e-9) ?? 10;
  return Math.round(step * power);
}

export function defaultModel(): TournamentFormModel {
  return {
    name: '',
    description: '',
    type: 'SIT_AND_GO',
    buyIn: 100,
    startingChips: 1500,
    minPlayers: 6,
    maxPlayers: 6,
    seatsPerTable: 6,
    blindMode: 'preset',
    blindStructureType: 'TURBO',
    levelDurationMinutes: null,
    levels: starterLevels(),
    startMode: 'manual',
    scheduledStart: '',
    registrationOpens: '',
    lateRegistrationLevels: 0,
    breakEveryLevels: 0,
    breakDurationMinutes: 5,
    rebuyAmount: 100,
    rebuyDeadlineLevel: 4,
    maxRebuys: 3,
    addOnAmount: 100,
    addOnChips: 1500,
    maxReentries: 2,
    payoutMode: 'default',
    payouts: [50, 30, 20],
    waitlistEnabled: false,
    timeBankSeconds: 30,
  };
}

/** A tournament's current settings, to edit before it starts. Its levels and payouts are kept exactly. */
export function fromDetail(t: TournamentDetail): TournamentFormModel {
  const base = defaultModel();
  const levels = (t.blindLevels ?? []).map(level => ({
    smallBlind: level.smallBlind, bigBlind: level.bigBlind, bbAnte: level.ante > 0,
  }));
  return {
    ...base,
    name: t.name,
    description: t.description ?? '',
    type: t.type,
    buyIn: t.buyIn,
    startingChips: t.startingChips,
    minPlayers: t.minPlayers,
    maxPlayers: t.maxPlayers,
    seatsPerTable: Math.min(t.type === 'SIT_AND_GO' ? MAX_SIT_AND_GO_SEATS : MAX_SEATS_PER_TABLE, t.seatsPerTable),
    blindMode: levels.length ? 'custom' : 'preset',
    levelDurationMinutes: t.levelDurationMinutes,
    levels: levels.length ? levels : base.levels,
    startMode: t.scheduledStartTime ? 'scheduled' : 'manual',
    scheduledStart: toLocalInput(t.scheduledStartTime),
    registrationOpens: toLocalInput(t.registrationOpensAt),
    lateRegistrationLevels: t.lateRegistrationLevels,
    breakEveryLevels: t.breakEveryLevels,
    breakDurationMinutes: t.breakDurationMinutes || base.breakDurationMinutes,
    rebuyAmount: t.rebuyAmount || base.rebuyAmount,
    rebuyDeadlineLevel: t.rebuyDeadlineLevel || base.rebuyDeadlineLevel,
    maxRebuys: t.maxRebuys || base.maxRebuys,
    addOnAmount: t.addOnAmount,
    addOnChips: t.addOnChips || base.addOnChips,
    maxReentries: t.maxReentries || base.maxReentries,
    payoutMode: t.payoutStructure?.length ? 'custom' : 'default',
    payouts: t.payoutStructure?.length ? [...t.payoutStructure] : base.payouts,
    waitlistEnabled: t.waitlistEnabled,
    timeBankSeconds: t.timeBankSeconds,
  };
}

/** What is wrong with the settings, in words; empty when they can be sent. */
export function problemsWith(m: TournamentFormModel): string[] {
  const problems: string[] = [];
  const sitAndGo = m.type === 'SIT_AND_GO';
  if (m.name.trim().length < 3) problems.push('Give it a name of at least 3 characters.');
  if (m.startingChips < 100 || m.startingChips > 100_000) problems.push('The starting stack is 100 to 100,000 chips.');
  if (m.buyIn < 0) problems.push('The buy-in cannot be negative.');
  if (!sitAndGo && (m.minPlayers < 2 || m.maxPlayers < m.minPlayers)) {
    problems.push('The maximum number of players must be at least the minimum, and the minimum at least 2.');
  }
  if (m.seatsPerTable < 2 || m.seatsPerTable > MAX_SEATS_PER_TABLE) problems.push('A table has 2 to 9 seats.');
  if (sitAndGo && (m.maxPlayers < 2 || m.maxPlayers > MAX_SIT_AND_GO_SEATS)) {
    problems.push('A Sit & Go is one table of 2 to 6 players.');
  }
  if (!sitAndGo && m.startMode === 'scheduled') {
    if (!m.scheduledStart) problems.push('Choose the start time.');
    else if (new Date(m.scheduledStart).getTime() <= Date.now()) problems.push('The start time must be in the future.');
  }
  if (m.registrationOpens && m.startMode === 'scheduled' && m.scheduledStart
    && new Date(m.registrationOpens) >= new Date(m.scheduledStart)) {
    problems.push('Registration must open before the start time.');
  }
  if (m.levelDurationMinutes !== null && (m.levelDurationMinutes < 1 || m.levelDurationMinutes > 120)) {
    problems.push('A level lasts 1 to 120 minutes.');
  }
  if (m.blindMode === 'custom') {
    if (m.levels.length === 0) problems.push('A custom structure needs at least one level.');
    if (m.levels.length > 60) problems.push('At most 60 levels.');
    m.levels.forEach((level, i) => {
      if (level.smallBlind < 1 || level.bigBlind < level.smallBlind) {
        problems.push(`Level ${i + 1}: the big blind must be at least the small blind, and the small blind at least 1.`);
      }
      if (i > 0 && level.bigBlind < m.levels[i - 1].bigBlind) {
        problems.push(`Level ${i + 1}: the big blind cannot go down.`);
      }
    });
  }
  if (m.breakEveryLevels < 0) problems.push('The break interval cannot be negative.');
  if (m.breakDurationMinutes < 1 || m.breakDurationMinutes > 60) problems.push('A break lasts 1 to 60 minutes.');
  if (!sitAndGo && (m.lateRegistrationLevels < 0 || m.lateRegistrationLevels > 20)) {
    problems.push('Late registration runs for 0 to 20 levels.');
  }
  if (m.type === 'REBUY') {
    if (m.rebuyAmount < 1) problems.push('Set a rebuy price.');
    if (m.rebuyDeadlineLevel < 1 || m.rebuyDeadlineLevel > 30) problems.push('The rebuy period runs for 1 to 30 levels.');
    if (m.maxRebuys < 1 || m.maxRebuys > 20) problems.push('Allow 1 to 20 rebuys.');
    if (m.addOnAmount < 0) problems.push('The add-on price cannot be negative.');
  }
  if (m.type === 'REENTRY') {
    if (m.maxReentries < 1 || m.maxReentries > 10) problems.push('Allow 1 to 10 re-entries.');
    if (m.lateRegistrationLevels < 1) problems.push('Re-entries are made during late registration: give it at least one level.');
  }
  if (m.payoutMode === 'custom') {
    const total = m.payouts.reduce((sum, p) => sum + p, 0);
    if (m.payouts.length === 0 || m.payouts.some(p => !(p > 0)) || Math.round(total * 100) !== 10_000) {
      problems.push('Payout percentages must each be above 0 and add up to 100.');
    }
    if (m.payouts.length > m.maxPlayers) problems.push('More places paid than players allowed.');
  }
  if (m.timeBankSeconds < 0 || m.timeBankSeconds > 600) problems.push('The time bank is 0 to 600 seconds.');
  return problems;
}

/** The request the server takes, for these settings. */
export function toRequest(m: TournamentFormModel): CreateTournamentRequest {
  const sitAndGo = m.type === 'SIT_AND_GO';
  const rebuy = m.type === 'REBUY';
  return {
    name: m.name.trim(),
    description: m.description.trim() || null,
    type: m.type,
    buyIn: m.buyIn,
    startingChips: m.startingChips,
    // A Sit & Go starts the moment it is full: its minimum is its size.
    minPlayers: sitAndGo ? m.maxPlayers : m.minPlayers,
    maxPlayers: m.maxPlayers,
    seatsPerTable: sitAndGo ? Math.min(MAX_SIT_AND_GO_SEATS, Math.max(2, m.maxPlayers)) : m.seatsPerTable,
    blindStructureType: m.blindMode === 'preset' ? m.blindStructureType : null,
    levelDurationMinutes: m.levelDurationMinutes || null,
    blindLevels: m.blindMode === 'custom'
      ? m.levels.map(level => ({ smallBlind: level.smallBlind, bigBlind: level.bigBlind, ante: level.bbAnte ? level.bigBlind : 0 }))
      : null,
    scheduledStartTime: !sitAndGo && m.startMode === 'scheduled' && m.scheduledStart
      ? new Date(m.scheduledStart).toISOString() : null,
    registrationOpensAt: m.registrationOpens ? new Date(m.registrationOpens).toISOString() : null,
    lateRegistrationLevels: sitAndGo ? 0 : m.lateRegistrationLevels,
    breakEveryLevels: m.breakEveryLevels,
    breakDurationMinutes: m.breakDurationMinutes,
    rebuyAmount: rebuy ? m.rebuyAmount : null,
    rebuyDeadlineLevel: rebuy ? m.rebuyDeadlineLevel : null,
    maxRebuys: rebuy ? m.maxRebuys : null,
    addOnAmount: rebuy ? m.addOnAmount : null,
    addOnChips: rebuy ? m.addOnChips : null,
    maxReentries: m.type === 'REENTRY' ? m.maxReentries : null,
    payoutStructure: m.payoutMode === 'custom' ? [...m.payouts] : null,
    waitlistEnabled: m.waitlistEnabled,
    timeBankSeconds: m.timeBankSeconds,
  };
}

/** An instant as a datetime-local value in this browser's time zone, or '' for none. */
export function toLocalInput(iso: string | null | undefined): string {
  if (!iso) return '';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '';
  const pad = (n: number) => n.toString().padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}
