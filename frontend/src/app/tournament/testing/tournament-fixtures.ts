import {
  BlindLevel,
  MyTournamentStatus,
  TournamentDetail,
  TournamentStanding,
  TournamentSummary,
} from '../../model/tournament';

/** Test data shaped exactly like the server's tournament payloads. */

export function blindLevel(level = 1, overrides: Partial<BlindLevel> = {}): BlindLevel {
  return { level, smallBlind: 10 * level, bigBlind: 20 * level, ante: 0, ...overrides };
}

export function standing(rank: number, overrides: Partial<TournamentStanding> = {}): TournamentStanding {
  return {
    rank,
    playerId: `player-${rank}`,
    playerName: `Player ${rank}`,
    chips: 1500,
    status: 'PLAYING',
    finishPosition: null,
    prizeWon: 0,
    rebuysUsed: 0,
    addOnsUsed: 0,
    bountiesCollected: 0,
    bountyValue: 0,
    tableId: 'table-1',
    tableNumber: 1,
    ...overrides,
  };
}

export function summary(overrides: Partial<TournamentSummary> = {}): TournamentSummary {
  return {
    id: 'tournament-1',
    name: 'Sunday Cup',
    type: 'FREEZEOUT',
    status: 'REGISTERING',
    registeredPlayers: 4,
    playersRemaining: 4,
    maxPlayers: 9,
    buyIn: 100,
    startingChips: 1500,
    prizePool: 400,
    currentLevel: 1,
    smallBlind: 10,
    bigBlind: 20,
    levelDurationMinutes: 15,
    lateRegistrationOpen: false,
    createdByName: 'organiser',
    scheduledStartTime: null,
    createdAt: '2026-10-10T10:00:00Z',
    startTime: null,
    ...overrides,
  };
}

export function detail(overrides: Partial<TournamentDetail> = {}): TournamentDetail {
  return {
    id: 'tournament-1',
    name: 'Sunday Cup',
    type: 'FREEZEOUT',
    status: 'REGISTERING',
    createdByUserId: 'organiser-id',
    createdByName: 'organiser',
    registeredPlayers: 4,
    playersRemaining: 4,
    minPlayers: 2,
    maxPlayers: 9,
    seatsPerTable: 9,
    currentLevel: 1,
    currentBlinds: blindLevel(1),
    nextBlinds: blindLevel(2),
    secondsToNextLevel: 900,
    levelDurationMinutes: 15,
    blindLevels: [blindLevel(1), blindLevel(2), blindLevel(3, { ante: 5 }), blindLevel(4, { ante: 10 })],
    breakEveryLevels: 2,
    breakDurationMinutes: 5,
    secondsLeftInBreak: 0,
    onBreak: false,
    handForHand: false,
    scheduledStartTime: null,
    lateRegistrationLevels: 0,
    lateRegistrationOpen: false,
    startingChips: 1500,
    averageStack: 1500,
    chipLeaderStack: 1500,
    chipLeaderName: 'Player 1',
    buyIn: 100,
    prizePool: 400,
    payoutStructure: [65, 35],
    payouts: [
      { position: 1, percentage: 65, amount: 260 },
      { position: 2, percentage: 35, amount: 140 },
    ],
    paidPositions: 2,
    rebuyAmount: 0,
    rebuyDeadlineLevel: 0,
    maxRebuys: 0,
    rebuyPeriodOpen: false,
    addOnAmount: 0,
    addOnChips: 0,
    addOnWindowOpen: false,
    bountyAmount: 0,
    totalRebuys: 0,
    totalAddOns: 0,
    tableCount: 0,
    tables: [],
    players: [standing(1), standing(2), standing(3), standing(4)],
    createdAt: '2026-10-10T10:00:00Z',
    startTime: null,
    endTime: null,
    duration: null,
    ...overrides,
  };
}

export function me(overrides: Partial<MyTournamentStatus> = {}): MyTournamentStatus {
  return {
    registered: false,
    organiser: false,
    playerId: 'me-id',
    status: null,
    chips: 0,
    pendingChips: 0,
    tableId: null,
    tableNumber: null,
    gameId: null,
    canRebuy: false,
    rebuysUsed: 0,
    canAddOn: false,
    awaitingRebuy: false,
    rebuySecondsLeft: 0,
    finishPosition: null,
    prizeWon: 0,
    bountiesCollected: 0,
    canRegister: true,
    canUnregister: false,
    ...overrides,
  };
}
