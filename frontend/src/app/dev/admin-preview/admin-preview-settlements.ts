import { HandSettlement, HandSettlementSummary } from '../../model/hand-settlement';

/**
 * Sample settlement records for the admin preview (development builds only): a four-way hand
 * run twice, with a folded blind, ties on both runs and odd chips -- the audit's worked example
 * P2 -- and a plain heads-up hand run once.
 */
const FOUR_WAY: HandSettlement = {
  id: 'preview-settlement-1',
  gameId: 'preview-table-1',
  tableName: 'London #2',
  handNumber: 42,
  tournamentId: null,
  settledAt: '2026-11-29T12:41:08Z',
  outcome: 'SHOWDOWN',
  smallBlind: 10,
  bigBlind: 20,
  ante: 0,
  buttonSeat: 0,
  runCount: 2,
  runItOutcome: 'ALL_TWICE',
  totalInPot: 1868,
  totalRefunded: 0,
  totalRake: 0,
  totalPaid: 1868,
  summary: 'Main pot 922, eligible [D, A, C] -> D 385, A 383, C 154. Side pot 1 946, eligible [A, C] -> A 709, C 237. '
    + 'Run it twice: run 1 9h 9d 9c 9s 5h, run 2 As Ks Qs Js Ts.',
  seats: [
    { playerId: 'a', playerName: 'Abebe', seatPosition: 0, putIn: 777, deadMoney: 0, refunded: 0, won: 1092, net: 315,
      folded: false, allIn: true, holeCards: 'Kc 7d', shown: true, runItChoice: 'TWICE', mine: false },
    { playerId: 'b', playerName: 'Bethlehem', seatPosition: 1, putIn: 10, deadMoney: 0, refunded: 0, won: 0, net: -10,
      folded: true, allIn: false, holeCards: '2c 3c', shown: false, runItChoice: null, mine: false },
    { playerId: 'c', playerName: 'Chaltu', seatPosition: 2, putIn: 777, deadMoney: 0, refunded: 0, won: 391, net: -386,
      folded: false, allIn: false, holeCards: 'Qh 8c', shown: true, runItChoice: 'TWICE', mine: false },
    { playerId: 'd', playerName: 'Dawit', seatPosition: 3, putIn: 304, deadMoney: 0, refunded: 0, won: 385, net: 81,
      folded: false, allIn: true, holeCards: 'Kd 6c', shown: true, runItChoice: 'TWICE', mine: false },
  ],
  refunds: [],
  pots: [
    { index: 0, amount: 922, rake: 0, contested: true, eligible: ['Dawit', 'Abebe', 'Chaltu'],
      runShares: [{ run: 1, amount: 461 }, { run: 2, amount: 461 }],
      payouts: [
        { run: 1, playerId: 'd', playerName: 'Dawit', amount: 231, hand: 'Four of a Kind, Nines' },
        { run: 1, playerId: 'a', playerName: 'Abebe', amount: 230, hand: 'Four of a Kind, Nines' },
        { run: 2, playerId: 'c', playerName: 'Chaltu', amount: 154, hand: 'Royal Flush' },
        { run: 2, playerId: 'd', playerName: 'Dawit', amount: 154, hand: 'Royal Flush' },
        { run: 2, playerId: 'a', playerName: 'Abebe', amount: 153, hand: 'Royal Flush' },
      ] },
    { index: 1, amount: 946, rake: 0, contested: true, eligible: ['Abebe', 'Chaltu'],
      runShares: [{ run: 1, amount: 473 }, { run: 2, amount: 473 }],
      payouts: [
        { run: 1, playerId: 'a', playerName: 'Abebe', amount: 473, hand: 'Four of a Kind, Nines' },
        { run: 2, playerId: 'c', playerName: 'Chaltu', amount: 237, hand: 'Royal Flush' },
        { run: 2, playerId: 'a', playerName: 'Abebe', amount: 236, hand: 'Royal Flush' },
      ] },
  ],
  runs: [{ run: 1, board: '9h 9d 9c 9s 5h' }, { run: 2, board: 'As Ks Qs Js Ts' }],
};

const HEADS_UP: HandSettlement = {
  id: 'preview-settlement-2',
  gameId: 'preview-table-1',
  tableName: 'London #2',
  handNumber: 41,
  tournamentId: null,
  settledAt: '2026-11-29T12:39:51Z',
  outcome: 'SHOWDOWN',
  smallBlind: 10,
  bigBlind: 20,
  ante: 0,
  buttonSeat: 3,
  runCount: 1,
  runItOutcome: 'ONCE',
  totalInPot: 2000,
  totalRefunded: 0,
  totalRake: 0,
  totalPaid: 2000,
  summary: 'Main pot 2000, eligible [Abebe, Dawit] -> Abebe 2000.',
  seats: [
    { playerId: 'a', playerName: 'Abebe', seatPosition: 0, putIn: 1000, deadMoney: 0, refunded: 0, won: 2000, net: 1000,
      folded: false, allIn: true, holeCards: 'As Ah', shown: true, runItChoice: 'TWICE', mine: false },
    { playerId: 'd', playerName: 'Dawit', seatPosition: 3, putIn: 1000, deadMoney: 0, refunded: 0, won: 0, net: -1000,
      folded: false, allIn: true, holeCards: 'Ks Kh', shown: true, runItChoice: 'ONCE', mine: false },
  ],
  refunds: [],
  pots: [
    { index: 0, amount: 2000, rake: 0, contested: true, eligible: ['Abebe', 'Dawit'],
      runShares: [{ run: 1, amount: 2000 }],
      payouts: [{ run: 1, playerId: 'a', playerName: 'Abebe', amount: 2000, hand: 'One Pair, Aces' }] },
  ],
  runs: [{ run: 1, board: '2c 7d 9h 4s Jc' }],
};

const ALL = [FOUR_WAY, HEADS_UP];

function summary(s: HandSettlement): HandSettlementSummary {
  return {
    id: s.id, gameId: s.gameId, tableName: s.tableName, handNumber: s.handNumber, tournamentId: s.tournamentId,
    settledAt: s.settledAt, outcome: s.outcome, runCount: s.runCount, runItOutcome: s.runItOutcome,
    totalInPot: s.totalInPot, totalPaid: s.totalPaid, totalRake: s.totalRake,
    players: s.seats.map(seat => seat.playerName),
    winners: [...s.seats].filter(seat => seat.won > 0).sort((x, y) => y.won - x.won).map(seat => seat.playerName),
  };
}

/** The sample records, narrowed as the server narrows them. */
export function previewSettlements(gameId: string | null, handNumber: number | null): HandSettlementSummary[] {
  return ALL
    .filter(s => !gameId || s.gameId === gameId)
    .filter(s => handNumber === null || s.handNumber === handNumber)
    .map(summary);
}

/** One sample record in full; null for an unknown id. */
export function previewSettlement(id: string): HandSettlement | null {
  return ALL.find(s => s.id === id) ?? null;
}
