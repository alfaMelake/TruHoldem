import { cardKey, chipBreakdown, chipColumns } from './table-canvas.model';

describe('table canvas model', () => {
  describe('chipBreakdown', () => {
    it('makes an amount from the fewest chips, largest first', () => {
      expect(chipBreakdown(1260)).toEqual([1000, 100, 100, 25, 25, 5, 5]);
    });

    it('draws nothing for nothing, or for less', () => {
      expect(chipBreakdown(0)).toEqual([]);
      expect(chipBreakdown(-50)).toEqual([]);
    });

    it('counts whole chips only', () => {
      expect(chipBreakdown(7.9)).toEqual([5, 1, 1]);
    });
  });

  describe('chipColumns', () => {
    it('stands each denomination in its own column, largest first', () => {
      expect(chipColumns(900)).toEqual([[500], [100, 100, 100, 100]]);
    });

    it('puts the smallest denominations together once the columns run out', () => {
      expect(chipColumns(1260, 6, 3)).toEqual([[1000], [100, 100], [25, 25, 5, 5]]);
    });

    it('stops a column at its height rather than drawing a tower', () => {
      expect(chipColumns(24, 3, 3)).toEqual([[5, 5, 5], [1, 1, 1]]);
    });

    it('is empty for an empty stack', () => {
      expect(chipColumns(0)).toEqual([]);
    });
  });

  describe('cardKey', () => {
    it('knows a card by rank and suit, not by which object it is', () => {
      expect(cardKey({ suit: 'SPADES', value: 'ACE' })).toBe(cardKey({ suit: 'spades', value: 'ace' }));
      expect(cardKey({ suit: 'SPADES', value: 'ACE' })).not.toBe(cardKey({ suit: 'HEARTS', value: 'ACE' }));
    });

    it('calls a card it cannot see a back', () => {
      expect(cardKey(null)).toBe('back');
    });
  });
});
