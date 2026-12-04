import { TestBed } from '@angular/core/testing';

import { HandSettlement } from '../../model/hand-settlement';
import { previewSettlement } from '../../dev/admin-preview/admin-preview-settlements';
import { SettlementViewComponent, cardFaces } from './settlement-view.component';

/**
 * How a hand was settled, drawn from its record. The record used is the audit's worked
 * example P2: four seats, one folded blind, a main and a side pot, both run twice, a tie on
 * each run and odd chips that must go to the right seats.
 */
describe('SettlementViewComponent', () => {
  const fourWay = (): HandSettlement => JSON.parse(JSON.stringify(previewSettlement('preview-settlement-1')));

  function view(settlement: HandSettlement): HTMLElement {
    TestBed.configureTestingModule({ imports: [SettlementViewComponent] });
    const fixture = TestBed.createComponent(SettlementViewComponent);
    fixture.componentRef.setInput('settlement', settlement);
    fixture.detectChanges();
    return fixture.nativeElement;
  }
  const all = (el: HTMLElement, cy: string) => Array.from(el.querySelectorAll<HTMLElement>(`[data-cy="${cy}"]`));
  const text = (node: Element | null | undefined) => node?.textContent?.replace(/\s+/g, ' ').trim() ?? '';

  it('lays out both boards, each pot split by run, and who won each share', () => {
    const el = view(fourWay());

    const board = (run: number) => {
      const row = el.querySelector(`[data-cy="settlement-board-${run}"]`)!;
      return [text(row.querySelector('.label')), Array.from(row.querySelectorAll('.card'), text)];
    };
    expect(board(1)).toEqual(['Run 1', ['9♥', '9♦', '9♣', '9♠', '5♥']]);
    expect(board(2)).toEqual(['Run 2', ['A♠', 'K♠', 'Q♠', 'J♠', '10♠']]);

    // Each pot: its name and size, then each run's share and its winners, as [name, chips, hand].
    const pot = (node: HTMLElement) => ({
      head: Array.from(node.querySelectorAll('.pot-head > span'), text),
      runs: all(node, 'settlement-run-share').map(share => [
        text(share.querySelector('.run-label')),
        all(share, 'settlement-payout').map(winner => Array.from(winner.children, text)),
      ]),
    });
    const [main, side] = all(el, 'settlement-pot').map(pot);
    expect(main.head).toEqual(['Main pot', '922', 'Could win it: Dawit, Abebe, Chaltu']);
    expect(main.runs).toEqual([
      ['Run 1 · 461', [['Dawit', '231', '· Four of a Kind, Nines'], ['Abebe', '230', '· Four of a Kind, Nines']]],
      ['Run 2 · 461', [['Chaltu', '154', '· Royal Flush'], ['Dawit', '154', '· Royal Flush'], ['Abebe', '153', '· Royal Flush']]],
    ]);
    expect(side.head).toEqual(['Side pot 1', '946', 'Could win it: Abebe, Chaltu']);
    expect(side.runs).toEqual([
      ['Run 1 · 473', [['Abebe', '473', '· Four of a Kind, Nines']]],
      ['Run 2 · 473', [['Chaltu', '237', '· Royal Flush'], ['Abebe', '236', '· Royal Flush']]],
    ]);
  });

  it('keeps every seat: what it put in, what it won, and its answer to running twice', () => {
    const el = view(fourWay());

    const rows = all(el, 'settlement-seat').map(row => Array.from(row.querySelectorAll('td'), text));
    // Nothing was given back in this hand, so there is no column of noughts for it.
    expect(Array.from(el.querySelectorAll('[data-cy="settlement-seats"] th'), text))
      .toEqual(['Seat', 'Cards', 'Put in', 'Won', 'Net', 'Run it twice?']);
    expect(rows).toEqual([
      ['Abebe all in', 'K♣7♦', '777', '1,092', '+315', 'Twice'],
      ['Bethlehem folded', '2♣3♣', '10', '0', '-10', ''],
      ['Chaltu', 'Q♥8♣', '777', '391', '-386', 'Twice'],
      ['Dawit all in', 'K♦6♣', '304', '385', '+81', 'Twice'],
    ]);
    expect(text(el.querySelector('[data-cy="settlement-run-it-outcome"]'))).toBe('Everyone chose twice');
    expect(text(el.querySelector('[data-cy="settlement-run-count"]'))).toBe('Run twice');
  });

  it('names each way the question can close, and each answer a seat can leave', () => {
    const settlement = fourWay();
    settlement.runCount = 1;
    settlement.runItOutcome = 'LEFT';
    settlement.seats[0].runItChoice = 'ONCE';
    settlement.seats[2].runItChoice = 'NO_ANSWER';
    settlement.seats[3].runItChoice = 'LEFT';

    const el = view(settlement);

    expect(text(el.querySelector('[data-cy="settlement-run-it-outcome"]'))).toBe('A player left the table');
    expect(all(el, 'settlement-seat-answer').map(text)).toEqual(['Once', '', 'No answer', 'Left the table']);
  });

  it('shows a dash for cards the reader may not see, and no answer column when nobody was asked', () => {
    const settlement = fourWay();
    settlement.seats[1].holeCards = null;
    settlement.runItOutcome = null;

    const el = view(settlement);

    expect(text(all(el, 'settlement-seat')[1].querySelectorAll('td')[1])).toBe('—');
    expect(el.querySelector('[data-cy="settlement-run-it-outcome"]')).toBeNull();
    expect(all(el, 'settlement-seat-answer')).toHaveLength(0);
  });

  it('shows no board for a hand that ended before the flop', () => {
    const settlement = fourWay();
    settlement.runCount = 1;
    settlement.runs = [{ run: 1, board: '' }];

    expect(view(settlement).querySelector('[data-cy="settlement-boards"]')).toBeNull();
  });

  it('says who got chips back, and why', () => {
    const settlement = fourWay();
    settlement.refunds = [{ playerId: 'a', playerName: 'Abebe', amount: 200, reason: 'UNCALLED' }];
    settlement.totalRefunded = 200;
    settlement.seats[0].putIn = 977;
    settlement.seats[0].refunded = 200;

    const el = view(settlement);

    expect(text(el.querySelector('[data-cy="settlement-refunds"]'))).toBe('Abebe got 200 back · nobody called it');
    expect(Array.from(el.querySelectorAll('[data-cy="settlement-seats"] th'), text)).toContain('Back');
    expect(Array.from(all(el, 'settlement-seat')[0].querySelectorAll('td'), text).slice(2, 5)).toEqual(['977', '200', '1,092']);
  });

  it('reads a record\'s cards, ten included', () => {
    expect(cardFaces('Th 2c')).toEqual([{ rank: '10', suit: '♥', red: true }, { rank: '2', suit: '♣', red: false }]);
    expect(cardFaces(null)).toEqual([]);
  });
});
