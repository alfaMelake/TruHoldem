import {
  AdminAudit,
  AdminEntry,
  AdminEvent,
  AdminOverview,
  AdminTable,
  AdminTournamentDetail,
  CreateTournamentRequest,
  TournamentDetail,
  TournamentStatus,
  TournamentSummary,
} from '../../model/tournament';
import { PREVIEW_GAME_ID, PREVIEW_OTHER_GAME_ID, PREVIEW_TOURNAMENT_ID, previewDetail } from '../tournament-preview/preview-data';

/**
 * Sample tournaments for the admin dashboard's preview, and the administration API they
 * answer, held in the browser. Every action works on them the way the server would -- a
 * pause pauses, a disqualification takes the chips out of play, a correction moves chips --
 * and is written to the tournament's events and the audit log. Reloading the page starts over.
 * Development builds only (see admin-preview.interceptor.ts).
 */

export class PreviewRefusal extends Error {
  constructor(readonly status: number, message: string) {
    super(message);
  }
}

const ACTOR = 'you (preview)';
/** A detached copy, so the pages never hold the preview's own objects (all of it is plain JSON). */
const copy = <T>(value: T): T => JSON.parse(JSON.stringify(value)) as T;
const names = ['Alem', 'Biruk', 'Chaltu', 'Dawit', 'Eden', 'Fikru', 'Genet', 'Hana', 'Iyasu', 'Kidist', 'Lemma', 'Meron'];
const now = () => new Date().toISOString();
const ago = (minutes: number) => new Date(Date.now() - minutes * 60_000).toISOString();

function entry(i: number, overrides: Partial<AdminEntry> = {}): AdminEntry {
  return {
    entryId: `e-${i}-${Math.random().toString(36).slice(2, 7)}`,
    playerId: `p-${i}`,
    playerName: names[i % names.length],
    entryNumber: 1,
    status: 'PLAYING',
    chips: 10000,
    pendingChips: 0,
    tableNumber: null,
    finishPosition: null,
    prizeWon: 0,
    prizeWithheld: 0,
    rebuysUsed: 0,
    addOnsUsed: 0,
    timeBankSeconds: 30,
    bustedAt: null,
    disqualifiedReason: null,
    registeredAt: ago(90 - i),
    ...overrides,
  };
}

function seatsFor(entries: AdminEntry[], toAct: number): AdminTable['seats'] {
  return entries.map((e, i) => ({
    playerId: e.playerId, playerName: e.playerName, seat: [0, 1, 3, 5, 6, 8][i] ?? i, chips: e.chips,
    bet: i === 0 ? 300 : i === 1 ? 150 : 0, folded: i === 2, allIn: false, sittingOut: false,
    toAct: i === toAct, timeBankSeconds: e.timeBankSeconds, consecutiveTimeouts: i === 4 ? 2 : 0,
  }));
}

/** The running one: two tables of six, eleven left of twelve. */
function running(): AdminTournamentDetail {
  const t = previewDetail('your-turn');
  const chips = [32000, 28600, 26800, 24200, 21600, 19000, 16400, 13800, 11200, 8600, 6000];
  const entries = names.map((_, i) => i < 11
    ? entry(i, { chips: chips[i], tableNumber: (i % 2) + 1, timeBankSeconds: 30 - i })
    : entry(i, { status: 'ELIMINATED', chips: 0, bustedAt: ago(12), finishPosition: null }));
  const t1 = entries.filter(e => e.tableNumber === 1);
  const t2 = entries.filter(e => e.tableNumber === 2);
  const level = t.currentBlinds;
  return {
    tournament: { ...t, id: PREVIEW_TOURNAMENT_ID, status: 'RUNNING', registeredPlayers: 12, playersRemaining: 11 },
    entries,
    waitlist: [],
    tables: [
      { tableId: 'table-1', gameId: PREVIEW_OTHER_GAME_ID, tableNumber: 1, finalTable: false, tableStatus: 'RUNNING',
        handNumber: 52, phase: 'TURN', pot: 2400, buttonSeat: 3, deadButton: false, smallBlind: level.smallBlind,
        bigBlind: level.bigBlind, ante: level.ante, seats: seatsFor(t1, 3) },
      { tableId: 'table-2', gameId: PREVIEW_GAME_ID, tableNumber: 2, finalTable: false, tableStatus: 'RUNNING',
        handNumber: 47, phase: 'FLOP', pot: 1600, buttonSeat: 7, deadButton: true, smallBlind: level.smallBlind,
        bigBlind: level.bigBlind, ante: level.ante, seats: seatsFor(t2, 1) },
    ],
    integrity: { chipsExpected: chips.reduce((sum, c) => sum + c, 0), chipsAccountedFor: 0, prizePool: t.prizePool,
      prizesAwarded: 0, fieldFinal: false, duplicatePlaces: [], missingPlaces: [], ok: true },
    events: [],
    audit: [],
  };
}

