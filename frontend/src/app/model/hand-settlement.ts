/**
 * A hand's permanent settlement record, as the server sends it: every seat (what it put in, got
 * back and won, and its answer to running the board twice), every chip given back and why,
 * every pot with who could win it and each share paid from it run by run, and each run's board.
 *
 * A player reading a hand they were in gets their own cards and those the table was shown
 * (`holeCards` null for the rest); an administrator gets every seat's.
 */
export interface HandSettlement {
  id: string;
  gameId: string;
  /** Null once the table is gone. */
  tableName: string | null;
  handNumber: number;
  tournamentId: string | null;
  settledAt: string;
  outcome: 'SHOWDOWN' | 'UNCONTESTED' | 'ABANDONED';
  smallBlind: number;
  bigBlind: number;
  ante: number;
  buttonSeat: number;
  /** 1, or 2 when the board was run twice. */
  runCount: number;
  /** Why "run it once, or twice?" closed; null when nobody was asked. */
  runItOutcome: RunItOutcome | null;
  totalInPot: number;
  totalRefunded: number;
  totalRake: number;
  totalPaid: number;
  summary: string | null;
  seats: SettlementSeat[];
  refunds: SettlementRefund[];
  pots: SettlementPot[];
  runs: SettlementRun[];
}

export type RunItOutcome = 'ALL_TWICE' | 'ONCE' | 'LEFT' | 'TIME_UP';
export type RunItAnswer = 'ONCE' | 'TWICE' | 'NO_ANSWER' | 'LEFT';

export interface SettlementSeat {
  playerId: string;
  playerName: string;
  seatPosition: number;
  /** Its bets in the hand, before anything came back. */
  putIn: number;
  deadMoney: number;
  refunded: number;
  won: number;
  net: number;
  folded: boolean;
  allIn: boolean;
  /** "Ah Kd"; null when the reader may not see them. */
  holeCards: string | null;
  shown: boolean;
  /** Null when the seat was not asked. */
  runItChoice: RunItAnswer | null;
  /** Whether the reader played this seat. */
  mine: boolean;
}

export interface SettlementRefund {
  playerId: string;
  playerName: string;
  amount: number;
  reason: 'UNCALLED' | 'UNWINNABLE';
}

export interface SettlementPot {
  /** 0 is the main pot, then each side pot. */
  index: number;
  amount: number;
  rake: number;
  contested: boolean;
  /** The names of the seats that could win it. */
  eligible: string[];
  runShares: { run: number; amount: number }[];
  payouts: SettlementPayout[];
}

export interface SettlementPayout {
  run: number;
  playerId: string;
  playerName: string;
  amount: number;
  /** Null for a pot nobody else could win, which no card decided. */
  hand: string | null;
}

export interface SettlementRun {
  run: number;
  /** "9h 9d 9c 9s 5h". */
  board: string;
}

/** One line of the settlement records, for administrators. */
export interface HandSettlementSummary {
  id: string;
  gameId: string;
  tableName: string | null;
  handNumber: number;
  tournamentId: string | null;
  settledAt: string;
  outcome: HandSettlement['outcome'];
  runCount: number;
  runItOutcome: RunItOutcome | null;
  totalInPot: number;
  totalPaid: number;
  totalRake: number;
  players: string[];
  /** Who took chips, the most first. */
  winners: string[];
}

/** How a seat's part in running it twice reads. */
export function runItAnswerLabel(answer: RunItAnswer | null): string {
  switch (answer) {
    case 'TWICE': return 'Twice';
    case 'ONCE': return 'Once';
    case 'NO_ANSWER': return 'No answer';
    case 'LEFT': return 'Left the table';
    default: return '';
  }
}

/** Why the question closed, in words. */
export function runItOutcomeLabel(outcome: RunItOutcome | null): string {
  switch (outcome) {
    case 'ALL_TWICE': return 'Everyone chose twice';
    case 'ONCE': return 'A player chose once';
    case 'LEFT': return 'A player left the table';
    case 'TIME_UP': return 'Time ran out';
    default: return '';
  }
}

/** "Main pot", "Side pot 1", ... */
export function potName(index: number): string {
  return index === 0 ? 'Main pot' : `Side pot ${index}`;
}
