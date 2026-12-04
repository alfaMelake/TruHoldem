import { previewSettlement, previewSettlements } from './admin-preview-settlements';

/**
 * The preview's sample settlement records must hold together the way a real one does, or the
 * page they are shown on teaches the wrong thing: every pot paid out to the chip, each run's
 * share split exactly, no payout of nothing, and every seat's winnings its payouts.
 */
describe('admin preview settlement records', () => {
  const records = () => previewSettlements(null, null).map(s => previewSettlement(s.id)!);
  const sum = (xs: number[]) => xs.reduce((a, b) => a + b, 0);

  it('pays every pot out to the chip, run by run, and never a payout of nothing', () => {
    for (const record of records()) {
      for (const pot of record.pots) {
        expect(sum(pot.runShares.map(s => s.amount))).toBe(pot.amount - pot.rake);
        for (const share of pot.runShares) {
          expect(sum(pot.payouts.filter(p => p.run === share.run).map(p => p.amount))).toBe(share.amount);
        }
        expect(pot.payouts.every(p => p.amount > 0)).toBe(true);
      }
      expect(sum(record.pots.flatMap(p => p.payouts.map(x => x.amount)))).toBe(record.totalPaid);
      expect(record.runs).toHaveLength(record.runCount);
    }
  });

  it('credits each seat what its payouts come to, and balances what went in with what came out', () => {
    for (const record of records()) {
      for (const seat of record.seats) {
        const paid = sum(record.pots.flatMap(p => p.payouts).filter(p => p.playerId === seat.playerId).map(p => p.amount));
        expect(seat.won).toBe(paid);
        expect(seat.net).toBe(seat.won + seat.refunded - seat.putIn - seat.deadMoney);
      }
      expect(record.totalInPot).toBe(record.totalPaid + record.totalRake);
    }
  });

  it('narrows the list by table and hand, as the server does', () => {
    expect(previewSettlements(null, null).map(s => s.handNumber)).toEqual([42, 41]);
    expect(previewSettlements('preview-table-1', 41).map(s => s.handNumber)).toEqual([41]);
    expect(previewSettlements('another-table', null)).toEqual([]);
    expect(previewSettlement('nope')).toBeNull();
  });

  it('names the winners of a hand, the most first', () => {
    expect(previewSettlements(null, 42)[0].winners).toEqual(['Abebe', 'Chaltu', 'Dawit']);
  });
});
