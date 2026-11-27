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

export type TournamentType = 'FREEZEOUT' | 'REBUY' | 'REENTRY' | 'SIT_AND_GO';

export type RegistrationStatus =
  | 'REGISTERED'
  | 'PLAYING'
  | 'AWAITING_REBUY'
  | 'ELIMINATED'
  | 'FINISHED'
  | 'DISQUALIFIED';

export type BlindStructureType = 'TURBO' | 'STANDARD' | 'DEEP';

/** A tournament table seats nine at most... */
export const MAX_SEATS_PER_TABLE = 9;
/** ...and a Sit & Go, which is one table, six. */
export const MAX_SIT_AND_GO_SEATS = 6;

export interface BlindLevel {
  level: number;
  smallBlind: number;
  bigBlind: number;
  /** The big-blind ante: paid once, by the big blind, for the whole table. 0 for none. */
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

/** A row of the standings: one per entry (a re-entering player has one per entry). */
export interface TournamentStanding {
  rank: number;
  entryId: string;
  playerId: string;
  playerName: string;
  entryNumber: number;
  chips: number;
  status: RegistrationStatus;
  finishPosition: number | null;
  prizeWon: number | null;
  rebuysUsed: number;
  addOnsUsed: number;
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
  registrationOpensAt: string | null;
  createdAt: string;
  startTime: string | null;
}

/** Everything about one tournament. */
export interface TournamentDetail {
  id: string;
  name: string;
  description: string | null;
  type: TournamentType;
  status: TournamentStatus;
  /** The number of the tournament's latest event: a reply with a lower one is older than what we hold. */
  stateVersion: number;
  createdByUserId: string | null;
  createdByName: string | null;

  /** Entries so far (each re-entry is one). */
  registeredPlayers: number;
  uniquePlayers: number;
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
  finalTablePending: boolean;

  scheduledStartTime: string | null;
  registrationOpensAt: string | null;
  registrationOpen: boolean;
  lateRegistrationLevels: number;
  lateRegistrationOpen: boolean;

  startingChips: number;
  averageStack: number;
  chipLeaderStack: number;
  chipLeaderName: string | null;

  buyIn: number;
  prizePool: number;
  /** The field is final: the pool and the payouts no longer change. */
  payoutsFinal: boolean;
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
  maxReentries: number;
  totalRebuys: number;
  totalAddOns: number;