/** One not started: a re-entry tournament for tomorrow, with a waiting list. */
function registering(): AdminTournamentDetail {
  const base = previewDetail('your-turn');
  const tomorrow = new Date(Date.now() + 24 * 3600_000);
  tomorrow.setHours(20, 0, 0, 0);
  const t: TournamentDetail = {
    ...base, id: 'preview-sunday', name: 'Sunday Re-entry Cup', type: 'REENTRY', status: 'REGISTERING',
    description: 'Bust early? Buy another entry while late registration is open.',
    registeredPlayers: 9, uniquePlayers: 9, playersRemaining: 9, maxPlayers: 9, minPlayers: 4, seatsPerTable: 9,
    currentLevel: 1, currentBlinds: base.blindLevels[0], nextBlinds: base.blindLevels[1], scheduledStartTime: tomorrow.toISOString(),
    registrationOpen: true, lateRegistrationOpen: false, lateRegistrationLevels: 4, maxReentries: 2, buyIn: 200,
    prizePool: 1800, payoutsFinal: false, waitlistEnabled: true, waitlistCount: 2, tables: [], tableCount: 0,
    players: [], startTime: null,
  };
  return {
    tournament: t,
    entries: names.slice(0, 9).map((_, i) => entry(i, { status: 'REGISTERED', chips: 10000 })),
    waitlist: [
      { id: 'w-1', playerId: 'p-w1', playerName: 'Nahom', position: 1, joinedAt: ago(20) },
      { id: 'w-2', playerId: 'p-w2', playerName: 'Selam', position: 2, joinedAt: ago(8) },
    ],
    tables: [],
    integrity: { chipsExpected: 0, chipsAccountedFor: 0, prizePool: 1800, prizesAwarded: 0, fieldFinal: false,
      duplicatePlaces: [], missingPlaces: [], ok: true },
    events: [],
    audit: [],
  };
}

/** One finished: a Sit & Go of six, with its results. */
function finished(): AdminTournamentDetail {
  const base = previewDetail('finished');
  const prizes = [210, 90, 0, 0, 0, 0];
  const t: TournamentDetail = {
    ...base, id: 'preview-quick', name: 'Quick Sit & Go', type: 'SIT_AND_GO', status: 'COMPLETED', registeredPlayers: 6,
    uniquePlayers: 6, playersRemaining: 0, maxPlayers: 6, minPlayers: 6, seatsPerTable: 6, buyIn: 50, prizePool: 300,
    payoutStructure: [70, 30], payouts: [{ position: 1, percentage: 70, amount: 210 }, { position: 2, percentage: 30, amount: 90 }],
    paidPositions: 2, payoutsFinal: true,
  };
  return {
    tournament: t,
    entries: names.slice(0, 6).map((_, i) => entry(i, { status: 'FINISHED', chips: i === 0 ? 9000 : 0, finishPosition: i + 1,
      prizeWon: prizes[i], bustedAt: i === 0 ? null : ago(30 - i) })),
    waitlist: [],
    tables: [],
    integrity: { chipsExpected: 9000, chipsAccountedFor: 9000, prizePool: 300, prizesAwarded: 300, fieldFinal: true,
      duplicatePlaces: [], missingPlaces: [], ok: true },
    events: [],
    audit: [],
  };
}

