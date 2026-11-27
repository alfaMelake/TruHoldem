import { Card } from '../../model/card';
import { Game } from '../../model/game';
import { Player } from '../../model/player';
import { MyTournamentStatus, TournamentDetail, TournamentStanding, TournamentType } from '../../model/tournament';

/**
 * Made-up data for previewing the tournament table page without a server or a running
 * tournament: one tournament, its two tables and the viewer's place in it, in whichever
 * state is being looked at. Development builds only (see preview.interceptor.ts).
 */

export const PREVIEW_TOURNAMENT_ID = 'preview';
/** The viewer's table. */
export const PREVIEW_GAME_ID = 'preview-table';
/** The other table, to watch. */
export const PREVIEW_OTHER_GAME_ID = 'preview-table-2';
export const PREVIEW_PLAYER_ID = 'preview-you';

export type PreviewState =
  | 'your-turn'
  | 'time-bank'
  | 'dead-button'
  | 'hand-for-hand'
  | 'final-table-forming'
  | 'final-table'
  | 'break'
  | 'rebuy'
  | 'paused'
  | 'out'
  | 'finished'
  | 'watching';

export const PREVIEW_STATES: { id: PreviewState; label: string }[] = [
  { id: 'your-turn', label: 'Your turn' },
  { id: 'time-bank', label: 'Opponent on time bank' },
  { id: 'dead-button', label: 'Dead button' },
  { id: 'hand-for-hand', label: 'Hand-for-hand (bubble)' },
  { id: 'final-table-forming', label: 'Final table forming' },
  { id: 'final-table', label: 'Final table' },
  { id: 'break', label: 'Break with add-on' },
  { id: 'rebuy', label: 'Out of chips: rebuy offer' },
  { id: 'paused', label: 'Paused' },
  { id: 'out', label: 'Busted: re-entry offered' },
  { id: 'finished', label: 'Tournament over' },
  { id: 'watching', label: 'Watching another table' },
];

export function previewState(search: string): PreviewState {
  const asked = new URLSearchParams(search).get('state');
  return PREVIEW_STATES.some(s => s.id === asked) ? (asked as PreviewState) : 'your-turn';
}

/** When the page was opened: the clocks count down from it. */
const OPENED = Date.now();
const secondsSinceOpened = () => Math.floor((Date.now() - OPENED) / 1000);

const NAMES = ['Alem', 'Biruk', 'Chaltu', 'Dawit', 'Eden', 'Fikru', 'Genet', 'Hana', 'Iyasu', 'Kidist', 'Lemma', 'Meron'];

const level = (n: number, smallBlind: number, bigBlind: number, ante: number) => ({ level: n, smallBlind, bigBlind, ante });
const LEVELS = [level(1, 50, 100, 0), level(2, 100, 200, 200), level(3, 150, 300, 300), level(4, 200, 400, 400),
  level(5, 300, 600, 600), level(6, 400, 800, 800)];

function typeFor(state: PreviewState): TournamentType {
  if (state === 'break' || state === 'rebuy') return 'REBUY';
  if (state === 'out') return 'REENTRY';
  return 'FREEZEOUT';
}

/** How many are left, for each state: the bubble and the final table need fewer. */
function playersLeft(state: PreviewState): number {
  switch (state) {
    case 'hand-for-hand': return 4;
    case 'final-table-forming': return 6;
    case 'final-table': return 6;
    case 'finished': return 0;
    default: return 11;
  }
}

function standings(state: PreviewState): TournamentStanding[] {
  const left = playersLeft(state);
  const finished = state === 'finished';
  return NAMES.map((name, i) => {
    const you = i === 1;
    const rank = i + 1;
    const out = finished || rank > left || (state === 'out' && you);
    const tableNumber = state.startsWith('final') ? 1 : (rank % 2) + 1;
    const place = out ? (finished ? rank : (state === 'out' && you ? null : rank)) : null;
    return {
      rank,
      entryId: `entry-${i}`,
      playerId: you ? PREVIEW_PLAYER_ID : `player-${i}`,
      playerName: you ? 'You' : name,
      entryNumber: 1,
      chips: out ? 0 : Math.max(1200, 32000 - i * 2600),
      status: out ? (finished ? 'FINISHED' : 'ELIMINATED') : state === 'rebuy' && you ? 'AWAITING_REBUY' : 'PLAYING',
      finishPosition: place,
      prizeWon: place === 1 ? 6500 : place === 2 ? 3250 : place === 3 ? 1950 : place === 4 ? 1300 : 0,
      rebuysUsed: 0,
      addOnsUsed: 0,
      tableId: out ? null : `table-${tableNumber}`,
      tableNumber: out ? null : tableNumber,
    } as TournamentStanding;
  });
}

