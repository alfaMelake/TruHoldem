/**
 * Cash games as administrators see them. Mirrors the backend AdminCashDto: chip amounts are
 * chips (one chip is one birr); money is santim; days are "YYYY-MM-DD" in the platform's
 * reporting time zone.
 */

import { AdminPlayerWallet } from './admin-wallet';

export interface RakeRuleView {
  id: string;
  scope: 'GLOBAL' | 'TABLE';
  gameType: string;
  tableId: string | null;
  tableName: string | null;
  /** Basis points: 700 is 7%. */
  percentBp: number;
  capChips: number | null;
  minPotChips: number;
  noFlopNoDrop: boolean;
  enabled: boolean;
  effectiveFrom: string;
  supersededAt: string | null;
  createdBy: string | null;
  reason: string | null;
}

export interface RakeRules {
  global: RakeRuleView[];
  tables: RakeRuleView[];
  history: RakeRuleView[];
  realMoneyEnabled: boolean;
}

/** One day: hands, rake and table money in santim, players. */
export interface DayPoint {
  date: string;
  hands: number;
  realHands: number;
  rake: number;
  rakedHands: number;
  buyIns: number;
  cashOuts: number;
  activePlayers: number;
}

export interface CashOverview {
  realMoneyEnabled: boolean;
  tables: number;
  activeTables: number;
  runningTables: number;
  occupiedSeats: number;
  totalSeats: number;
  playersSeated: number;
  /** Santim behind every chip at real-money tables now. */
  realMoneyInPlay: number;
  playChipsInPlay: number;
  /** 0 to 1. */
  utilization: number;
  handsInRange: number;
  realHandsInRange: number;
  avgPlayersPerTable: number;
  avgHandsPerTable: number;
  rakeToday: number;
  rakeThisWeek: number;
  rakeThisMonth: number;
  rakeInRange: number;
  rakeAllTime: number;
  from: string;
  to: string;
  days: DayPoint[];
}

export interface CashTableRow {
  id: string;
  name: string;
  gameType: string;
  moneyMode: 'PLAY' | 'REAL';
  pendingMoneyMode: 'PLAY' | 'REAL' | null;
  active: boolean;
  acceptingPlayers: boolean;
  lobby: boolean;
  status: string | null;
  smallBlind: number;
  bigBlind: number;
  minBuyIn: number;
  maxBuyIn: number;
  maxSeats: number;
  seated: number;
  chipsInPlay: number;
  handNumber: number;
  handsPlayed: number;
  /** Santim. */
  rakeCollected: number;
  turnSeconds: number;
  lastHandAt: string | null;
  createdAt: string | null;
  ownRakeRule: RakeRuleView | null;
}

/** A seat on the live monitor: never its cards. */
export interface LiveSeat {
  seat: number;
  playerId: string;
  userId: string | null;
  name: string;
  stack: number;
  pendingTopUp: number;
  bet: number;
  folded: boolean;
  allIn: boolean;
  sittingOut: boolean;
  away: boolean;
  leaving: boolean;
  toAct: boolean;
}

export interface LiveTable {
  id: string;
  name: string;
  moneyMode: 'PLAY' | 'REAL';
  status: string | null;
  phase: string | null;
  handNumber: number;
  pot: number;
  currentBet: number;
  toAct: string | null;
  turnEndsAt: string | null;
  handStartedAt: string | null;
  handSeconds: number | null;
  runCount: number;
  smallBlind: number;
  bigBlind: number;
  seats: LiveSeat[];
}

/** A player's cash-game record. Money figures are chips from finished real-money sessions. */
export interface CashPlayerRow {
  userId: string;
  username: string;
  active: boolean;
  cashBlockedUntil: string | null;
  cashBlockReason: string | null;
  tablesNow: number;
  atTables: number;
  sessions: number;
  realBoughtIn: number;
  realCashedOut: number;
  net: number;
  hands: number;
  rakeAttributed: number;
  lastPlayedAt: string | null;
}

export interface CashSessionRow {
  id: string;
  tableId: string;
  tableName: string;
  moneyMode: 'PLAY' | 'REAL';
  status: 'OPEN' | 'CLOSED';
  startedAt: string;
  endedAt: string | null;
  smallBlind: number;
  bigBlind: number;
  boughtIn: number;
  buyIns: number;
  cashedOut: number;
  net: number;
  endReason: string | null;
}

export interface CashCurrentSeat {
  tableId: string;
  tableName: string;
  moneyMode: 'PLAY' | 'REAL';
  seat: number;
  stack: number;
  pendingTopUp: number;
  inHand: boolean;
  away: boolean;
  leaving: boolean;
}

export interface CashHandRow {
  settlementId: string;
  tableId: string;
  handNumber: number;
  settledAt: string;
  moneyMode: 'PLAY' | 'REAL';
  totalInPot: number;
  totalRake: number;
  net: number;
}

export interface CashPlayerDetail {
  player: CashPlayerRow;
  wallet: AdminPlayerWallet;
  seats: CashCurrentSeat[];
  sessions: CashSessionRow[];
  recentHands: CashHandRow[];
}

/** Rake taken, grouped one way. Rake in santim. */
export interface RevenueRow {
  key: string;
  label: string;
  rake: number;
  rakedHands: number;
}

export interface CashRevenue {
  from: string;
  to: string;
  totalRake: number;
  rakedHands: number;
  handsPlayed: number;
  averageRakePerRakedHand: number;
  byDay: RevenueRow[];
  byTable: RevenueRow[];
  byGameType: RevenueRow[];
  byPlayer: RevenueRow[];
}

/** One period: gameplay figures, then money figures (santim). */
export interface ReportRow {
  label: string;
  from: string;
  to: string;
  hands: number;
  realHands: number;
  activePlayers: number;
  newPlayers: number;
  returningPlayers: number;
  seatUtilization: number;
  buyIns: number;
  cashOuts: number;
  rake: number;
  rakedHands: number;
}

export interface Ranked {
  key: string;
  label: string;
  value: number;
}

export type ReportPeriod = 'day' | 'week' | 'month';

export interface CashReport {
  period: ReportPeriod;
  from: string;
  to: string;
  rows: ReportRow[];
  total: ReportRow;
  previousTotal: ReportRow;
  realMoneyInPlayNow: number;
  mostActiveTables: Ranked[];
  mostActivePlayers: Ranked[];
}

export interface HandAction {
  player: string;
  action: string;
  amount: number;
  street: string;
  at: string;
}

/** A rake rule as an administrator writes it. */
export interface RakeRuleChange {
  /** "7" or "7.5": at most two decimals. */
  percent: string;
  capChips: number | null;
  minPotChips: number;
  noFlopNoDrop: boolean;
  enabled: boolean;
  reason: string;
}

/** A table's settings. Stakes, seats and buy-in range change only while nobody is seated. */
export interface CashTableSettings {
  name: string;
  smallBlind: number;
  bigBlind: number;
  maxSeats: number;
  /** Left out: a new table takes the platform's default, an existing one keeps its own. */
  minBuyInBb?: number | null;
  maxBuyInBb?: number | null;
  turnSeconds?: number | null;
  reason?: string | null;
}