// ------------------------------------------------------------------ state --

const tournaments = new Map<string, AdminTournamentDetail>();
const auditTrail: AdminAudit[] = [];
let created = 0;

function seed(): void {
  if (tournaments.size) return;
  for (const d of [running(), registering(), finished()]) {
    tournaments.set(d.tournament.id, d);
    record(d, 'TOURNAMENT_CREATED', { players: d.tournament.maxPlayers });
  }
  const live = tournaments.get(PREVIEW_TOURNAMENT_ID)!;
  record(live, 'TOURNAMENT_STARTED', { tables: 2 });
  record(live, 'PLAYER_BUSTED', { playerName: 'Meron', playersRemaining: 11 });
  record(live, 'BLIND_LEVEL_INCREASED', { level: 3 });
  record(tournaments.get('preview-quick')!, 'TOURNAMENT_COMPLETED', { winner: 'Alem' });
  audit(live, 'TOURNAMENT_PAUSED', 'Server maintenance', 'TOURNAMENT', live.tournament.id, ago(40));
  audit(live, 'TOURNAMENT_RESUMED', null, 'TOURNAMENT', live.tournament.id, ago(35));
}

function record(d: AdminTournamentDetail, type: string, data: Record<string, unknown>): void {
  const sequence = (d.events[0]?.sequence ?? 0) + 1;
  d.events.unshift({ sequence, type, data: JSON.stringify(data), createdAt: now() });
  d.tournament = { ...d.tournament, stateVersion: sequence };
}

function audit(d: AdminTournamentDetail | null, action: string, reason: string | null, targetType: string,
               targetId: string | null, at = now(), details: string | null = null): void {
  const row: AdminAudit = {
    id: `a-${auditTrail.length + 1}`, actorName: ACTOR, action, targetType, targetId,
    tournamentId: d?.tournament.id ?? null, reason, details, createdAt: at,
  };
  auditTrail.unshift(row);
  d?.audit.unshift(row);
}

function find(id: string): AdminTournamentDetail {
  seed();
  const d = tournaments.get(id);
  if (!d) throw new PreviewRefusal(404, 'Tournament not found');
  return d;
}

function needReason(reason: unknown): string {
  if (typeof reason !== 'string' || !reason.trim()) {
    throw new PreviewRefusal(400, 'Give a reason: it is recorded in the audit log');
  }
  return reason.trim();
}

function setStatus(d: AdminTournamentDetail, status: TournamentStatus): void {
  d.tournament = { ...d.tournament, status };
}

function chipsInPlay(d: AdminTournamentDetail): number {
  return d.entries.filter(e => ['PLAYING', 'AWAITING_REBUY', 'REGISTERED'].includes(e.status)).reduce((s, e) => s + e.chips, 0);
}

function summary(d: AdminTournamentDetail): TournamentSummary {
  const t = d.tournament;
  return {
    id: t.id, name: t.name, type: t.type, status: t.status, registeredPlayers: d.entries.length,
    playersRemaining: t.playersRemaining, maxPlayers: t.maxPlayers, buyIn: t.buyIn, startingChips: t.startingChips,
    prizePool: t.prizePool, currentLevel: t.currentLevel, smallBlind: t.currentBlinds.smallBlind, bigBlind: t.currentBlinds.bigBlind,
    levelDurationMinutes: t.levelDurationMinutes, lateRegistrationOpen: t.lateRegistrationOpen, createdByName: t.createdByName,
    scheduledStartTime: t.scheduledStartTime, registrationOpensAt: t.registrationOpensAt, createdAt: t.createdAt, startTime: t.startTime,
  };
}

// --------------------------------------------------------------- reading --

export function previewOverview(): AdminOverview {
  seed();
  const all = [...tournaments.values()];
  const counts: Partial<Record<TournamentStatus, number>> = {};
  all.forEach(d => (counts[d.tournament.status] = (counts[d.tournament.status] ?? 0) + 1));
  const by = (test: (s: TournamentStatus) => boolean) => all.filter(d => test(d.tournament.status)).map(summary);
  return {
    counts,
    scheduled: by(s => s === 'REGISTERING'),
    inProgress: by(s => !['REGISTERING', 'COMPLETED', 'CANCELLED'].includes(s)),
    completed: by(s => s === 'COMPLETED'),
    cancelled: by(s => s === 'CANCELLED'),
  };
}