export function previewDetail(state: PreviewState): TournamentDetail {
  const type = typeFor(state);
  const left = playersLeft(state);
  const currentLevel = state === 'final-table' || state === 'finished' ? 5 : 3;
  const levelSeconds = 10 * 60;
  const onBreak = state === 'break';
  const finished = state === 'finished';
  const finalTable = state === 'final-table';
  const tables = finished ? [] : finalTable
    ? [{ id: 'table-1', gameId: PREVIEW_GAME_ID, tableNumber: 3, playerCount: 6, isFinalTable: true, playerIds: [] }]
    : [
      { id: 'table-1', gameId: PREVIEW_OTHER_GAME_ID, tableNumber: 1, playerCount: Math.ceil(left / 2), isFinalTable: false, playerIds: [] },
      { id: 'table-2', gameId: PREVIEW_GAME_ID, tableNumber: 2, playerCount: Math.floor(left / 2), isFinalTable: false, playerIds: [] },
    ];
  return {
    id: PREVIEW_TOURNAMENT_ID,
    name: 'Friday Night Freezeout',
    description: 'A preview of the tournament table page, with made-up data.',
    type,
    status: finished ? 'COMPLETED' : state === 'paused' ? 'PAUSED' : onBreak ? 'ON_BREAK'
      : finalTable ? 'FINAL_TABLE' : state === 'out' ? 'LATE_REGISTRATION' : 'RUNNING',
    stateVersion: 1,
    createdByUserId: 'organiser',
    createdByName: 'abebe',
    registeredPlayers: 12,
    uniquePlayers: 12,
    playersRemaining: left,
    minPlayers: 4,
    maxPlayers: 30,
    seatsPerTable: 9,
    currentLevel,
    currentBlinds: LEVELS[currentLevel - 1],
    nextBlinds: LEVELS[currentLevel],
    secondsToNextLevel: levelSeconds - (secondsSinceOpened() % levelSeconds),
    levelDurationMinutes: 10,
    blindLevels: LEVELS,
    breakEveryLevels: 4,
    breakDurationMinutes: 5,
    secondsLeftInBreak: onBreak ? 300 - (secondsSinceOpened() % 300) : 0,
    onBreak,
    handForHand: state === 'hand-for-hand',
    finalTablePending: state === 'final-table-forming',
    scheduledStartTime: null,
    registrationOpensAt: null,
    registrationOpen: false,
    lateRegistrationLevels: 4,
    lateRegistrationOpen: state === 'out',
    startingChips: 10000,
    averageStack: left ? Math.round(120000 / left) : 0,
    chipLeaderStack: 32000,
    chipLeaderName: 'Alem',
    buyIn: 1000,
    prizePool: 13000,
    payoutsFinal: state !== 'out',
    payoutStructure: [50, 25, 15, 10],
    payouts: [
      { position: 1, percentage: 50, amount: 6500 },
      { position: 2, percentage: 25, amount: 3250 },
      { position: 3, percentage: 15, amount: 1950 },
      { position: 4, percentage: 10, amount: 1300 },
    ],
    paidPositions: 4,
    rebuyAmount: type === 'REBUY' ? 1000 : 0,
    rebuyDeadlineLevel: type === 'REBUY' ? 4 : 0,
    maxRebuys: type === 'REBUY' ? 3 : 0,
    rebuyPeriodOpen: state === 'rebuy',
    addOnAmount: type === 'REBUY' ? 1000 : 0,
    addOnChips: type === 'REBUY' ? 15000 : 0,
    addOnWindowOpen: onBreak,
    maxReentries: type === 'REENTRY' ? 2 : 0,
    totalRebuys: 0,
    totalAddOns: 0,
    waitlistEnabled: false,
    waitlistCount: 0,
    timeBankSeconds: 30,
    tableCount: tables.length,
    tables,
    players: standings(state),
    createdAt: new Date(OPENED - 3600_000).toISOString(),
    startTime: new Date(OPENED - 1800_000).toISOString(),
    endTime: finished ? new Date(OPENED).toISOString() : null,
    duration: finished ? '2h 14m' : '30m',
  };
}

