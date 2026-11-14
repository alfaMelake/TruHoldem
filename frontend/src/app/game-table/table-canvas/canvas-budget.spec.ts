import { CanvasBudget } from './canvas-budget';

/** A table that does nothing when its canvas is taken back. */
const keep = (): void => undefined;

describe('CanvasBudget', () => {
  it('hands out canvases up to its limit', () => {
    const budget = new CanvasBudget(2);
    expect(budget.acquire(keep)).not.toBeNull();
    expect(budget.acquire(keep)).not.toBeNull();
    expect(budget.size).toBe(2);
  });

  it('takes the canvas back from the table out of sight longest', () => {
    const budget = new CanvasBudget(2);
    const evicted: string[] = [];
    const a = budget.acquire(() => evicted.push('a'))!;
    const b = budget.acquire(() => evicted.push('b'))!;
    b.setActive(false);
    a.setActive(false);

    expect(budget.acquire(() => evicted.push('c'))).not.toBeNull();
    expect(evicted).toEqual(['b']);
    expect(budget.size).toBe(2);
  });

  it('never takes one from a table on screen', () => {
    const budget = new CanvasBudget(1);
    const evicted: string[] = [];
    budget.acquire(() => evicted.push('a'));

    expect(budget.acquire(() => evicted.push('b'))).toBeNull();
    expect(evicted).toEqual([]);
  });

  it('frees a canvas when it is released', () => {
    const budget = new CanvasBudget(1);
    budget.acquire(keep)!.release();
    expect(budget.size).toBe(0);
    expect(budget.acquire(keep)).not.toBeNull();
  });
});