export function previewAdminDetail(id: string): AdminTournamentDetail {
  const d = find(id);
  const expected = d.tournament.status === 'REGISTERING' ? 0 : d.integrity.chipsExpected;
  const found = d.tournament.status === 'REGISTERING' || d.tournament.status === 'COMPLETED' ? expected : chipsInPlay(d);
  return copy({ ...d, integrity: { ...d.integrity, chipsAccountedFor: found, ok: found === expected } });
}

export function previewEvents(id: string, after: number): AdminEvent[] {
  return find(id).events.filter(e => e.sequence > after).slice().reverse();
}

export function previewAudit(): AdminAudit[] {
  seed();
  return copy(auditTrail);
}

// --------------------------------------------------------------- actions --

export function previewCreate(request: CreateTournamentRequest): { id: string } {
  seed();
  const base = registering();
  const id = `preview-new-${++created}`;
  const d: AdminTournamentDetail = {
    ...base,
    tournament: { ...base.tournament, ...settingsOf(request), id, createdByName: ACTOR, registeredPlayers: 0,
      uniquePlayers: 0, playersRemaining: 0, prizePool: 0, waitlistCount: 0 },
    entries: [],
    waitlist: [],
    events: [],
    audit: [],
  };
  tournaments.set(id, d);
  record(d, 'TOURNAMENT_CREATED', { name: request.name });
  audit(d, 'TOURNAMENT_CREATED', null, 'TOURNAMENT', id);
  return { id };
}

function settingsOf(r: CreateTournamentRequest): Partial<TournamentDetail> {
  return {
    name: r.name, description: r.description ?? null, type: r.type, buyIn: r.buyIn, startingChips: r.startingChips,
    minPlayers: r.minPlayers, maxPlayers: r.maxPlayers, seatsPerTable: r.seatsPerTable ?? 9,
    lateRegistrationLevels: r.lateRegistrationLevels ?? 0, breakEveryLevels: r.breakEveryLevels ?? 0,
    breakDurationMinutes: r.breakDurationMinutes ?? 5, timeBankSeconds: r.timeBankSeconds ?? 30,
    waitlistEnabled: !!r.waitlistEnabled, maxReentries: r.maxReentries ?? 0, scheduledStartTime: r.scheduledStartTime ?? null,
    registrationOpensAt: r.registrationOpensAt ?? null, levelDurationMinutes: r.levelDurationMinutes ?? 15,
    ...(r.blindLevels?.length ? { blindLevels: r.blindLevels.map((l, i) => ({ level: i + 1, ...l })) } : {}),
    ...(r.payoutStructure?.length ? { payoutStructure: r.payoutStructure } : {}),
  };
}

type Body = Record<string, unknown> | null;