export function previewMe(state: PreviewState): MyTournamentStatus {
  const seated = !['out', 'finished', 'watching'].includes(state);
  return {
    registered: state !== 'watching',
    organiser: false,
    canControl: false,
    admin: false,
    playerId: PREVIEW_PLAYER_ID,
    entryId: state === 'watching' ? null : 'entry-1',
    entryNumber: state === 'watching' ? 0 : 1,
    status: state === 'watching' ? null : state === 'out' ? 'ELIMINATED' : state === 'finished' ? 'FINISHED'
      : state === 'rebuy' ? 'AWAITING_REBUY' : 'PLAYING',
    chips: state === 'rebuy' ? 0 : 28600,
    pendingChips: 0,
    tableId: seated ? 'table-2' : null,
    tableNumber: seated ? (state === 'final-table' ? 3 : 2) : null,
    gameId: seated ? PREVIEW_GAME_ID : null,
    canRebuy: state === 'rebuy',
    rebuysUsed: 0,
    canAddOn: state === 'break',
    awaitingRebuy: state === 'rebuy',
    rebuySecondsLeft: state === 'rebuy' ? 45 - (secondsSinceOpened() % 45) : 0,
    canReenter: state === 'out',
    reentriesLeft: state === 'out' ? 2 : 0,
    finishPosition: state === 'finished' ? 2 : null,
    prizeWon: state === 'finished' ? 3250 : 0,
    timeBankSeconds: 24,
    canRegister: false,
    canUnregister: false,
    waitlisted: false,
    waitlistPosition: 0,
    canJoinWaitlist: false,
  };
}

// --------------------------------------------------------------- the table --

const card = (value: Card['value'], suit: Card['suit']) => new Card(suit, value);

function seat(seatPosition: number, id: string, name: string, chips: number, extra: Partial<Player> = {}): Player {
  return Object.assign(new Player(), {
    id, name, hand: [], cardCount: 2, revealed: false, chips, betAmount: 0, totalBetInRound: 0, folded: false,
    sittingOut: false, leaving: false, isAllIn: false, hasActed: false, seatPosition, shownCards: 0, away: false,
    refillSecondsRemaining: null, pendingTopUp: 0, avatarUrl: null, canRaise: true, waitingForBigBlind: false,
    postBlindNow: false, missedSmallBlind: false, missedBigBlind: false, timeBankSeconds: 30, usingTimeBank: false,
  }, extra);
}

/** What the viewer did at their table, applied over the made-up hand until the page is reloaded. */
export interface PreviewMove {
  action: string;
  amount: number;
}

