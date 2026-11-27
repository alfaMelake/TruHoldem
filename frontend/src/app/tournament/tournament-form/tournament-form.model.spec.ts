import { detail, blindLevel } from '../testing/tournament-fixtures';
import {
  FORMAT_PRESETS,
  defaultModel,
  fromDetail,
  nextLevel,
  niceRound,
  problemsWith,
  toRequest,
} from './tournament-form.model';

describe('tournament form settings', () => {
  const named = () => ({ ...defaultModel(), name: 'Friday Night' });
  const preset = (type: string) => ({ ...named(), ...FORMAT_PRESETS.find(p => p.apply.type === type)!.apply });

  it('needs a name, and nothing else, with the defaults', () => {
    expect(problemsWith(defaultModel())).toContain('Give it a name of at least 3 characters.');
    expect(problemsWith(named())).toEqual([]);
  });

  it('offers the four formats, and no knockout', () => {
    expect(FORMAT_PRESETS.map(p => p.apply.type)).toEqual(['SIT_AND_GO', 'FREEZEOUT', 'REBUY', 'REENTRY']);
  });

  it('never seats more than nine at a table, nor more than six at a Sit & Go', () => {
    expect(problemsWith({ ...preset('FREEZEOUT'), seatsPerTable: 10 })).toContain('A table has 2 to 9 seats.');
    expect(problemsWith({ ...preset('FREEZEOUT'), seatsPerTable: 9 })).toEqual([]);
    expect(problemsWith({ ...named(), maxPlayers: 7 })).toContain('A Sit & Go is one table of 2 to 6 players.');
    expect(problemsWith({ ...named(), maxPlayers: 6 })).toEqual([]);
    expect(toRequest({ ...named(), maxPlayers: 6 }).seatsPerTable).toBe(6);
    expect(toRequest({ ...named(), maxPlayers: 4 }).seatsPerTable).toBe(4);
    expect(fromDetail(detail({ type: 'SIT_AND_GO', seatsPerTable: 9, maxPlayers: 6 })).seatsPerTable).toBe(6);
  });

  it('sends a custom structure with each big blind ante equal to its big blind', () => {
    const m = { ...named(), blindMode: 'custom' as const, levelDurationMinutes: 12,
      levels: [{ smallBlind: 25, bigBlind: 50, bbAnte: false }, { smallBlind: 50, bigBlind: 100, bbAnte: true }] };
    const request = toRequest(m);
    expect(request.blindStructureType).toBeNull();
    expect(request.levelDurationMinutes).toBe(12);
    expect(request.blindLevels).toEqual([
      { smallBlind: 25, bigBlind: 50, ante: 0 },
      { smallBlind: 50, bigBlind: 100, ante: 100 },
    ]);
  });

  it('refuses blinds that go down, or a big blind under the small blind', () => {
    const m = { ...named(), blindMode: 'custom' as const,
      levels: [{ smallBlind: 50, bigBlind: 100, bbAnte: false }, { smallBlind: 40, bigBlind: 30, bbAnte: false }] };
    const problems = problemsWith(m);
    expect(problems.some(p => p.startsWith('Level 2: the big blind must be at least'))).toBe(true);
    expect(problems).toContain('Level 2: the big blind cannot go down.');
  });

  it('adds levels in steps a dealer would use', () => {
    expect(niceRound(150)).toBe(150);
    expect(niceRound(225)).toBe(250);
    expect(niceRound(1800)).toBe(2000);
    expect(nextLevel({ smallBlind: 100, bigBlind: 200, bbAnte: true })).toEqual({ smallBlind: 150, bigBlind: 300, bbAnte: true });
  });

  it('wants custom payouts that add up to 100, for no more places than players', () => {
    expect(problemsWith({ ...named(), payoutMode: 'custom', payouts: [60, 30] }))
      .toContain('Payout percentages must each be above 0 and add up to 100.');
    expect(problemsWith({ ...named(), payoutMode: 'custom', payouts: [60, 40] })).toEqual([]);
    expect(problemsWith({ ...named(), maxPlayers: 2, payoutMode: 'custom', payouts: [50, 30, 20] }))
      .toContain('More places paid than players allowed.');
    expect(toRequest({ ...named(), payoutMode: 'custom', payouts: [70, 30] }).payoutStructure).toEqual([70, 30]);
    expect(toRequest(named()).payoutStructure).toBeNull();
  });

  it('needs late registration for re-entries, and sends the number allowed', () => {
    expect(problemsWith({ ...preset('REENTRY'), lateRegistrationLevels: 0 }))
      .toContain('Re-entries are made during late registration: give it at least one level.');
    const request = toRequest({ ...preset('REENTRY'), maxReentries: 3 });
    expect(request.type).toBe('REENTRY');
    expect(request.maxReentries).toBe(3);
    expect(request.rebuyAmount).toBeNull();
  });

  it('sends rebuy and add-on settings only for a rebuy tournament', () => {
    const rebuy = toRequest(preset('REBUY'));
    expect(rebuy.rebuyAmount).toBe(100);
    expect(rebuy.maxRebuys).toBe(3);
    expect(rebuy.addOnAmount).toBe(100);
    const freezeout = toRequest(preset('FREEZEOUT'));
    expect(freezeout.rebuyAmount).toBeNull();
    expect(freezeout.maxReentries).toBeNull();
  });

  it('sends the schedule, the registration opening, the waiting list and the time bank', () => {
    const m = { ...preset('FREEZEOUT'), startMode: 'scheduled' as const, scheduledStart: '2030-01-01T20:00',
      registrationOpens: '2030-01-01T18:00', waitlistEnabled: true, timeBankSeconds: 45 };
    expect(problemsWith(m)).toEqual([]);
    const request = toRequest(m);
    expect(request.scheduledStartTime).toBe(new Date('2030-01-01T20:00').toISOString());
    expect(request.registrationOpensAt).toBe(new Date('2030-01-01T18:00').toISOString());
    expect(request.waitlistEnabled).toBe(true);
    expect(request.timeBankSeconds).toBe(45);
    expect(problemsWith({ ...m, registrationOpens: '2030-01-01T21:00' }))
      .toContain('Registration must open before the start time.');
  });

  it('starts editing from the tournament as it stands, levels and payouts exactly', () => {
    const t = detail({
      type: 'REBUY', name: 'Monday Rebuy', rebuyAmount: 50, maxRebuys: 2, seatsPerTable: 8,
      blindLevels: [blindLevel(1), blindLevel(2, { ante: 40 })], payoutStructure: [70, 30], timeBankSeconds: 20,
    });
    const m = fromDetail(t);
    expect(m.name).toBe('Monday Rebuy');
    expect(m.blindMode).toBe('custom');
    expect(m.levels).toEqual([{ smallBlind: 10, bigBlind: 20, bbAnte: false }, { smallBlind: 20, bigBlind: 40, bbAnte: true }]);
    expect(m.payouts).toEqual([70, 30]);
    expect(m.seatsPerTable).toBe(8);
    expect(toRequest(m).blindLevels).toEqual([{ smallBlind: 10, bigBlind: 20, ante: 0 }, { smallBlind: 20, bigBlind: 40, ante: 40 }]);
    expect(toRequest(m).timeBankSeconds).toBe(20);
  });
});