/** One administrative action; throws PreviewRefusal where the server would refuse it. */
export function previewAct(method: string, id: string, rest: string, body: Body): void {
  const d = find(id);
  const reason = (body?.['reason'] as string | null | undefined) ?? null;
  const status = d.tournament.status;
  const inProgress = !['REGISTERING', 'COMPLETED', 'CANCELLED'].includes(status);
  const entryById = (entryId: string) => {
    const e = d.entries.find(x => x.entryId === entryId);
    if (!e) throw new PreviewRefusal(404, 'Entry not found');
    return e;
  };

  if (method === 'PUT' && rest === '') {
    if (status !== 'REGISTERING') throw new PreviewRefusal(409, 'Settings can only be changed before the tournament starts');
    d.tournament = { ...d.tournament, ...settingsOf(body?.['settings'] as CreateTournamentRequest) };
    record(d, 'TOURNAMENT_UPDATED', {});
    audit(d, 'TOURNAMENT_EDITED', reason, 'TOURNAMENT', id);
    return;
  }
  switch (rest) {
    case '/start':
      if (status !== 'REGISTERING') throw new PreviewRefusal(409, 'Only a tournament still registering can be started');
      setStatus(d, 'RUNNING');
      d.entries.forEach((e, i) => { e.status = 'PLAYING'; e.tableNumber = (i % 2) + 1; });
      d.integrity = { ...d.integrity, chipsExpected: chipsInPlay(d) };
      record(d, 'TOURNAMENT_STARTED', { entries: d.entries.length });
      audit(d, 'TOURNAMENT_STARTED', reason, 'TOURNAMENT', id);
      return;
    case '/pause':
      if (!inProgress || status === 'PAUSED') throw new PreviewRefusal(409, 'Only a running tournament can be paused');
      setStatus(d, 'PAUSED');
      record(d, 'TOURNAMENT_PAUSED', {});
      audit(d, 'TOURNAMENT_PAUSED', reason, 'TOURNAMENT', id);
      return;
    case '/resume':
      if (status !== 'PAUSED') throw new PreviewRefusal(409, 'The tournament is not paused');
      setStatus(d, 'RUNNING');
      record(d, 'TOURNAMENT_RESUMED', {});
      audit(d, 'TOURNAMENT_RESUMED', reason, 'TOURNAMENT', id);
      return;
    case '/cancel':
      if (status === 'COMPLETED' || status === 'CANCELLED') throw new PreviewRefusal(409, 'The tournament is already over');
      needReason(reason);
      setStatus(d, 'CANCELLED');
      d.tables = [];
      record(d, 'TOURNAMENT_CANCELLED', { reason });
      audit(d, 'TOURNAMENT_CANCELLED', reason, 'TOURNAMENT', id);
      return;
    case '/director/run':
      record(d, 'DIRECTOR_RUN', {});
      audit(d, 'DIRECTOR_RUN', reason, 'TOURNAMENT', id);
      return;
    case '/entries': {
      const username = String(body?.['username'] ?? '').trim();
      if (!username) throw new PreviewRefusal(400, 'Name the player');
      if (!(status === 'REGISTERING' || d.tournament.lateRegistrationOpen)) throw new PreviewRefusal(409, 'Registration is closed');
      if (d.entries.some(e => e.playerName === username && e.status !== 'ELIMINATED')) throw new PreviewRefusal(409, `${username} is already registered`);
      d.entries.push(entry(d.entries.length, { playerName: username, playerId: `p-${username}`, status: inProgress ? 'PLAYING' : 'REGISTERED' }));
      record(d, 'PLAYER_REGISTERED', { playerName: username });
      audit(d, 'ENTRY_ADDED', reason, 'ENTRY', null, now(), username);
      return;
    }
    case '/late-registration/close':
      needReason(reason);
      d.tournament = { ...d.tournament, lateRegistrationOpen: false };
      record(d, 'LATE_REGISTRATION_CLOSED', {});
      audit(d, 'LATE_REGISTRATION_CLOSED', reason, 'TOURNAMENT', id);
      return;
    case '/late-registration/extend': {
      needReason(reason);
      const through = Number(body?.['throughLevel'] ?? 0);
      if (through < d.tournament.currentLevel) throw new PreviewRefusal(400, 'Late registration cannot end before the current level');
      d.tournament = { ...d.tournament, lateRegistrationOpen: true, lateRegistrationLevels: through };
      record(d, 'LATE_REGISTRATION_EXTENDED', { throughLevel: through });
      audit(d, 'LATE_REGISTRATION_EXTENDED', reason, 'TOURNAMENT', id, now(), `through level ${through}`);
      return;
    }
    case '/rebuy-period/end':
      needReason(reason);
      d.tournament = { ...d.tournament, rebuyPeriodOpen: false };
      record(d, 'REBUY_PERIOD_ENDED', {});
      audit(d, 'REBUY_PERIOD_ENDED', reason, 'TOURNAMENT', id);
      return;
    case '/corrections/chip-transfer': {
      const from = entryById(String(body?.['fromEntryId']));
      const to = entryById(String(body?.['toEntryId']));
      const amount = Number(body?.['amount'] ?? 0);
      needReason(reason);
      if (amount < 1 || amount > from.chips) throw new PreviewRefusal(400, `${from.playerName} has only ${from.chips} chips`);
      from.chips -= amount;
      to.chips += amount;
      d.tables.forEach(t => t.seats.forEach(s => {
        if (s.playerId === from.playerId) s.chips = from.chips;
        if (s.playerId === to.playerId) s.chips = to.chips;
      }));
      record(d, 'CHIPS_CORRECTED', { from: from.playerName, to: to.playerName, amount });
      audit(d, 'CHIPS_CORRECTED', reason, 'ENTRY', from.entryId, now(), `${amount} from ${from.playerName} to ${to.playerName}`);
      return;
    }
  }

  const entryAction = rest.match(/^\/entries\/([^/]+)(\/disqualify)?$/);
  if (entryAction) {
    const e = entryById(entryAction[1]);
    if (entryAction[2]) {
      if (!inProgress) throw new PreviewRefusal(409, 'Only an entry in a running tournament can be disqualified');
      const removed = e.chips;
      e.status = 'DISQUALIFIED';
      e.disqualifiedReason = needReason(reason);
      e.chips = 0;
      e.tableNumber = null;
      d.tables.forEach(t => (t.seats = t.seats.filter(s => s.playerId !== e.playerId)));
      d.integrity = { ...d.integrity, chipsExpected: d.integrity.chipsExpected - removed };
      d.tournament = { ...d.tournament, playersRemaining: d.tournament.playersRemaining - 1 };
      record(d, 'PLAYER_DISQUALIFIED', { playerName: e.playerName, chipsRemoved: removed });
      audit(d, 'ENTRY_DISQUALIFIED', reason, 'ENTRY', e.entryId, now(), `${e.playerName}, ${removed} chips out of play`);
      return;
    }
    if (method === 'DELETE') {
      if (status !== 'REGISTERING') throw new PreviewRefusal(409, 'Entrants can only be removed before the start');
      needReason(reason);
      d.entries = d.entries.filter(x => x !== e);
      record(d, 'PLAYER_UNREGISTERED', { playerName: e.playerName });
      audit(d, 'ENTRY_REMOVED', reason, 'ENTRY', e.entryId, now(), e.playerName);
      return;
    }
  }

  const waiting = rest.match(/^\/waitlist\/([^/]+)(\/promote)?$/);
  if (waiting) {
    const w = d.waitlist.find(x => x.id === waiting[1]);
    if (!w) throw new PreviewRefusal(404, 'Not on the waiting list');
    d.waitlist = d.waitlist.filter(x => x !== w).map((x, i) => ({ ...x, position: i + 1 }));
    if (waiting[2]) {
      d.entries.push(entry(d.entries.length, { playerName: w.playerName, playerId: w.playerId, status: 'REGISTERED' }));
      record(d, 'PLAYER_REGISTERED_FROM_WAITLIST', { playerName: w.playerName });
      audit(d, 'WAITLIST_PROMOTED', reason, 'WAITLIST', w.id, now(), w.playerName);
    } else {
      record(d, 'WAITLIST_LEFT', { playerName: w.playerName });
      audit(d, 'WAITLIST_REMOVED', reason, 'WAITLIST', w.id, now(), w.playerName);
    }
    d.tournament = { ...d.tournament, waitlistCount: d.waitlist.length };
    return;
  }

  const voided = rest.match(/^\/tables\/([^/]+)\/void-hand$/);
  if (voided) {
    const table = d.tables.find(t => t.tableId === voided[1]);
    if (!table) throw new PreviewRefusal(404, 'Table not found');
    needReason(reason);
    table.pot = 0;
    table.phase = null;
    table.seats.forEach(s => { s.bet = 0; s.toAct = false; s.folded = false; });
    record(d, 'HAND_VOIDED', { tableNumber: table.tableNumber });
    audit(d, 'HAND_VOIDED', reason, 'TABLE', table.tableId, now(), `table ${table.tableNumber}, hand ${table.handNumber}`);
    return;
  }

  throw new PreviewRefusal(404, 'Not something the preview knows how to do');
}