export function previewGame(state: PreviewState, gameId: string, moves: PreviewMove[]): Game {
  const finalTable = state === 'final-table';
  const flop = state === 'your-turn' || state === 'time-bank' || state === 'hand-for-hand';
  const blinds = LEVELS[(finalTable ? 5 : 3) - 1];
  const viewing = gameId === PREVIEW_GAME_ID && state !== 'watching';
  const heroCards = [card('ACE', 'HEARTS'), card('KING', 'SPADES')];

  const players: Player[] = [
    seat(0, 'p-alem', 'Alem', 30400, { betAmount: flop ? 600 : blinds.bigBlind, totalBetInRound: flop ? 600 : blinds.bigBlind, hasActed: flop }),
    seat(1, PREVIEW_PLAYER_ID, 'You', 28600, { hand: viewing ? heroCards : [] }),
    seat(3, 'p-chaltu', 'Chaltu', 21000, { folded: flop }),
    seat(5, 'p-dawit', 'Dawit', 14200, { betAmount: flop ? 600 : 0, totalBetInRound: flop ? 600 : 0, hasActed: flop }),
    seat(6, 'p-eden', 'Eden', 9800, { usingTimeBank: state === 'time-bank', timeBankSeconds: state === 'time-bank' ? 30 : 30 }),
    seat(8, 'p-fikru', 'Fikru', 4100, { sittingOut: state === 'dead-button' }),
  ];
  if (finalTable) players.push(seat(4, 'p-genet', 'Genet', 18800), seat(7, 'p-hana', 'Hana', 7600));

  // Who is on the clock, and how long they have: it starts over every turn's length.
  const turnSeconds = state === 'time-bank' ? 30 : 40;
  const hero = players.find(p => p.id === PREVIEW_PLAYER_ID)!;
  // Out of chips, waiting on a rebuy: the stack is empty and the hand goes on without it.
  if (state === 'rebuy') { hero.chips = 0; hero.folded = true; }
  let current = state === 'time-bank' || state === 'rebuy' || !viewing
    ? players.findIndex(p => p.id === 'p-eden')
    : players.findIndex(p => p.id === PREVIEW_PLAYER_ID);
  let currentBet = flop ? 600 : blinds.bigBlind;

  // The viewer's own moves, played over the made-up hand.
  for (const move of moves) {
    if (players[current]?.id !== PREVIEW_PLAYER_ID) break;
    hero.hasActed = true;
    if (move.action === 'FOLD') hero.folded = true;
    if (move.action === 'CALL') { hero.chips -= currentBet - hero.betAmount; hero.betAmount = currentBet; }
    if (move.action === 'RAISE' || move.action === 'BET') {
      const to = Math.max(move.amount, currentBet * 2);
      hero.chips -= to - hero.betAmount; hero.betAmount = to; currentBet = to;
    }
    if (move.action === 'ALL_IN') { hero.betAmount += hero.chips; hero.chips = 0; hero.isAllIn = true; currentBet = Math.max(currentBet, hero.betAmount); }
    hero.totalBetInRound = hero.betAmount;
    // The turn passes to the next player still in.
    for (let i = 1; i <= players.length; i++) {
      const next = (current + i) % players.length;
      if (!players[next].folded && !players[next].sittingOut && !players[next].isAllIn) { current = next; break; }
    }
  }

  const bets = players.reduce((sum, p) => sum + p.betAmount, 0);
  const ante = blinds.ante;
  const deadButton = state === 'dead-button';
  const game = Object.assign(new Game(), {
    id: gameId,
    name: `Friday Night Freezeout · Table ${finalTable ? 3 : gameId === PREVIEW_GAME_ID ? 2 : 1}`,
    maxSeats: 9,
    tableStatus: 'RUNNING',
    players,
    viewerPlayerId: viewing ? PREVIEW_PLAYER_ID : undefined,
    communityCards: flop ? [card('KING', 'HEARTS'), card('SEVEN', 'CLUBS'), card('TWO', 'DIAMONDS')] : [],
    currentPot: bets + ante + (flop ? 1300 : blinds.smallBlind),
    phase: flop ? 'FLOP' : 'PRE_FLOP',
    currentPlayerIndex: current,
    currentBet,
    smallBlind: blinds.smallBlind,
    bigBlind: blinds.bigBlind,
    dealerPosition: deadButton ? 3 : 2,
    isFinished: false,
    handNumber: 47,
    lastRaiseAmount: blinds.bigBlind,
    minRaiseAmount: blinds.bigBlind,
    minRaiseTo: currentBet + blinds.bigBlind,
    turnSeconds,
    turnSecondsRemaining: turnSeconds - (secondsSinceOpened() % turnSeconds),
    tournamentId: PREVIEW_TOURNAMENT_ID,
    ante,
    rabbitCards: [],
    runningOut: false,
    straddleOpen: false,
    straddleAmount: 0,
    straddleSeconds: 0,
    actionSequence: 100 + moves.length,
    pots: [],
    // A dead button sits on an empty seat: the player who would have had it went out.
    buttonSeat: deadButton ? 7 : 3,
    deadButton,
    winnerIds: [],
  });
  return game as Game;
}

export function previewStats(name: string) {
  const seed = name.length * 7;
  return {
    playerName: name, handsPlayed: 120 + seed, handsWon: 30 + seed % 20, winRate: 24 + (seed % 10), netProfit: 0,
    vpip: 18 + (seed % 25), pfr: 12 + (seed % 15), aggressionFactor: 2.1, wtsd: 26, wonAtShowdown: 52,
    biggestPotWon: 14000 + seed * 100, longestWinStreak: 4, totalSessions: 9,
  };
}
