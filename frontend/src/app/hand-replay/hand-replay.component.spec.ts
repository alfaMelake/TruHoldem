import { ComponentFixture, TestBed, fakeAsync, tick, discardPeriodicTasks } from '@angular/core/testing';
import { HandReplayComponent } from './hand-replay.component';
import { HandHistoryService, ReplayData, ReplayState, ReplayAction } from '../services/hand-history.service';
import { of, throwError, BehaviorSubject, Observable } from 'rxjs';
import { FormsModule } from '@angular/forms';
import { provideNoopAnimations } from '@angular/platform-browser/animations';

describe('HandReplayComponent', () => {
  let component: HandReplayComponent;
  let fixture: ComponentFixture<HandReplayComponent>;
  let historyServiceMock: Partial<HandHistoryService>;
  let replayIndexSubject: BehaviorSubject<number>;

  const createMockReplayAction = (overrides: Partial<ReplayAction> = {}): ReplayAction => ({
    playerName: overrides.playerName || 'TestPlayer',
    action: overrides.action || 'CALL',
    amount: overrides.amount ?? 100,
    phase: overrides.phase || 'PRE_FLOP'
  });

  const createMockReplayState = (overrides: Partial<ReplayState> = {}): ReplayState => ({
    actionIndex: overrides.actionIndex ?? 0,
    phase: overrides.phase || 'PRE_FLOP',
    pot: overrides.pot ?? 100,
    board: overrides.board || [],
    secondBoard: overrides.secondBoard || [],
    currentBet: overrides.currentBet ?? 50,
    totalActions: overrides.totalActions ?? 5,
    isComplete: overrides.isComplete ?? false,
    players: overrides.players || [
      { name: 'Player1', chips: 1000, bet: 50, folded: false, cards: ['ACE of SPADES', 'KING of SPADES'] },
      { name: 'Player2', chips: 950, bet: 0, folded: false, cards: ['QUEEN of HEARTS', 'JACK of HEARTS'] }
    ],
    currentAction: overrides.currentAction || null
  });

  const createMockReplayData = (): ReplayData => ({
    id: 'hand-123',
    handNumber: 1,
    smallBlind: 5,
    bigBlind: 10,
    dealerPosition: 0,
    players: [
      { id: 'p1', name: 'Player1', startingChips: 1000, seatPosition: 0, holeCard1: 'ACE of SPADES', holeCard2: 'KING of SPADES' },
      { id: 'p2', name: 'Player2', startingChips: 1000, seatPosition: 1, holeCard1: 'QUEEN of HEARTS', holeCard2: 'JACK of HEARTS' },
      { id: 'p3', name: 'Player3', startingChips: 1000, seatPosition: 2, holeCard1: 'TEN of CLUBS', holeCard2: 'NINE of CLUBS' }
    ],
    board: ['ACE of CLUBS', 'KING of DIAMONDS', 'SEVEN of SPADES', 'TWO of HEARTS', 'NINE of CLUBS'],
    actions: [
      createMockReplayAction({ playerName: 'Player1', action: 'RAISE', amount: 100 }),
      createMockReplayAction({ playerName: 'Player2', action: 'CALL', amount: 100 }),
      createMockReplayAction({ playerName: 'Player3', action: 'FOLD' }),
      createMockReplayAction({ playerName: 'Player1', action: 'CHECK', phase: 'FLOP' }),
      createMockReplayAction({ playerName: 'Player2', action: 'BET', amount: 50, phase: 'FLOP' }),
    ],
    winnerName: 'Player1',
    winningHand: 'Two Pair',
    finalPot: 250
  });

  beforeEach(async () => {
    replayIndexSubject = new BehaviorSubject<number>(0);

    historyServiceMock = {
      getReplayData: jest.fn().mockReturnValue(of(createMockReplayData())),
      // A hand from before settlements were kept, unless a test says otherwise.
      getSettlement: jest.fn().mockReturnValue(throwError(() => ({ status: 404 }))),
      getCurrentReplayState: jest.fn().mockReturnValue(createMockReplayState()),
      replayIndex$: replayIndexSubject.asObservable(),
      nextAction: jest.fn(),
      previousAction: jest.fn(),
      goToAction: jest.fn(),
      resetReplay: jest.fn(),
      clearReplay: jest.fn(),
      formatAction: jest.fn((action: ReplayAction) => `${action.playerName} ${action.action}`),
      formatCard: jest.fn(() => ({ suit: 'SPADES', value: 'ACE', symbol: 'A♠' })),
      formatPhase: jest.fn((phase: string) => phase.replace('_', ' '))
    };

    await TestBed.configureTestingModule({
      imports: [HandReplayComponent, FormsModule],
      providers: [
        { provide: HandHistoryService, useValue: historyServiceMock },
        provideNoopAnimations()
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(HandReplayComponent);
    component = fixture.componentInstance;
  });

  afterEach(() => {
    fixture.destroy();
  });

  describe('Initialization', () => {
    it('should create', () => {
      expect(component).toBeTruthy();
    });

    it('should not load replay without handId', () => {
      fixture.detectChanges();
      expect(historyServiceMock.getReplayData).not.toHaveBeenCalled();
    });

    it('should load replay with handId', fakeAsync(() => {
      component.handId = 'hand-123';
      fixture.detectChanges();
      tick();

      expect(historyServiceMock.getReplayData).toHaveBeenCalledWith('hand-123');
      expect(component.replay).toBeTruthy();
    }));

    it('should initialize with default playback speed', () => {
      expect(component.playbackSpeed).toBe(1);
    });

    it('should initialize with cards visible', () => {
      expect(component.showCards()).toBe(true);
    });

    it('should initialize not playing', () => {
      expect(component.isPlaying()).toBe(false);
    });
  });

  describe('Loading State', () => {
    it('should set loading while fetching data', fakeAsync(() => {
      const mockReplayData = createMockReplayData();
      let subscribeCallback: ((value: ReplayData) => void) | undefined;

      historyServiceMock.getReplayData = jest.fn().mockImplementation(() => {
        return {
          subscribe: (observer: { next?: (value: ReplayData) => void; error?: (error: unknown) => void; complete?: () => void }) => {
            subscribeCallback = observer.next;
            return { unsubscribe: jest.fn() };
          }
        } as unknown as Observable<ReplayData>;
      });

      component.handId = 'hand-123';
      expect(component.isLoading()).toBe(false);

      component.loadReplay();
      tick();
      expect(component.isLoading()).toBe(true);

      if (subscribeCallback) {
        subscribeCallback(mockReplayData);
      }
      tick();
      expect(component.isLoading()).toBe(false);
    }));

    it('should handle load error', fakeAsync(() => {
      historyServiceMock.getReplayData = jest.fn().mockReturnValue(
        throwError(() => new Error('Failed to load'))
      );

      component.handId = 'hand-123';
      component.loadReplay();
      tick();

      expect(component.isLoading()).toBe(false);
      expect(component.error()).toBe('The hand could not be loaded. Something went wrong. Please try again.');
    }));

    it('should say when the hand is not one of the player\'s', fakeAsync(() => {
      historyServiceMock.getReplayData = jest.fn().mockReturnValue(throwError(() => ({ status: 404 })));

      component.handId = 'hand-123';
      component.loadReplay();
      tick();

      expect(component.error()).toBe('This hand is not one of yours, or is no longer kept.');
    }));
  });

  describe('What may be seen', () => {
    const open = (overrides: Partial<ReplayData>) => {
      const replay = { ...createMockReplayData(), ...overrides };
      historyServiceMock.getReplayData = jest.fn().mockReturnValue(of(replay));
      historyServiceMock.getCurrentReplayState = jest.fn().mockReturnValue(createMockReplayState({ isComplete: true }));
      component.handId = 'hand-123';
      fixture.detectChanges();
      fixture.detectChanges();
    };
    const cards = () => Array.from(
      (fixture.nativeElement as HTMLElement).querySelectorAll('.player-card'),
      seat => ['hole-cards-visible', 'hole-cards-hidden', 'player-status-out'].find(c => seat.querySelector(`[data-cy="${c}"]`))
    );

    it('should leave cards nobody was shown face down, to the end', fakeAsync(() => {
      const [mine, theirs, out] = createMockReplayData().players;
      open({
        players: [
          mine,
          { ...theirs, holeCard1: null, holeCard2: null, dealtIn: true },
          { ...out, holeCard1: null, holeCard2: null, dealtIn: false },
        ],
      });
      tick();

      expect(cards()).toEqual(['hole-cards-visible', 'hole-cards-hidden', 'player-status-out']);
      discardPeriodicTasks();
    }));

    it('should name everybody who took some of the pot', fakeAsync(() => {
      const [a, b, c] = createMockReplayData().players;
      open({ players: [{ ...a, chipsWon: 900 }, b, { ...c, chipsWon: 800 }] });
      tick();

      expect(component.winners()).toEqual([{ name: 'Player1', amount: 900 }, { name: 'Player3', amount: 800 }]);
      discardPeriodicTasks();
    }));

    it('should name the one winner kept of an older hand', fakeAsync(() => {
      open({});
      tick();

      expect(component.winners()).toEqual([{ name: 'Player1', amount: 250 }]);
      discardPeriodicTasks();
    }));
  });

  describe('A hand run twice', () => {
    const el = () => fixture.nativeElement as HTMLElement;
    const all = (cy: string) => Array.from(el().querySelectorAll(`[data-cy="${cy}"]`)) as HTMLElement[];
    const firstRun = ['ACE of CLUBS', 'KING of DIAMONDS', 'SEVEN of SPADES', 'TWO of HEARTS', 'NINE of CLUBS'];
    const secondRun = ['ACE of CLUBS', 'KING of DIAMONDS', 'SEVEN of SPADES', 'FIVE of SPADES', 'JACK of HEARTS'];

    const open = (settlement?: unknown) => {
      historyServiceMock.getReplayData = jest.fn().mockReturnValue(of({
        ...createMockReplayData(),
        board: firstRun,
        runoutCount: 2,
        secondBoard: secondRun,
        results: [
          { run: 1, pot: 0, playerName: 'Player1', amount: 125, hand: 'One Pair, Aces' },
          { run: 2, pot: 0, playerName: 'Player2', amount: 125, hand: 'Two Pair, Kings and Sevens' },
        ],
      }));
      historyServiceMock.getCurrentReplayState = jest.fn().mockReturnValue(
        createMockReplayState({ isComplete: true, board: firstRun, secondBoard: secondRun }));
      if (settlement) historyServiceMock.getSettlement = jest.fn().mockReturnValue(of(settlement));
      component.handId = 'hand-123';
      fixture.detectChanges();
      fixture.detectChanges();
    };

    it('should lay the second run under the first, labelled, with the cards both shared faded', fakeAsync(() => {
      open();
      tick();

      expect(all('replay-run-1-label')).toHaveLength(1);
      expect(all('replay-run-2-label')).toHaveLength(1);
      const second = all('replay-second-board-card');
      expect(second).toHaveLength(5);
      expect(second.map(card => card.classList.contains('shared'))).toEqual([true, true, true, false, false]);
      discardPeriodicTasks();
    }));

    it('should say who won each run, with the hand that won it', fakeAsync(() => {
      open();
      tick();

      const runs = all('replay-run-result').map(run => run.textContent?.replace(/\s+/g, ' ').trim());
      expect(runs).toHaveLength(2);
      expect(runs[0]).toContain('Run 1');
      expect(runs[0]).toContain('Player1 $125');
      expect(runs[0]).toContain('One Pair, Aces');
      expect(runs[1]).toContain('Run 2');
      expect(runs[1]).toContain('Player2 $125');
      expect(el().querySelector('[data-cy="winning-hand-display"]')).toBeNull();
      discardPeriodicTasks();
    }));

    it('should show how the hand was settled, from its record', fakeAsync(() => {
      open({
        id: 's1', gameId: 'g1', tableName: 'London #2', handNumber: 1, tournamentId: null, settledAt: '2026-12-01T10:00:00Z',
        outcome: 'SHOWDOWN', smallBlind: 5, bigBlind: 10, ante: 0, buttonSeat: 0, runCount: 2, runItOutcome: 'ALL_TWICE',
        totalInPot: 250, totalRefunded: 0, totalRake: 0, totalPaid: 250, summary: null,
        seats: [
          { playerId: 'p1', playerName: 'Player1', seatPosition: 0, putIn: 125, deadMoney: 0, refunded: 0, won: 125, net: 0,
            folded: false, allIn: true, holeCards: 'As Ks', shown: true, runItChoice: 'TWICE', mine: true },
          { playerId: 'p2', playerName: 'Player2', seatPosition: 1, putIn: 125, deadMoney: 0, refunded: 0, won: 125, net: 0,
            folded: false, allIn: true, holeCards: 'Qh Jh', shown: true, runItChoice: 'TWICE', mine: false },
        ],
        refunds: [],
        pots: [{ index: 0, amount: 250, rake: 0, contested: true, eligible: ['Player1', 'Player2'],
          runShares: [{ run: 1, amount: 125 }, { run: 2, amount: 125 }],
          payouts: [
            { run: 1, playerId: 'p1', playerName: 'Player1', amount: 125, hand: 'One Pair, Aces' },
            { run: 2, playerId: 'p2', playerName: 'Player2', amount: 125, hand: 'Two Pair, Kings and Sevens' },
          ] }],
        runs: [{ run: 1, board: 'Ac Kd 7s 2h 9c' }, { run: 2, board: 'Ac Kd 7s 5s Jh' }],
      });
      tick();

      expect(el().querySelector('[data-cy="settlement-view"]')).not.toBeNull();
      expect(all('settlement-payout')).toHaveLength(2);
      expect(el().querySelector('[data-cy="settlement-run-it-outcome"]')?.textContent).toContain('Everyone chose twice');
      expect(all('settlement-seat-answer').map(cell => cell.textContent?.trim())).toEqual(['Twice', 'Twice']);
      expect(el().querySelector('[data-cy="replay-settlement-note"]')).toBeNull();
      discardPeriodicTasks();
    }));

    it('should say so when a hand was played before each pot was kept', fakeAsync(() => {
      open();
      tick();

      expect(el().querySelector('[data-cy="settlement-view"]')).toBeNull();
      expect(el().querySelector('[data-cy="replay-settlement-note"]')?.textContent)
        .toContain('played before each pot was kept');
      discardPeriodicTasks();
    }));
  });

  describe('Playback Controls', () => {
    beforeEach(fakeAsync(() => {
      component.handId = 'hand-123';
      fixture.detectChanges();
      tick();
    }));

    it('should call nextAction on next step', () => {
      component.nextStep();
      expect(historyServiceMock.nextAction).toHaveBeenCalled();
    });

    it('should call previousAction on previous step', () => {
      component.previousStep();
      expect(historyServiceMock.previousAction).toHaveBeenCalled();
    });

    it('should go to specific step', () => {
      component.goToStep(3);
      expect(historyServiceMock.goToAction).toHaveBeenCalledWith(3);
    });

    it('should stop autoplay when going to step', fakeAsync(() => {
      component.play();
      tick();
      component.goToStep(2);
      expect(component.isPlaying()).toBe(false);
      discardPeriodicTasks();
    }));

    it('should go to end', () => {
      component.goToEnd();
      expect(historyServiceMock.goToAction).toHaveBeenCalledWith(5);
    });

    it('should reset replay', () => {
      component.reset();
      expect(historyServiceMock.resetReplay).toHaveBeenCalled();
    });

    it('should stop autoplay on reset', fakeAsync(() => {
      component.play();
      tick();
      component.reset();
      expect(component.isPlaying()).toBe(false);
      discardPeriodicTasks();
    }));

    it('should pause playback', fakeAsync(() => {
      component.play();
      tick();
      component.pause();
      expect(component.isPlaying()).toBe(false);
      discardPeriodicTasks();
    }));
  });

  describe('Auto Play', () => {
    beforeEach(fakeAsync(() => {
      component.handId = 'hand-123';
      fixture.detectChanges();
      tick();
    }));

    it('should start auto play', fakeAsync(() => {
      component.play();
      expect(component.isPlaying()).toBe(true);


      component.pause();
      discardPeriodicTasks();
    }));

    it('should not start if already playing', fakeAsync(() => {
      component.play();
      const firstPlayState = component.isPlaying();

      component.play();

      expect(component.isPlaying()).toBe(firstPlayState);
      component.pause();
      discardPeriodicTasks();
    }));

    it('should not start without replay data', () => {
      component.replay = null;
      component.play();
      expect(component.isPlaying()).toBe(false);
    });
  });

  describe('Speed Control', () => {
    it('should set playback speed', () => {
      component.setSpeed(0.5);
      expect(component.playbackSpeed).toBe(0.5);
    });

    it('should set slow speed', () => {
      component.setSpeed(2);
      expect(component.playbackSpeed).toBe(2);
    });
  });

  describe('Card Toggle', () => {
    it('should toggle cards visibility', () => {
      expect(component.showCards()).toBe(true);

      component.toggleCards();
      expect(component.showCards()).toBe(false);

      component.toggleCards();
      expect(component.showCards()).toBe(true);
    });
  });

  describe('Formatting', () => {
    beforeEach(fakeAsync(() => {
      component.handId = 'hand-123';
      fixture.detectChanges();
      tick();
    }));

    it('should format action', () => {
      const action = createMockReplayAction({ playerName: 'Alice', action: 'RAISE' });
      component.formatAction(action);
      expect(historyServiceMock.formatAction).toHaveBeenCalledWith(action);
    });

    it('should format card with correct color', () => {
      historyServiceMock.formatCard = jest.fn().mockReturnValue({ suit: 'HEARTS', value: 'KING', symbol: 'K♥' });

      const result = component.formatCard('KING of HEARTS');

      expect(result.isRed).toBe(true);
      expect(result.symbol).toBe('K♥');
    });

    it('should format black card', () => {
      historyServiceMock.formatCard = jest.fn().mockReturnValue({ suit: 'SPADES', value: 'ACE', symbol: 'A♠' });

      const result = component.formatCard('ACE of SPADES');

      expect(result.isRed).toBe(false);
    });

    it('should format phase', () => {
      component.formatPhase('PRE_FLOP');
      expect(historyServiceMock.formatPhase).toHaveBeenCalledWith('PRE_FLOP');
    });
  });

  describe('Progress Calculation', () => {
    beforeEach(fakeAsync(() => {
      component.handId = 'hand-123';
      fixture.detectChanges();
      tick();
    }));

    it('should calculate progress percentage', fakeAsync(() => {
      historyServiceMock.getCurrentReplayState = jest.fn().mockReturnValue(
        createMockReplayState({ actionIndex: 2 })
      );
      component['updateReplayState']();
      tick();
      fixture.detectChanges();

      const progress = component.getProgressPercentage();
      expect(progress).toBe(40);
    }));

    it('should return 0 without replay', () => {
      component.replay = null;
      expect(component.getProgressPercentage()).toBe(0);
    });

    it('should return 0 without replay state', () => {
      component.replayState = null;
      expect(component.getProgressPercentage()).toBe(0);
    });
  });

  describe('Action Styling', () => {
    it('should return correct class for FOLD', () => {
      const action = createMockReplayAction({ action: 'FOLD' });
      expect(component.getActionClass(action)).toBe('action-fold');
    });

    it('should return correct class for CHECK', () => {
      const action = createMockReplayAction({ action: 'CHECK' });
      expect(component.getActionClass(action)).toBe('action-check');
    });

    it('should return correct class for CALL', () => {
      const action = createMockReplayAction({ action: 'call' });
      expect(component.getActionClass(action)).toBe('action-call');
    });

    it('should return correct class for BET', () => {
      const action = createMockReplayAction({ action: 'BET' });
      expect(component.getActionClass(action)).toBe('action-bet');
    });

    it('should return correct class for RAISE', () => {
      const action = createMockReplayAction({ action: 'RAISE' });
      expect(component.getActionClass(action)).toBe('action-raise');
    });

    it('should return empty for unknown action', () => {
      const action = createMockReplayAction({ action: 'UNKNOWN' });
      expect(component.getActionClass(action)).toBe('');
    });
  });

  describe('Phase Styling', () => {
    it('should generate phase class', () => {
      expect(component.getPhaseClass('PRE_FLOP')).toBe('phase-pre-flop');
      expect(component.getPhaseClass('FLOP')).toBe('phase-flop');
      expect(component.getPhaseClass('TURN')).toBe('phase-turn');
      expect(component.getPhaseClass('RIVER')).toBe('phase-river');
    });
  });

  describe('Player State Helpers', () => {
    beforeEach(fakeAsync(() => {
      component.handId = 'hand-123';
      fixture.detectChanges();
      tick();
    }));

    it('should check if player is active', () => {
      historyServiceMock.getCurrentReplayState = jest.fn().mockReturnValue(
        createMockReplayState({
          currentAction: createMockReplayAction({ playerName: 'Player1' })
        })
      );
      component['updateReplayState']();

      expect(component.isPlayerActiveLegacy('Player1')).toBe(true);
      expect(component.isPlayerActiveLegacy('Player2')).toBe(false);
    });

    it('should check if player is folded', () => {
      historyServiceMock.getCurrentReplayState = jest.fn().mockReturnValue(
        createMockReplayState({
          players: [
            { name: 'Player1', chips: 1000, bet: 0, folded: true, cards: ['ACE of SPADES', 'KING of SPADES'] },
            { name: 'Player2', chips: 950, bet: 0, folded: false, cards: ['QUEEN of HEARTS', 'JACK of HEARTS'] }
          ]
        })
      );
      component['updateReplayState']();

      expect(component.isPlayerFolded('Player1')).toBe(true);
      expect(component.isPlayerFolded('Player2')).toBe(false);
    });

    it('should get player chips', () => {
      expect(component.getPlayerChips('Player1')).toBe(1000);
      expect(component.getPlayerChips('Player2')).toBe(950);
    });

    it('should return 0 for unknown player chips', () => {
      expect(component.getPlayerChips('Unknown')).toBe(0);
    });

    it('should get player bet', () => {
      expect(component.getPlayerBet('Player1')).toBe(50);
      expect(component.getPlayerBet('Player2')).toBe(0);
    });
  });

  describe('Actions By Phase', () => {
    beforeEach(fakeAsync(() => {
      component.handId = 'hand-123';
      fixture.detectChanges();
      tick();
    }));

    it('should group actions by phase', () => {
      const byPhase = component.getActionsByPhase();

      expect(byPhase.has('PRE_FLOP')).toBe(true);
      expect(byPhase.has('FLOP')).toBe(true);
      expect(byPhase.get('PRE_FLOP')?.length).toBe(3);
      expect(byPhase.get('FLOP')?.length).toBe(2);
    });

    it('should return empty map without replay', () => {
      component.replay = null;
      expect(component.getActionsByPhase().size).toBe(0);
    });
  });

  describe('Actions Up To Index', () => {
    beforeEach(fakeAsync(() => {
      component.handId = 'hand-123';
      fixture.detectChanges();
      tick();
    }));

    it('should get actions up to current index', () => {
      historyServiceMock.getCurrentReplayState = jest.fn().mockReturnValue(
        createMockReplayState({ actionIndex: 3 })
      );
      component['updateReplayState']();

      const actions = component.getActionsUpToIndex();
      expect(actions.length).toBe(3);
    });

    it('should return empty array without replay', () => {
      component.replay = null;
      expect(component.getActionsUpToIndex()).toEqual([]);
    });
  });

  describe('Cleanup', () => {
    it('should clean up on destroy', fakeAsync(() => {
      component.handId = 'hand-123';
      fixture.detectChanges();
      tick();

      component.play();
      tick();

      fixture.destroy();

      expect(historyServiceMock.clearReplay).toHaveBeenCalled();
      discardPeriodicTasks();
    }));
  });
});
