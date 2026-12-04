import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Observable, of, throwError } from 'rxjs';

import { HandHistoryService, HandSummary } from '../services/hand-history.service';
import { HistoryListComponent } from './history-list.component';

describe('HistoryListComponent', () => {
  const hand = (handNumber: number, overrides: Partial<HandSummary>): HandSummary => ({
    id: `h${handNumber}`, gameId: 'g', handNumber, playedAt: '2026-11-24T10:00:00Z', smallBlind: 10, bigBlind: 20,
    winnerName: 'rival', winningHandDescription: 'Two Pair', finalPot: 240, won: false, net: -60, ...overrides,
  });

  function page(answer: Observable<HandSummary[]>): HTMLElement {
    TestBed.configureTestingModule({
      imports: [HistoryListComponent],
      providers: [provideRouter([]), { provide: HandHistoryService, useValue: { getOwnHands: () => answer } }],
    });
    const fixture = TestBed.createComponent(HistoryListComponent);
    fixture.detectChanges();
    return fixture.nativeElement;
  }
  const text = (el: HTMLElement, name: string) =>
    Array.from(el.querySelectorAll(`[data-cy="${name}"]`), node => node.textContent!.trim());

  it('lists the player\'s hands and how each came out for them', () => {
    const el = page(of([
      hand(3, { won: true, net: 180, winnerName: 'me' }),
      hand(2, {}),
      hand(1, { net: 0 }),
    ]));

    expect(text(el, 'hand-result')).toEqual(['Won', 'Lost', 'Folded']);
    expect(text(el, 'hand-net')).toEqual(['+180', '-60', '0']);
    expect(text(el, 'hand-type')[0]).toBe('me: Two Pair');
    expect(text(el, 'total-hands-value')).toEqual(['3']);
    expect(text(el, 'total-winnings-value')).toEqual(['+120']);
    expect(text(el, 'win-rate-value')).toEqual(['33.3%']);
    expect(el.querySelector('[data-cy="history-list"] a')!.getAttribute('href')).toBe('/replay/h3');
  });

  it('names every player who took chips, and marks a hand run twice', () => {
    const el = page(of([
      hand(2, {
        won: true, net: 315, runoutCount: 2, finalPot: 1868,
        winners: [{ playerName: 'Abebe', amount: 1092 }, { playerName: 'Chaltu', amount: 391 }, { playerName: 'Dawit', amount: 385 }],
      }),
      hand(1, { runoutCount: 1, winners: [{ playerName: 'rival', amount: 240 }] }),
    ]));

    expect(text(el, 'hand-type')).toEqual(['Abebe 1,092 · Chaltu 391 · Dawit 385', 'rival: Two Pair']);
    expect(text(el, 'hand-run-twice')).toEqual(['Run twice']);
  });

  it('says nothing of the result of a hand from before that was kept', () => {
    const el = page(of([hand(1, { net: null, won: true })]));
    expect(text(el, 'hand-result')).toEqual(['Won']);
    expect(text(el, 'hand-net')).toEqual([]);
  });

  it('tells having none from not being able to look', () => {
    expect(text(page(of([])), 'empty-title')).toEqual(['No hands played yet']);

    TestBed.resetTestingModule();
    const el = page(throwError(() => ({ status: 0 })));
    expect(text(el, 'error-message')).toEqual(['The server could not be reached. Check your connection.']);
    expect(text(el, 'empty-title')).toEqual([]);
  });
});
