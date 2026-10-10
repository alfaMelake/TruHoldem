/**
 * Tournament types, mirroring the backend DTOs field for field.
 *
 * Clock values arrive as "seconds remaining" rather than as timestamps, for the same
 * reason the table's turn clock does: the browser's clock is not the server's, so a
 * countdown is anchored to when the figure arrived (see {@link secondsLeftSince}).
 */

export type TournamentStatus =
  | 'REGISTERING'
  | 'LATE_REGISTRATION'
  | 'RUNNING'
  | 'PAUSED'
  | 'ON_BREAK'
  | 'FINAL_TABLE'
  | 'HEADS_UP'
  | 'COMPLETED'
  | 'CANCELLED';

export type TournamentType = 'FREEZEOUT' | 'REBUY' | 'BOUNTY' | 'SIT_AND_GO' | 'MULTI_TABLE';

export type RegistrationStatus =
  | 'REGISTERED'
  | 'PLAYING'
  | 'AWAITING_REBUY'
  | 'ELIMINATED'
  | 'FINISHED'
  | 'WITHDRAWN';

export type BlindStructureType = 'TURBO' | 'STANDARD' | 'DEEP';

export interface BlindLevel {
  level: number;
  smallBlind: number;
  bigBlind: number;
  ante: number;
}

export interface PayoutInfo {
  position: number;
  percentage: number;
  amount: number;
}

/** One of the tournament's tables. `gameId` is the poker table to open to watch or play. */
export interface TournamentTable {
  id: string;
  gameId: string;
  tableNumber: number;
  playerCount: number;
  isFinalTable: boolean;
  playerIds: string[];
}

/** A row of the standings. */
export interface TournamentStanding {
  rank: number;
  playerId: string;
  playerName: string;
  chips: number;
  status: RegistrationStatus;
  finishPosition: number | null;
  prizeWon: number | null;
  rebuysUsed: number;
  addOnsUsed: number;
  bountiesCollected: number;
  bountyValue: number;
  tableId: string | null;
  tableNumber: number | null;
}

/** The lobby list's view of a tournament. */
export interface TournamentSummary {
  id: string;
  name: string;
  type: TournamentType;
  status: TournamentStatus;
  registeredPlayers: number;
  playersRemaining: number;
  maxPlayers: number;
  buyIn: number;
  startingChips: number;
  prizePool: number;
  currentLevel: number;
  smallBlind: number;
  bigBlind: number;
  levelDurationMinutes: number;
  lateRegistrationOpen: boolean;
  createdByName: string | null;
  scheduledStartTime: string | null;
  createdAt: string;
  startTime: string | null;
}

/** Everything about one tournament. */
export interface TournamentDetail {
  id: string;
  name: string;
  type: TournamentType;
  status: TournamentStatus;
  createdByUserId: string | null;
  createdByName: string | null;

  registeredPlayers: number;
  playersRemaining: number;
  minPlayers: number;
  maxPlayers: number;
  seatsPerTable: number;

  currentLevel: number;
  currentBlinds: BlindLevel;
  nextBlinds: BlindLevel;
  secondsToNextLevel: number;
  levelDurationMinutes: number;
  blindLevels: BlindLevel[];

  breakEveryLevels: number;
  breakDurationMinutes: number;
  secondsLeftInBreak: number;
  onBreak: boolean;
  handForHand: boolean;

  scheduledStartTime: string | null;
  lateRegistrationLevels: number;
  lateRegistrationOpen: boolean;

  startingChips: number;
  averageStack: number;
  chipLeaderStack: number;
  chipLeaderName: string | null;

  buyIn: number;
  prizePool: number;
  payoutStructure: number[];
  payouts: PayoutInfo[];
  paidPositions: number;

  rebuyAmount: number;
  rebuyDeadlineLevel: number;
  maxRebuys: number;
  rebuyPeriodOpen: boolean;
  addOnAmount: number;
  addOnChips: number;
  addOnWindowOpen: boolean;
  bountyAmount: number;
  totalRebuys: number;
  totalAddOns: number;

  tableCount: number;
  tables: TournamentTable[];
  players: TournamentStanding[];

  createdAt: string;
  startTime: string | null;
  endTime: string | null;
  duration: string | null;
}

/** The tournament as it concerns the signed-in player. */
export interface MyTournamentStatus {
  registered: boolean;
  organiser: boolean;
  playerId: string | null;
  status: RegistrationStatus | null;
  chips: number;
  pendingChips: number;
  tableId: string | null;
  tableNumber: number | null;
  gameId: string | null;
  canRebuy: boolean;
  rebuysUsed: number;
  canAddOn: boolean;
  awaitingRebuy: boolean;
  rebuySecondsLeft: number;
  finishPosition: number | null;
  prizeWon: number;
  bountiesCollected: number;
  canRegister: boolean;
  canUnregister: boolean;
}

