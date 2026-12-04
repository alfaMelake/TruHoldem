import { TestBed } from '@angular/core/testing';
import {
  HttpClientTestingModule,
  HttpTestingController,
} from '@angular/common/http/testing';
import {
  HandHistoryService,
  HandHistory,
  ReplayData,
  ReplayAction,
} from './hand-history.service';
import { environment } from '../../environments/environment';

describe('HandHistoryService', () => {
  let service: HandHistoryService;
  let httpMock: HttpTestingController;
  const apiUrl = environment.apiUrl + '/v1/history';

  const mockHandHistory: HandHistory = {
    id: 'history-123',
    gameId: 'game-456',
    handNumber: 1,
    playedAt: new Date().toISOString(),
    smallBlind: 10,
    bigBlind: 20,
    dealerPosition: 0,
    winnerName: 'Alice',
    winningHandDescription: 'Pair of Aces',
    finalPot: 150,
    players: [
      {
        playerId: 'player-1',
        playerName: 'Alice',
        startingChips: 1000,
        seatPosition: 0,
        holeCard1Suit: 'HEARTS',
        holeCard1Value: 'ACE',
        holeCard2Suit: 'DIAMONDS',
        holeCard2Value: 'ACE',
      },
      {
        playerId: 'player-2',
        playerName: 'Bob',
        startingChips: 1000,
        seatPosition: 1,
        holeCard1Suit: 'CLUBS',
        holeCard1Value: 'KING',
        holeCard2Suit: 'SPADES',
        holeCard2Value: 'QUEEN',
      },
    ],
    actions: [
      {
        playerId: 'player-1',
        playerName: 'Alice',
        action: 'RAISE',
        amount: 60,
        phase: 'PRE_FLOP',
        timestamp: new Date().toISOString(),
      },
      {
        playerId: 'player-2',
        playerName: 'Bob',
        action: 'CALL',
        amount: 60,
        phase: 'PRE_FLOP',
        timestamp: new Date().toISOString(),
      },
    ],
    board: [
      { suit: 'HEARTS', value: 'TEN' },
      { suit: 'CLUBS', value: 'JACK' },
      { suit: 'DIAMONDS', value: 'TWO' },
    ],
  };

  const mockReplayData: ReplayData = {
    id: 'history-123',
    handNumber: 1,
    smallBlind: 10,
    bigBlind: 20,
    dealerPosition: 0,
    players: [
      {
        id: 'player-1',
        name: 'Alice',
        startingChips: 1000,
        seatPosition: 0,
        holeCard1: 'ACE of HEARTS',
        holeCard2: 'ACE of DIAMONDS',
      },
    ],
    actions: [
      { playerName: 'Alice', action: 'RAISE', amount: 60, phase: 'PRE_FLOP' },
    ],
    board: ['TEN of HEARTS', 'JACK of CLUBS', 'TWO of DIAMONDS'],
    winnerName: 'Alice',
    winningHand: 'Pair of Aces',
    finalPot: 150,
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [HttpClientTestingModule],
      providers: [HandHistoryService],
    });
    service = TestBed.inject(HandHistoryService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  describe('Get Hand History', () => {
    it('should get hand history by ID', () => {
      service.getHandHistory('history-123').subscribe((history) => {
        expect(history).toEqual(mockHandHistory);
        expect(history.winnerName).toBe('Alice');
      });

      const req = httpMock.expectOne(`${apiUrl}/history-123`);
      expect(req.request.method).toBe('GET');
      req.flush(mockHandHistory);
    });

    it('should get all hands for a game', () => {
      const mockHistories = [
        mockHandHistory,
        { ...mockHandHistory, handNumber: 2 },
      ];

      service.getGameHistory('game-456').subscribe((histories) => {
        expect(histories.length).toBe(2);
        expect(histories[0].handNumber).toBe(1);
      });

      const req = httpMock.expectOne(`${apiUrl}/game/game-456`);
      expect(req.request.method).toBe('GET');
      req.flush(mockHistories);
    });

    it('should get paged game history', () => {
      const mockPage = {
        content: [mockHandHistory],
        totalElements: 10,
        totalPages: 5,
        number: 0,
        size: 2,
      };

      service.getGameHistoryPaged('game-456', 0, 2).subscribe((page) => {
        expect(page.content.length).toBe(1);
        expect(page.totalElements).toBe(10);
        expect(page.totalPages).toBe(5);
      });

      const req = httpMock.expectOne(
        `${apiUrl}/game/game-456/paged?page=0&size=2`
      );
      expect(req.request.method).toBe('GET');
      req.flush(mockPage);
    });

    it('should get player hand history', () => {
      service.getPlayerHistory('player-1').subscribe((histories) => {
        expect(histories).toBeTruthy();
      });

      const req = httpMock.expectOne(`${apiUrl}/player/player-1`);
      expect(req.request.method).toBe('GET');
      req.flush([mockHandHistory]);
    });

    it('should get player wins by name', () => {
      service.getPlayerWins('Alice').subscribe((wins) => {
        expect(wins).toBeTruthy();
      });

      const req = httpMock.expectOne(`${apiUrl}/wins/Alice`);
      expect(req.request.method).toBe('GET');
      req.flush([mockHandHistory]);
    });
  });

  describe('Recent and Notable Hands', () => {
    it('should get recent hands', () => {
      const mockRecent = [
        mockHandHistory,
        { ...mockHandHistory, id: 'history-456' },
      ];

      service.getRecentHands().subscribe((hands) => {
        expect(hands.length).toBe(2);
      });

      const req = httpMock.expectOne(`${apiUrl}/recent`);
      expect(req.request.method).toBe('GET');
      req.flush(mockRecent);
    });

    it('should get biggest pots', () => {
      const mockBigPots = [
        { ...mockHandHistory, finalPot: 10000 },
        { ...mockHandHistory, finalPot: 8000 },
      ];

      service.getBiggestPots().subscribe((hands) => {
        expect(hands[0].finalPot).toBe(10000);
        expect(hands[1].finalPot).toBe(8000);
      });

      const req = httpMock.expectOne(`${apiUrl}/biggest-pots`);
      expect(req.request.method).toBe('GET');
      req.flush(mockBigPots);
    });

    it('should get hand count for a game', () => {
      service.getHandCount('game-456').subscribe((count) => {
        expect(count).toBe(25);
      });

      const req = httpMock.expectOne(`${apiUrl}/game/game-456/count`);
      expect(req.request.method).toBe('GET');
      req.flush(25);
    });
  });

  describe('Replay Data', () => {
    it('should get replay data for a hand', () => {
      service.getReplayData('history-123').subscribe((replay) => {
        expect(replay).toEqual(mockReplayData);
        expect(replay.winnerName).toBe('Alice');
        expect(replay.actions.length).toBe(1);
      });

      const req = httpMock.expectOne(`${apiUrl}/history-123/replay`);
      expect(req.request.method).toBe('GET');
      req.flush(mockReplayData);
    });

    it('should update replay subject when getting replay data', (done) => {
      service.getReplayData('history-123').subscribe();

      const req = httpMock.expectOne(`${apiUrl}/history-123/replay`);
      req.flush(mockReplayData);

      service.currentReplay$.subscribe((replay) => {
        if (replay) {
          expect(replay.winnerName).toBe('Alice');
          done();
        }
      });
    });
  });

  describe('Replay State Management', () => {
    it('should navigate to next action', (done) => {

      service.getReplayData('history-123').subscribe();
      const req = httpMock.expectOne(`${apiUrl}/history-123/replay`);
      req.flush(mockReplayData);


      service.nextAction();

      service.replayIndex$.subscribe((index) => {
        if (index === 1) {
          expect(index).toBe(1);
          done();
        }
      });
    });

    it('should navigate to previous action', (done) => {

      service.getReplayData('history-123').subscribe();
      const req = httpMock.expectOne(`${apiUrl}/history-123/replay`);
      req.flush(mockReplayData);


      service.nextAction();
      service.previousAction();

      service.replayIndex$.subscribe((index) => {
        expect(index).toBe(0);
        done();
      });
    });

    it('should go to specific action', (done) => {
      service.getReplayData('history-123').subscribe();
      const req = httpMock.expectOne(`${apiUrl}/history-123/replay`);
      req.flush(mockReplayData);

      service.goToAction(1);

      service.replayIndex$.subscribe((index) => {
        if (index === 1) {
          expect(index).toBe(1);
          done();
        }
      });
    });

    it('should reset replay position', (done) => {
      service.getReplayData('history-123').subscribe();
      const req = httpMock.expectOne(`${apiUrl}/history-123/replay`);
      req.flush(mockReplayData);

      service.nextAction();
      service.resetReplay();

      service.replayIndex$.subscribe((index) => {
        expect(index).toBe(0);
        done();
      });
    });

    it('should clear replay state', (done) => {
      service.getReplayData('history-123').subscribe();
      const req = httpMock.expectOne(`${apiUrl}/history-123/replay`);
      req.flush(mockReplayData);

      service.clearReplay();

      service.currentReplay$.subscribe((replay) => {
        expect(replay).toBeNull();
        done();
      });
    });
  });

  describe('Formatting Helpers', () => {
    it('should format action correctly', () => {
      const foldAction: ReplayAction = {
        playerName: 'Alice',
        action: 'FOLD',
        amount: 0,
        phase: 'PRE_FLOP',
      };
      expect(service.formatAction(foldAction)).toBe('Alice folds');

      const callAction: ReplayAction = {
        playerName: 'Bob',
        action: 'CALL',
        amount: 50,
        phase: 'PRE_FLOP',
      };
      expect(service.formatAction(callAction)).toBe('Bob calls $50');

      const raiseAction: ReplayAction = {
        playerName: 'Charlie',
        action: 'RAISE',
        amount: 100,
        phase: 'FLOP',
      };
      expect(service.formatAction(raiseAction)).toBe('Charlie raises to $100');

      const checkAction: ReplayAction = {
        playerName: 'Dave',
        action: 'CHECK',
        amount: 0,
        phase: 'TURN',
      };
      expect(service.formatAction(checkAction)).toBe('Dave checks');

      const betAction: ReplayAction = {
        playerName: 'Eve',
        action: 'BET',
        amount: 75,
        phase: 'RIVER',
      };
      expect(service.formatAction(betAction)).toBe('Eve bets $75');
    });

    it('should format phase correctly', () => {
      expect(service.formatPhase('PRE_FLOP')).toBe('Pre-Flop');
      expect(service.formatPhase('FLOP')).toBe('Flop');
      expect(service.formatPhase('TURN')).toBe('Turn');
      expect(service.formatPhase('RIVER')).toBe('River');
      expect(service.formatPhase('SHOWDOWN')).toBe('Showdown');
    });

    it('should format card string', () => {
      const card = service.formatCard('ACE of HEARTS');
      expect(card.value).toBe('ACE');
      expect(card.suit).toBe('HEARTS');
      expect(card.symbol).toBe('A♥');

      const kingCard = service.formatCard('KING of SPADES');
      expect(kingCard.symbol).toBe('K♠');

      const tenCard = service.formatCard('TEN of DIAMONDS');
      expect(tenCard.symbol).toBe('10♦');
    });
  });

  describe('Delete Operations', () => {
    it('should delete game history', () => {
      service.deleteGameHistory('game-456').subscribe();

      const req = httpMock.expectOne(`${apiUrl}/game/game-456`);
      expect(req.request.method).toBe('DELETE');
      req.flush(null);
    });
  });

  describe('Error Handling', () => {
    it('should handle 404 for non-existent history', () => {
      let errorResponse: unknown;

      service.getHandHistory('non-existent').subscribe({
        error: (error) => {
          errorResponse = error;
        },
      });

      const req = httpMock.expectOne(`${apiUrl}/non-existent`);
      req.flush('Not found', { status: 404, statusText: 'Not Found' });

      expect(errorResponse).toBeTruthy();
    });

    it('should return empty array on game history error', () => {
      service.getGameHistory('invalid').subscribe((histories) => {
        expect(histories).toEqual([]);
      });

      const req = httpMock.expectOne(`${apiUrl}/game/invalid`);
      req.flush('Error', { status: 500, statusText: 'Server Error' });
    });

    it('should return empty array on player history error', () => {
      service.getPlayerHistory('invalid').subscribe((histories) => {
        expect(histories).toEqual([]);
      });

      const req = httpMock.expectOne(`${apiUrl}/player/invalid`);
      req.flush('Error', { status: 500, statusText: 'Server Error' });
    });

    it('should return empty array on recent hands error', () => {
      service.getRecentHands().subscribe((hands) => {
        expect(hands).toEqual([]);
      });

      const req = httpMock.expectOne(`${apiUrl}/recent`);
      req.flush('Error', { status: 500, statusText: 'Server Error' });
    });

    it('should return 0 on hand count error', () => {
      service.getHandCount('invalid').subscribe((count) => {
        expect(count).toBe(0);
      });

      const req = httpMock.expectOne(`${apiUrl}/game/invalid/count`);
      req.flush('Error', { status: 500, statusText: 'Server Error' });
    });
  });

  describe('Get Current Replay State', () => {
    it('should return null when no replay is active', () => {
      const state = service.getCurrentReplayState();
      expect(state).toBeNull();
    });

    it('should return state after loading replay', (done) => {
      service.getReplayData('history-123').subscribe(() => {
        const state = service.getCurrentReplayState();
        expect(state).toBeTruthy();
        if (state) {
          expect(state.players.length).toBeGreaterThan(0);
          expect(state.pot).toBe(0);
          expect(state.actionIndex).toBe(0);
          expect(state.isComplete).toBe(false);
        }
        done();
      });

      const req = httpMock.expectOne(`${apiUrl}/history-123/replay`);
      req.flush(mockReplayData);
    });

    /** Heads-up: a blind each, an all-in for more than the other has, and the board run out. */
    const allIn: ReplayData = {
      ...mockReplayData,
      players: [
        { id: 'a', name: 'Alice', startingChips: 2000, seatPosition: 0, holeCard1: 'ACE of HEARTS', holeCard2: 'ACE of CLUBS', dealtIn: true, chipsWon: 0 },
        { id: 'b', name: 'Bob', startingChips: 500, seatPosition: 1, holeCard1: 'TWO of HEARTS', holeCard2: 'TWO of CLUBS', dealtIn: true, chipsWon: 1010 },
        { id: 'c', name: 'Carol', startingChips: 900, seatPosition: 2, holeCard1: null, holeCard2: null, dealtIn: false, chipsWon: 0 },
      ],
      actions: [
        { playerName: 'Bob', action: 'ANTE', amount: 10, phase: 'PRE_FLOP', total: 0 },
        { playerName: 'Alice', action: 'BLIND', amount: 10, phase: 'PRE_FLOP', total: 10 },
        { playerName: 'Bob', action: 'BLIND', amount: 20, phase: 'PRE_FLOP', total: 20 },
        { playerName: 'Alice', action: 'ALL_IN', amount: 1990, phase: 'PRE_FLOP', total: 2000 },
        { playerName: 'Bob', action: 'ALL_IN', amount: 470, phase: 'PRE_FLOP', total: 490 },
        { playerName: 'Alice', action: 'UNCALLED', amount: 1510, phase: 'PRE_FLOP', total: 2000 },
      ],
      board: ['TEN of HEARTS', 'JACK of CLUBS', 'TWO of DIAMONDS', 'FOUR of SPADES', 'NINE of CLUBS'],
      finalPot: 990,
    };

    /** The hand, and the state of it after each thing that happened. */
    const states = (replay: ReplayData) => {
      service.getReplayData('h').subscribe();
      httpMock.expectOne(`${apiUrl}/h/replay`).flush(replay);
      return [0, ...replay.actions.map((_, i) => i + 1)].map(i => {
        service.goToAction(i);
        return service.getCurrentReplayState()!;
      });
    };

    it('should follow the chips: blinds, antes, bets and what nobody called', () => {
      const all = states(allIn);

      expect(all.map(s => s.pot)).toEqual([0, 10, 20, 40, 2030, 2500, 990]);
      const chips = (name: string) => all.map(s => s.players.find(p => p.name === name)!.chips);
      expect(chips('Alice')).toEqual([2000, 2000, 1990, 1990, 0, 0, 1510]);
      // Bob ends with the pot.
      expect(chips('Bob')).toEqual([500, 490, 490, 470, 470, 0, 1010]);
    });

    it('should count a straddle as the straddler’s bet, and say so', () => {
      const straddled: ReplayData = {
        ...allIn,
        actions: [
          { playerName: 'Alice', action: 'BLIND', amount: 10, phase: 'PRE_FLOP', total: 10 },
          { playerName: 'Bob', action: 'BLIND', amount: 20, phase: 'PRE_FLOP', total: 20 },
          { playerName: 'Carol', action: 'STRADDLE', amount: 40, phase: 'PRE_FLOP', total: 40 },
        ],
      };
      const last = states(straddled)[3];

      expect(last.pot).toBe(70);
      expect(last.currentBet).toBe(40);
      expect(last.players.find(p => p.name === 'Carol')!.chips).toBe(860);
      expect(service.formatAction(straddled.actions[2])).toBe('Carol straddles to $40');
    });

    it('should show the rest of the board at the end, when nobody was left to act', () => {
      const all = states(allIn);

      expect(all[5].board).toEqual([]);
      expect(all[6].board).toHaveLength(5);
      expect(all[6].phase).toBe('RIVER');
    });

    it('should have a seat that was not dealt in out of the hand from the start', () => {
      expect(states(allIn)[0].players.map(p => p.folded)).toEqual([false, false, true]);
    });

    it('should bring the board out a street at a time', () => {
      const act = (phase: string) => ({ playerName: 'Alice', action: 'CHECK', amount: 0, phase });
      const all = states({ ...allIn, actions: ['PRE_FLOP', 'FLOP', 'TURN', 'RIVER', 'RIVER'].map(act) });

      expect(all.map(s => s.board.length)).toEqual([0, 0, 3, 4, 5, 5]);
    });

    it('should put every action into words', () => {
      expect(allIn.actions.map(a => service.formatAction(a))).toEqual([
        'Bob antes $10',
        'Alice posts a blind of $10',
        'Bob posts a blind of $20',
        'Alice is all in for $2000',
        'Bob is all in for $490',
        '$1510 nobody called goes back to Alice',
      ]);
      expect(service.formatAction({ playerName: 'Bob', action: 'RAISE', amount: 90, phase: 'FLOP', total: 150 }))
        .toBe('Bob raises to $150');
    });

    it('should bring out the second run\'s board only at the end of a hand run twice', () => {
      const secondBoard = ['TEN of HEARTS', 'JACK of CLUBS', 'TWO of DIAMONDS', 'KING of SPADES', 'ACE of DIAMONDS'];
      const twice = states({ ...allIn, runoutCount: 2, secondBoard });

      expect(twice.slice(0, -1).every(s => s.secondBoard.length === 0)).toBe(true);
      expect(twice[twice.length - 1].secondBoard).toEqual(secondBoard);
      expect(twice[twice.length - 1].board).toEqual(allIn.board);
    });

    it('should show no second board for a hand run once, even one that kept a stray one', () => {
      const once = states({ ...allIn, runoutCount: 1, secondBoard: ['KING of SPADES'] });
      expect(once[once.length - 1].secondBoard).toEqual([]);
      // A hand from before the runs were kept says nothing of them.
      const older = states(allIn);
      expect(older[older.length - 1].secondBoard).toEqual([]);
    });
  });

  describe('How a hand was settled', () => {
    it('should be asked for by the hand in the player\'s history', () => {
      service.getSettlement('history-123').subscribe(record => expect(record.runCount).toBe(2));
      httpMock.expectOne(`${apiUrl}/history-123/settlement`).flush({ runCount: 2 });
    });

    it('should pass on that a hand has no record, so the page can say so', () => {
      const failed = jest.fn();
      service.getSettlement('old').subscribe({ error: failed });
      httpMock.expectOne(`${apiUrl}/old/settlement`).flush(null, { status: 404, statusText: 'Not Found' });
      expect(failed).toHaveBeenCalledWith(expect.objectContaining({ status: 404 }));
    });
  });

  describe('The player\'s own hands', () => {
    const mine = (scope: string) => (r: { url: string; params: { get(k: string): string | null } }) =>
      r.url === `${apiUrl}/mine` && r.params.get('scope') === scope;

    it('should be asked for as theirs, cash hands unless told otherwise', () => {
      service.getOwnHands().subscribe(hands => expect(hands).toEqual([]));
      httpMock.expectOne(mine('cash')).flush([]);
    });

    it('should keep tournament hands apart, one tournament at a time if asked', () => {
      service.getOwnHands('tournament', 't-1').subscribe();
      const req = httpMock.expectOne(mine('tournament'));
      expect(req.request.params.get('tournamentId')).toBe('t-1');
      req.flush([]);
    });

    it('should not be passed off as none when they cannot be had', () => {
      const failed = jest.fn();
      service.getOwnHands().subscribe({ error: failed });
      httpMock.expectOne(mine('cash')).flush(null, { status: 500, statusText: 'Server Error' });
      expect(failed).toHaveBeenCalled();
    });
  });
});
