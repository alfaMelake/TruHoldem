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

  describe('Game Lifecycle', () => {
    it('gives up the seat and goes back to the poker room', fakeAsync(() => {
      seatPlayersWithChips();
      component.leaveTable();
      tick();
      expect(TestBed.inject(Router).url).toBe('/tables');
    }));
  });

  describe('UI State Integration', () => {
    it('should track raise modal state via UI service', () => {
      const uiState = TestBed.inject(UiStateService);
      expect(component.showRaiseModal()).toBe(false);
      uiState.openRaiseModal();
      fixture.detectChanges();
      expect(component.showRaiseModal()).toBe(true);
    });

    it('should close raise modal', () => {
      const uiState = TestBed.inject(UiStateService);
      uiState.openRaiseModal();
      component.closeRaiseModal();
      expect(component.showRaiseModal()).toBe(false);
    });
  });

  describe('Helper Methods', () => {
    it('should identify dealer position', () => {
      expect(component.isDealer(1)).toBe(true);
      expect(component.isDealer(0)).toBe(false);
    });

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
