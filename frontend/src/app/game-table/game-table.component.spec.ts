import { HttpClientTestingModule } from '@angular/common/http/testing';
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { Router } from '@angular/router';
import { RouterTestingModule } from '@angular/router/testing';
import { Game } from '../model/game';
import { Player } from '../model/player';
import { SoundService } from '../services/sound.service';
import { UiStateService } from '../services/ui-state.service';
import { GameTableComponent } from './game-table.component';
import { GameStore } from '../store/game.store';

describe('GameTableComponent', () => {
  let component: GameTableComponent;
  let fixture: ComponentFixture<GameTableComponent>;
  let gameStore: jasmine.SpyObj<GameStore>;

  const createMockPlayer = (overrides: Partial<Player> = {}): Player => {
    const player = new Player();
    player.id = overrides.id || 'player-1';
    player.name = overrides.name || 'TestPlayer';
    player.chips = overrides.chips ?? 1000;
    player.betAmount = overrides.betAmount ?? 0;
    player.totalBetInRound = overrides.totalBetInRound ?? 0;
    player.folded = overrides.folded ?? false;
    player.isAllIn = overrides.isAllIn ?? false;
    player.hasActed = overrides.hasActed ?? false;
    player.seatPosition = overrides.seatPosition ?? 0;
    player.hand = overrides.hand || [];

    // Apply any additional overrides
    Object.assign(player, overrides);

    return player;
  };

  beforeEach(async () => {
    const storeSpy = jasmine.createSpyObj('GameStore', [
      'startGame',
      'refreshGame',
      'playerAction',
      'startNewHand',
      'startNewGame',
      'resetGame',
      'clearError',
      'isPlayerTurn',
      'isDealer',
      'getPlayerStatus',
      'processBots'
    ]);

    const soundSpy = jasmine.createSpyObj('SoundService', [
      'playActionSound',
      'playWinSound',
      'playLoseSound',
    ]);

    await TestBed.configureTestingModule({
      imports: [
        HttpClientTestingModule,
        // Leaving the table navigates to /tables, so that route has to exist here or the
        // navigation rejects and the assertion never runs.
        RouterTestingModule.withRoutes([{ path: 'tables', children: [] }]),
        NoopAnimationsModule,
        GameTableComponent,
      ],
      providers: [
        UiStateService,
        { provide: GameStore, useValue: storeSpy },
        { provide: SoundService, useValue: soundSpy },
      ],
    }).compileComponents();

    gameStore = TestBed.inject(GameStore) as jasmine.SpyObj<GameStore>;

    gameStore.isPlayerTurn.and.returnValue(true);
    gameStore.isDealer.and.returnValue(false);
    gameStore.getPlayerStatus.and.returnValue('');

    fixture = TestBed.createComponent(GameTableComponent);
    component = fixture.componentInstance;

    // Spy on the component's store instance methods since GameStore is provided at component level
    gameStore = component['store'] as jasmine.SpyObj<GameStore>;
    spyOn(gameStore, 'clearError');
    spyOn(gameStore, 'loadTable');
    spyOn(gameStore, 'isPlayerTurn').and.returnValue(true);
    spyOn(gameStore, 'isDealer').and.callFake((pos: number) => pos === 1);
    spyOn(gameStore, 'getPlayerStatus').and.callFake((player: Player) => {
      if (player.folded) return 'Folded';
      if (player.isAllIn) return 'All-In';
      return '';
    });

    fixture.detectChanges();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  /** Seats two players with chips so the table can deal another hand. */
  const seatPlayersWithChips = (overrides: Partial<Game> = {}): Game => {
    const game = new Game();
    game.players = [
      createMockPlayer({ id: 'p1', name: 'You', chips: 1000 }),
      createMockPlayer({ id: 'p2', name: 'Rival', chips: 800 }),
    ];
    game.viewerPlayerId = 'p1';
    Object.assign(game, overrides);
    component['store'].setGame(game);
    // vm$ is debounced, so the change only reaches the component's signals once pending
    // microtasks have run. Every caller is inside fakeAsync for this reason.
    tick();
    fixture.detectChanges();
    return game;
  };

  describe('Hand result', () => {
    // The result is shown on the winning seat rather than in a popup over the table, so
    // what is being described -- the winning cards, the stack the pot went into -- is
    // next to the words describing it.
    it('marks only the seat that won the pot', fakeAsync(() => {
      const game = seatPlayersWithChips({
        isFinished: true,
        winnerName: 'Rival',
        winningHandDescription: 'Two Pair, Kings and Fives',
        winningAmount: 240,
        winnerIds: ['p2'],
      });

      expect(component.isWinner(game.players[1])).toBe(true);
      expect(component.isWinner(game.players[0])).toBe(false);
    }));

    it('names an amount for a pot with one winner', fakeAsync(() => {
      const game = seatPlayersWithChips({
        isFinished: true,
        winningAmount: 240,
        winnerIds: ['p2'],
      });

      expect(component.showsWinAmount(game.players[1])).toBe(true);
    }));

    // In a split the server reports one figure for the hand, which belongs to no single
    // seat. Saying what each of them won with is true; putting the whole number on both
    // of them is not.
    it('names no amount when the pot was split', fakeAsync(() => {
      const game = seatPlayersWithChips({
        isFinished: true,
        winningAmount: 240,
        winnerIds: ['p1', 'p2'],
      });

      expect(component.isWinner(game.players[0])).toBe(true);
      expect(component.showsWinAmount(game.players[0])).toBe(false);
    }));

    it('marks nobody while the hand is still being played', fakeAsync(() => {
      const game = seatPlayersWithChips({ winnerIds: ['p2'] });
      expect(component.isWinner(game.players[1])).toBe(false);
    }));
  });

  describe('Turn timer', () => {
    // The bar reports the server's clock rather than one this client keeps. Two people
    // watching the same seat decide -- a phone and a laptop -- are then reading the same
    // number off the same server, instead of each timing the turn from whenever they
    // happened to hear that the action had moved.
    it('fills the bar from the time the server says is left', fakeAsync(() => {
      seatPlayersWithChips({
        tableStatus: 'RUNNING',
        currentPlayerIndex: 0,
        turnSeconds: 30,
        turnSecondsRemaining: 15,
      });

      expect(component.activeTurnPlayerId()).toBe('p1');
      expect(component.turnProgress()).toBeCloseTo(0.5, 1);
    }));

    it('adopts the server figure again on the next update', fakeAsync(() => {
      seatPlayersWithChips({
        tableStatus: 'RUNNING',
        currentPlayerIndex: 0,
        turnSeconds: 30,
        turnSecondsRemaining: 30,
      });
      expect(component.turnProgress()).toBeCloseTo(1, 1);

      // A device that joins late, or one whose own count has drifted, is corrected by
      // the next thing the server sends rather than staying wrong for the whole turn.
      seatPlayersWithChips({
        tableStatus: 'RUNNING',
        currentPlayerIndex: 0,
        turnSeconds: 30,
        turnSecondsRemaining: 6,
      });

      expect(component.turnProgress()).toBeCloseTo(0.2, 1);
    }));

    it('shows no clock while the winner is being shown', fakeAsync(() => {
      // currentPlayerIndex still points at whoever acted last through all of this, so
      // reading it alone is what left a timer draining under the winner's seat.
      seatPlayersWithChips({
        tableStatus: 'WAITING',
        isFinished: true,
        currentPlayerIndex: 0,
        winnerIds: ['p2'],
        turnSeconds: 30,
      });

      expect(component.activeTurnPlayerId()).toBeNull();
      expect(component.turnProgress()).toBeNull();
    }));

    it('shows no clock at a table that has not dealt yet', fakeAsync(() => {
      seatPlayersWithChips({ tableStatus: 'WAITING', currentPlayerIndex: 0, turnSeconds: 30 });

      expect(component.activeTurnPlayerId()).toBeNull();
      expect(component.turnProgress()).toBeNull();
    }));
  });

  describe('Game Lifecycle', () => {
    it('gives up the seat and goes back to the poker room', fakeAsync(() => {
      seatPlayersWithChips();
      component.leaveTable();
      tick();
      expect(TestBed.inject(Router).url).toBe('/tables');
    }));
  });

  // Sizing used to live behind a modal opened through UiStateService. It is now
  // inline in the action bar, with the amount held on the component itself.
  describe('Bet sizing', () => {
    it('clamps an amount below the minimum raise up to it', fakeAsync(() => {
      seatPlayersWithChips({ bigBlind: 20, minRaiseAmount: 40 });

      component.setBet(0);
      expect(component.betAmount()).toBe(component.betMin());
    }));

    it('clamps an amount above the stack down to the maximum', fakeAsync(() => {
      seatPlayersWithChips({ bigBlind: 20, minRaiseAmount: 40 });

      component.setBet(component.betMax() + 10_000);
      expect(component.betAmount()).toBe(component.betMax());
    }));

    it('accepts a value typed as a string by the number input', fakeAsync(() => {
      seatPlayersWithChips({ bigBlind: 20, minRaiseAmount: 40 });

      const target = Math.round((component.betMin() + component.betMax()) / 2);
      component.setBet(String(target));
      expect(component.betAmount()).toBe(target);
    }));

    it('offers presets that all sit within the legal range', fakeAsync(() => {
      seatPlayersWithChips({ bigBlind: 20, minRaiseAmount: 40, currentPot: 300 });

      for (const preset of component.betPresets()) {
        expect(preset.amount).toBeGreaterThanOrEqual(component.betMin());
        expect(preset.amount).toBeLessThanOrEqual(component.betMax());
      }
    }));

    it('reports an all-in once the amount reaches the whole stack', fakeAsync(() => {
      seatPlayersWithChips({ bigBlind: 20, minRaiseAmount: 40 });

      component.setBet(component.betMax());
      expect(component.betIsAllIn()).toBe(true);
    }));

    it('steps the amount by one big blind', fakeAsync(() => {
      seatPlayersWithChips({ bigBlind: 20, minRaiseAmount: 40 });

      component.setBet(component.betMin());
      const before = component.betAmount();
      component.nudgeBet(1);
      expect(component.betAmount()).toBe(before + 20);
    }));
  });

  describe('Helper Methods', () => {
    it('puts the button on the seat the server names, wherever it is drawn', fakeAsync(() => {
      const game = seatPlayersWithChips({ dealerPosition: 1 });

      expect(component.isDealer(game.players[1])).toBe(true);
      expect(component.isDealer(game.players[0])).toBe(false);
    }));

    it('should check if player turn', () => {
      const player = createMockPlayer({ id: 'player-1' });
      expect(component.isPlayerTurn(player)).toBe(true);
    });

    it('should get player status', () => {
      const foldedPlayer = createMockPlayer({ folded: true });
      expect(component.getPlayerStatus(foldedPlayer)).toBe('Folded');

      const allInPlayer = createMockPlayer({ isAllIn: true });
      expect(component.getPlayerStatus(allInPlayer)).toBe('All-In');

      const activePlayer = createMockPlayer();
      expect(component.getPlayerStatus(activePlayer)).toBe('');
    });
  });

  describe('Track By Functions', () => {
    it('should track players by id', () => {
      const player = createMockPlayer({ id: 'test-123' });
      expect(component.trackByPlayerId(0, player)).toBe('test-123');
    });

    it('should track cards by index', () => {
      expect(component.trackByCardIndex(5)).toBe(5);
    });
  });

  describe('Hole cards', () => {
    it('puts a single shown card in the position it was shown from', () => {
      const player = createMockPlayer({
        id: 'p2',
        cardCount: 2,
        shownCards: 2,
        hand: [{ suit: 'SPADES', value: 'ACE' } as Player['hand'][number]],
      });

      const slots = component.cardSlots(player);

      expect(slots.length).toBe(2);
      expect(slots[0].card).toBeNull();
      expect(slots[1].card?.value).toBe('ACE');
    });

    it('draws backs for a hand nobody has shown', () => {
      const slots = component.cardSlots(createMockPlayer({ id: 'p2', cardCount: 2, hand: [] }));

      expect(slots.map(slot => slot.card)).toEqual([null, null]);
    });

    it('still draws the cards a folded player chose to show', () => {
      const player = createMockPlayer({
        folded: true,
        shownCards: 1,
        hand: [{ suit: 'HEARTS', value: 'KING' } as Player['hand'][number]],
      });

      expect(component.showsHoleCards(player)).toBe(true);
      expect(component.showsHoleCards(createMockPlayer({ folded: true }))).toBe(false);
    });
  });

  describe('Queued actions', () => {
    const facingABet = (currentPlayerIndex: number): Partial<Game> => ({
      tableStatus: 'RUNNING',
      phase: 'FLOP',
      handNumber: 3,
      currentBet: 40,
      currentPlayerIndex,
    });

    it('folds for a queued check/fold when the turn arrives facing a bet', fakeAsync(() => {
      const store = component['store'];
      const act = spyOn(store, 'playerAction');
      seatPlayersWithChips(facingABet(1));

      expect(component.canPreAct()).toBe(true);
      component.togglePreAction('CHECK_FOLD');

      seatPlayersWithChips(facingABet(0));

      expect(act).toHaveBeenCalledWith(expect.objectContaining({ playerId: 'p1', action: 'FOLD' }));
      expect(component.preAction()).toBeNull();
    }));

    it('drops a queued call once the price changes', fakeAsync(() => {
      seatPlayersWithChips(facingABet(1));
      component.togglePreAction('CALL');

      seatPlayersWithChips({ ...facingABet(1), currentBet: 120 });

      expect(component.preAction()).toBeNull();
    }));

    it('keeps a queued call-any through a raise', fakeAsync(() => {
      seatPlayersWithChips(facingABet(1));
      component.togglePreAction('CALL_ANY');

      seatPlayersWithChips({ ...facingABet(1), currentBet: 120 });

      expect(component.preAction()).toBe('CALL_ANY');
    }));

    it('starts each street with nothing queued', fakeAsync(() => {
      seatPlayersWithChips(facingABet(1));
      component.togglePreAction('CALL_ANY');

      seatPlayersWithChips({ ...facingABet(1), phase: 'TURN', currentBet: 0 });

      expect(component.preAction()).toBeNull();
    }));
  });

  describe('Refill', () => {
    it('opens with a countdown once the viewer is busted at a cash table', fakeAsync(() => {
      const game = seatPlayersWithChips({ bigBlind: 20 });
      game.players[0] = createMockPlayer({ id: 'p1', name: 'You', chips: 0, refillSecondsRemaining: 299 });
      seatPlayersWithChips({ bigBlind: 20, players: game.players });

      expect(component.refillOpen()).toBe(true);
      expect(component.refillClock()).toBe('4:59');
      expect(component.refillAmount()).toBe(2000);

      component.setRefill(10);
      expect(component.refillAmount()).toBe(400);

      component['clearTimers']();
      component.ngOnDestroy();
    }));
  });

  describe('Error Handling', () => {
    it('should clear error', () => {
      component.clearError();
      expect(gameStore.clearError).toHaveBeenCalled();
    });

    it('should retry action', () => {
      component.retryAction();
      expect(gameStore.clearError).toHaveBeenCalled();
    });
  });
});
