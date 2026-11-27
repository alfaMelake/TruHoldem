import {
  PreviewRefusal,
  previewAct,
  previewAdminDetail,
  previewAudit,
  previewCreate,
  previewOverview,
} from './admin-preview-data';
import { PREVIEW_TOURNAMENT_ID } from '../tournament-preview/preview-data';

/**
 * The admin preview's sample tournaments answer the dashboard the way the server would: the
 * same refusals, chips that still add up, and every change in the events and the audit log.
 */
describe('admin preview data', () => {
  const live = () => previewAdminDetail(PREVIEW_TOURNAMENT_ID);

  it('has a tournament running, one registering and one finished', () => {
    const overview = previewOverview();
    expect(overview.inProgress.map(t => t.id)).toContain(PREVIEW_TOURNAMENT_ID);
    expect(overview.scheduled).toHaveLength(1);
    expect(overview.completed).toHaveLength(1);
    expect(live().integrity.ok).toBe(true);
  });

  it('disqualifies with a reason: chips out of play, still balanced, audited', () => {
    const victim = live().entries.find(e => e.status === 'PLAYING')!;
    const before = live();
    expect(() => previewAct('POST', PREVIEW_TOURNAMENT_ID, `/entries/${victim.entryId}/disqualify`, {}))
      .toThrow(PreviewRefusal);

    previewAct('POST', PREVIEW_TOURNAMENT_ID, `/entries/${victim.entryId}/disqualify`, { reason: 'Collusion' });
    const after = live();
    const entry = after.entries.find(e => e.entryId === victim.entryId)!;
    expect(entry.status).toBe('DISQUALIFIED');
    expect(entry.chips).toBe(0);
    expect(after.integrity.chipsExpected).toBe(before.integrity.chipsExpected - victim.chips);
    expect(after.integrity.ok).toBe(true);
    expect(after.events[0].type).toBe('PLAYER_DISQUALIFIED');
    expect(previewAudit()[0]).toEqual(expect.objectContaining({ action: 'ENTRY_DISQUALIFIED', reason: 'Collusion' }));
  });

  it('moves chips between two entries, never more than the first has', () => {
    const [from, to] = live().entries.filter(e => e.status === 'PLAYING');
    expect(() => previewAct('POST', PREVIEW_TOURNAMENT_ID, '/corrections/chip-transfer',
      { fromEntryId: from.entryId, toEntryId: to.entryId, amount: from.chips + 1, reason: 'x' })).toThrow(PreviewRefusal);
    previewAct('POST', PREVIEW_TOURNAMENT_ID, '/corrections/chip-transfer',
      { fromEntryId: from.entryId, toEntryId: to.entryId, amount: 500, reason: 'Misdealt pot' });
    const after = live();
    expect(after.entries.find(e => e.entryId === from.entryId)!.chips).toBe(from.chips - 500);
    expect(after.entries.find(e => e.entryId === to.entryId)!.chips).toBe(to.chips + 500);
    expect(after.integrity.ok).toBe(true);
  });

  it('pauses and resumes, refusing what the state does not allow', () => {
    previewAct('POST', PREVIEW_TOURNAMENT_ID, '/pause', { reason: null });
    expect(live().tournament.status).toBe('PAUSED');
    expect(() => previewAct('POST', PREVIEW_TOURNAMENT_ID, '/pause', {})).toThrow('Only a running tournament can be paused');
    previewAct('POST', PREVIEW_TOURNAMENT_ID, '/resume', {});
    expect(live().tournament.status).toBe('RUNNING');
  });

  it('will not cancel without a reason, and leaves the tournament as it was', () => {
    expect(() => previewAct('POST', 'preview-sunday', '/cancel', { reason: '' })).toThrow(PreviewRefusal);
    expect(previewAdminDetail('preview-sunday').tournament.status).toBe('REGISTERING');
  });

  it('registers from the waiting list, and edits and starts a tournament before its start only', () => {
    const sunday = previewAdminDetail('preview-sunday');
    previewAct('POST', 'preview-sunday', `/waitlist/${sunday.waitlist[0].id}/promote`, {});
    expect(previewAdminDetail('preview-sunday').waitlist).toHaveLength(1);

    const { id } = previewCreate({ name: 'New Cup', type: 'FREEZEOUT', startingChips: 5000, minPlayers: 2, maxPlayers: 9, buyIn: 100 });
    previewAct('PUT', id, '', { settings: { name: 'Renamed Cup', type: 'FREEZEOUT', startingChips: 5000, minPlayers: 2, maxPlayers: 9, buyIn: 100 } });
    expect(previewAdminDetail(id).tournament.name).toBe('Renamed Cup');
    previewAct('POST', id, '/entries', { username: 'Abebe' });
    previewAct('POST', id, '/start', {});
    expect(previewAdminDetail(id).tournament.status).toBe('RUNNING');
    expect(() => previewAct('PUT', id, '', { settings: { name: 'Too late' } })).toThrow('before the tournament starts');
  });
});