export interface CreateTournamentRequest {
  name: string;
  type: TournamentType;
  startingChips: number;
  minPlayers: number;
  maxPlayers: number;
  buyIn: number;
  blindStructureType: BlindStructureType;
  levelDurationMinutes?: number | null;
  rebuyAmount?: number | null;
  rebuyDeadlineLevel?: number | null;
  maxRebuys?: number | null;
  addOnAmount?: number | null;
  bountyAmount?: number | null;
  payoutStructure?: number[] | null;
  seatsPerTable?: number | null;
  scheduledStartTime?: string | null;
  lateRegistrationLevels?: number | null;
  breakEveryLevels?: number | null;
  breakDurationMinutes?: number | null;
  addOnChips?: number | null;
}

/** A message on /topic/tournament/{id} (and mirrored to /topic/tournaments/lobby). */
export interface TournamentMessage {
  type: string;
  tournamentId: string;
  data: Record<string, unknown>;
  timestamp?: string;
}

// ------------------------------------------------------------------- helpers --

const PLAYING_STATUSES: TournamentStatus[] = ['LATE_REGISTRATION', 'RUNNING', 'FINAL_TABLE', 'HEADS_UP'];

/** Hands are being dealt. */
export function isPlaying(status: TournamentStatus | undefined | null): boolean {
  return !!status && PLAYING_STATUSES.includes(status);
}

/** Started and not over: playing, paused or on a break. */
export function isInProgress(status: TournamentStatus | undefined | null): boolean {
  return isPlaying(status) || status === 'PAUSED' || status === 'ON_BREAK';
}

export function isOver(status: TournamentStatus | undefined | null): boolean {
  return status === 'COMPLETED' || status === 'CANCELLED';
}

export function statusLabel(status: TournamentStatus | undefined | null): string {
  switch (status) {
    case 'REGISTERING': return 'Registering';
    case 'LATE_REGISTRATION': return 'Late registration';
    case 'RUNNING': return 'Running';
    case 'PAUSED': return 'Paused';
    case 'ON_BREAK': return 'On break';
    case 'FINAL_TABLE': return 'Final table';
    case 'HEADS_UP': return 'Heads-up';
    case 'COMPLETED': return 'Finished';
    case 'CANCELLED': return 'Cancelled';
    default: return status ?? '';
  }
}

export function typeLabel(type: TournamentType | undefined | null): string {
  switch (type) {
    case 'FREEZEOUT': return 'Freezeout';
    case 'REBUY': return 'Rebuy';
    case 'BOUNTY': return 'Knockout';
    case 'SIT_AND_GO': return 'Sit & Go';
    case 'MULTI_TABLE': return 'Multi-table';
    default: return type ?? '';
  }
}

/** 1st, 2nd, 3rd, 4th... */
export function ordinal(n: number | null | undefined): string {
  if (n == null) return '';
  const mod100 = n % 100;
  if (mod100 >= 11 && mod100 <= 13) return `${n}th`;
  switch (n % 10) {
    case 1: return `${n}st`;
    case 2: return `${n}nd`;
    case 3: return `${n}rd`;
    default: return `${n}th`;
  }
}

/**
 * Seconds left of a countdown the server reported as `secondsAtReceipt` when it was
 * received at `receivedAt` (ms since epoch), as of `now`.
 */
export function secondsLeftSince(secondsAtReceipt: number, receivedAt: number, now: number = Date.now()): number {
  return Math.max(0, secondsAtReceipt - (now - receivedAt) / 1000);
}

/** mm:ss, or h:mm:ss past an hour. */
export function formatClock(totalSeconds: number): string {
  const s = Math.max(0, Math.floor(totalSeconds));
  const hours = Math.floor(s / 3600);
  const minutes = Math.floor((s % 3600) / 60);
  const seconds = s % 60;
  const mm = minutes.toString().padStart(2, '0');
  const ss = seconds.toString().padStart(2, '0');
  return hours > 0 ? `${hours}:${mm}:${ss}` : `${mm}:${ss}`;
}

/** Whether the level after this one is followed by a break, the way the server decides it. */
export function breakAfterLevel(detail: Pick<TournamentDetail,
  'breakEveryLevels' | 'type' | 'addOnAmount' | 'rebuyDeadlineLevel'>, level: number): boolean {
  if (detail.breakEveryLevels > 0 && level % detail.breakEveryLevels === 0) return true;
  return detail.type === 'REBUY' && detail.addOnAmount > 0 && level === detail.rebuyDeadlineLevel;
}
