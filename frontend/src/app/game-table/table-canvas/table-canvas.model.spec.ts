import { betColumns, cardKey, chipBreakdown, chipColumns } from './table-canvas.model';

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

  describe('betColumns', () => {
    it('keeps a bet of a few chips in one column', () => {
      expect(betColumns(10)).toEqual([[5, 5]]);
      expect(betColumns(30)).toEqual([[25, 5]]);
      expect(betColumns(125)).toEqual([[100, 25]]);
    });

    it('stands its biggest chips in one column and all the rest beside them', () => {
      expect(betColumns(60)).toEqual([[25, 25], [5, 5]]);
      expect(betColumns(1480)).toEqual([[1000], [100, 100, 100, 100, 25]]);
      expect(betColumns(2600)).toEqual([[1000, 1000], [500, 100]]);
    });

    it('keeps one value in one column, however many chips', () => {
      expect(betColumns(400)).toEqual([[100, 100, 100, 100]]);
    });

    it('draws the small blind as one red chip and the big blind as two, whatever the stakes', () => {
      const tenTwenty = { small: 10, big: 20 };
      expect(betColumns(10, tenTwenty)).toEqual([[5]]);
      expect(betColumns(20, tenTwenty)).toEqual([[5, 5]]);
      const big = { small: 500, big: 1000 };
      expect(betColumns(500, big)).toEqual([[5]]);
      expect(betColumns(1000, big)).toEqual([[5, 5]]);
    });

    it('draws every other bet as its chips, blinds or not', () => {
      const tenTwenty = { small: 10, big: 20 };
      expect(betColumns(30, tenTwenty)).toEqual([[25, 5]]);
      expect(betColumns(60, tenTwenty)).toEqual([[25, 25], [5, 5]]);
      // A short blind, all the player had, is not the blind.
      expect(betColumns(15, tenTwenty)).toEqual([[5, 5, 5]]);
      expect(betColumns(10, { small: 0, big: 0 })).toEqual([[5, 5]]);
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