  waitlistEnabled: boolean;
  waitlistCount: number;
  timeBankSeconds: number;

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
  /** May edit, start or cancel it now: the organiser before the start, an administrator any time. */
  canControl: boolean;
  admin: boolean;
  playerId: string | null;
  entryId: string | null;
  entryNumber: number;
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
  canReenter: boolean;
  reentriesLeft: number;
  finishPosition: number | null;
  prizeWon: number;
  timeBankSeconds: number;
  canRegister: boolean;
  canUnregister: boolean;
  waitlisted: boolean;
  waitlistPosition: number;
  canJoinWaitlist: boolean;
}

/** One level of a custom blind structure. */
export interface BlindLevelRequest {
  smallBlind: number;
  bigBlind: number;
  ante: number;
}

export interface CreateTournamentRequest {
  name: string;
  description?: string | null;
  type: TournamentType;
  startingChips: number;
  minPlayers: number;
  maxPlayers: number;
  buyIn: number;
  blindStructureType?: BlindStructureType | null;
  levelDurationMinutes?: number | null;
  blindLevels?: BlindLevelRequest[] | null;
  rebuyAmount?: number | null;
  rebuyDeadlineLevel?: number | null;
  maxRebuys?: number | null;
  addOnAmount?: number | null;
  addOnChips?: number | null;
  maxReentries?: number | null;
  payoutStructure?: number[] | null;
  seatsPerTable?: number | null;
  scheduledStartTime?: string | null;
  registrationOpensAt?: string | null;
  lateRegistrationLevels?: number | null;
  breakEveryLevels?: number | null;
  breakDurationMinutes?: number | null;
  waitlistEnabled?: boolean | null;
  timeBankSeconds?: number | null;
}

/** A message on /topic/tournament/{id} (and mirrored to /topic/tournaments/lobby). */
export interface TournamentMessage {
  type: string;
  tournamentId: string;
  data: Record<string, unknown>;
  timestamp?: string;
  /** The event's number within its tournament; 0 for a private notice. */
  sequence?: number;
}

/** One of the signed-in player's tournament entries, and how it ended. */
export interface TournamentEntryResult {
  tournamentId: string;
  tournamentName: string;
  type: TournamentType;
  tournamentStatus: TournamentStatus;
  entryNumber: number;
  status: RegistrationStatus;
  finishPosition: number | null;
  prizeWon: number;
  entries: number;
  buyIn: number;
  startTime: string | null;
  endTime: string | null;
}

/** The signed-in player's tournament record. */
export interface PlayerTournamentHistory {
  tournamentsPlayed: number;
  entries: number;
  cashes: number;
  wins: number;
  bestFinish: number | null;
  averageFinish: number | null;
  totalPrizes: number;
  totalBuyIns: number;
  results: TournamentEntryResult[];
}

// ----------------------------------------------------------------- admin types --

export interface AdminOverview {
  counts: Partial<Record<TournamentStatus, number>>;
  scheduled: TournamentSummary[];
  inProgress: TournamentSummary[];
  completed: TournamentSummary[];
  cancelled: TournamentSummary[];
}

export interface AdminEntry {
  entryId: string;
  playerId: string;
  playerName: string;
  entryNumber: number;
  status: RegistrationStatus;
  chips: number;
  pendingChips: number;
  tableNumber: number | null;
  finishPosition: number | null;
  prizeWon: number;
  prizeWithheld: number;
  rebuysUsed: number;
  addOnsUsed: number;
  timeBankSeconds: number;
  bustedAt: string | null;
  disqualifiedReason: string | null;
  registeredAt: string;
}

export interface AdminWaiting {
  id: string;
  playerId: string;
  playerName: string;
  position: number;
  joinedAt: string;
}

export interface AdminSeat {
  playerId: string | null;
  playerName: string;
  seat: number;
  chips: number;
  bet: number;
  folded: boolean;
  allIn: boolean;
  sittingOut: boolean;
  toAct: boolean;
  timeBankSeconds: number;
  consecutiveTimeouts: number;
}

export interface AdminTable {
  tableId: string;
  gameId: string;
  tableNumber: number;
  finalTable: boolean;
  tableStatus: string;
  handNumber: number;
  phase: string | null;
  pot: number;
  buttonSeat: number;
  deadButton: boolean;
  smallBlind: number;
  bigBlind: number;
  ante: number;
  seats: AdminSeat[];
}

export interface AdminIntegrity {
  chipsExpected: number;
  chipsAccountedFor: number;
  prizePool: number;
  prizesAwarded: number;
  fieldFinal: boolean;
  duplicatePlaces: number[];
  missingPlaces: number[];
  ok: boolean;
}

export interface AdminEvent {
  sequence: number;
  type: string;
  data: string | null;
  createdAt: string;
}

export interface AdminAudit {
  id: string;
  actorName: string;
  action: string;
  targetType: string;
  targetId: string | null;
  tournamentId: string | null;
  reason: string | null;
  details: string | null;
  createdAt: string;
}

export interface AdminTournamentDetail {
  tournament: TournamentDetail;
  entries: AdminEntry[];
  waitlist: AdminWaiting[];
  tables: AdminTable[];
  integrity: AdminIntegrity;
  events: AdminEvent[];
  audit: AdminAudit[];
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
    case 'REENTRY': return 'Re-entry';
    case 'SIT_AND_GO': return 'Sit & Go';
    default: return type ?? '';
  }
}

export function entryStatusLabel(status: RegistrationStatus | null | undefined): string {
  switch (status) {
    case 'REGISTERED': return 'Registered';
    case 'PLAYING': return 'Playing';
    case 'AWAITING_REBUY': return 'Awaiting rebuy';
    case 'ELIMINATED': return 'Out';
    case 'FINISHED': return 'Winner';
    case 'DISQUALIFIED': return 'Disqualified';
    default: return status ?? '';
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
