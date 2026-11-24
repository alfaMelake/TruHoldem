import { HttpClientTestingModule } from '@angular/common/http/testing';
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { Router } from '@angular/router';
import { RouterTestingModule } from '@angular/router/testing';
import { Card } from '../model/card';
import { Game } from '../model/game';
import { Player } from '../model/player';
import { ScreenService } from '../services/screen.service';
import { SoundService } from '../services/sound.service';
import { UiStateService } from '../services/ui-state.service';
import { GameTableComponent } from './game-table.component';
import { GameStore } from '../store/game.store';
import { TableService } from '../services/table.service';
import { of, throwError } from 'rxjs';
import { By } from '@angular/platform-browser';
import { BuyInDialogComponent } from './buy-in-dialog/buy-in-dialog.component';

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

  describe('Canvas table', () => {
    const ace = { suit: 'SPADES', value: 'ACE' } as Card;
    const king = { suit: 'HEARTS', value: 'KING' } as Card;

    const handInPlay = (): Game => seatPlayersWithChips({
      tableStatus: 'RUNNING',
      handNumber: 7,
      currentPot: 150,
      dealerPosition: 1,
      maxSeats: 6,
      communityCards: [ace],
      players: [
        createMockPlayer({ id: 'p1', name: 'You', seatPosition: 0, hand: [ace, king], betAmount: 50 }),
        createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 3, cardCount: 2, betAmount: 100 }),
        createMockPlayer({ id: 'p3', name: 'Gone', seatPosition: 4, folded: true, cardCount: 2 }),
      ],
    });

    it('hands the canvas the felt as the table shows it', fakeAsync(() => {
      handInPlay();
      const scene = component.canvasState();

      expect(scene.handNumber).toBe(7);
      expect(scene.pot).toBe(150);
      expect(scene.board).toEqual([ace]);
      expect(scene.seatCount).toBe(6);
      // The button follows the server's index into its seat list, like the DOM's.
      expect(scene.dealerId).toBe('p2');
    }));

    it('gives the canvas exactly the cards each seat shows: yours, backs, or none', fakeAsync(() => {
      handInPlay();
      const seats = new Map(component.canvasState().seats.map(seat => [seat.id, seat]));

      expect(seats.get('p1')).toEqual(expect.objectContaining({ hero: true, cards: [ace, king], bet: 50, dim: 1 }));
      expect(seats.get('p2')).toEqual(expect.objectContaining({ hero: false, cards: [null, null], bet: 100, seat: 3 }));
      expect(seats.get('p3')).toEqual(expect.objectContaining({ cards: [], folded: true, dim: 0.45 }));
    }));

    it('deals no hand to the canvas before the table has dealt one', fakeAsync(() => {
      seatPlayersWithChips({ tableStatus: 'WAITING', handNumber: 3, communityCards: [ace] });

      expect(component.canvasState().handNumber).toBeNull();
      expect(component.canvasState().board).toEqual([]);
    }));

    it('leaves the DOM drawing the table while the canvas is not running', fakeAsync(() => {
      handInPlay();
      const felt = fixture.nativeElement.querySelector('.felt') as HTMLElement;

      expect(component.canvasLive()).toBe(false);
      expect(felt.classList).not.toContain('is-canvas');
      expect(fixture.nativeElement.querySelectorAll('[data-cy="hero-card"]').length).toBe(2);
    }));

    it('stands the DOM back once the canvas says it is drawing', fakeAsync(() => {
      handInPlay();
      component.canvasLive.set(true);
      fixture.detectChanges();

      const felt = fixture.nativeElement.querySelector('.felt') as HTMLElement;
      expect(felt.classList).toContain('is-canvas');
      // Still there for screen readers and tests, and for the canvas to measure.
      expect(fixture.nativeElement.querySelectorAll('[data-cy="hero-card"]').length).toBe(2);
    }));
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

  describe('Quick bet sizes', () => {
    /** The viewer is on the clock, with nothing to call. */
    const myTurn = (phase: string, overrides: Partial<Game> = {}): Partial<Game> => ({
      tableStatus: 'RUNNING',
      phase,
      handNumber: 4,
      currentBet: 0,
      currentPlayerIndex: 0,
      bigBlind: 20,
      minRaiseAmount: 20,
      ...overrides,
    });

    it('offers big-blind multiples and the pot before the flop', fakeAsync(() => {
      seatPlayersWithChips(myTurn('PRE_FLOP', { currentPot: 30 }));

      const presets = component.betPresets();
      expect(presets.map(p => p.label)).toEqual(['2BB', '2.5BB', '3BB', 'Pot']);
      expect(presets.slice(0, 3).map(p => p.amount)).toEqual([40, 50, 60]);
    }));

    it('offers shares of the pot after the flop', fakeAsync(() => {
      seatPlayersWithChips(myTurn('TURN', { currentPot: 300 }));

      const presets = component.betPresets();
      expect(presets.map(p => p.label)).toEqual(['33%', '50%', '75%', 'Pot']);
      expect(presets.map(p => p.amount)).toEqual([100, 150, 225, 300]);
    }));

    it('keeps every preset within the legal range', fakeAsync(() => {
      seatPlayersWithChips(myTurn('RIVER', { currentPot: 50_000, minRaiseAmount: 200 }));

      for (const preset of component.betPresets()) {
        expect(preset.amount).toBeGreaterThanOrEqual(component.betMin());
        expect(preset.amount).toBeLessThanOrEqual(component.betMax());
      }
    }));

    describe('keypad', () => {
      const openKeypad = () => {
        seatPlayersWithChips(myTurn('FLOP', { minRaiseAmount: 40 }));
        component.toggleKeypad();
        expect(component.keypadOpen()).toBe(true);
      };

      it('replaces the amount with what is typed, then commits it on close', fakeAsync(() => {
        openKeypad();
        component.pressKey('1');
        component.pressKey('5');
        component.pressKey('0');
        expect(component.betDisplay()).toBe('150');

        component.closeKeypad();
        expect(component.keypadOpen()).toBe(false);
        expect(component.betAmount()).toBe(150);
      }));

      it('takes one decimal point and rounds to a whole chip', fakeAsync(() => {
        openKeypad();
        for (const key of ['1', '2', '0', '.', '.', '6']) component.pressKey(key);
        expect(component.betDisplay()).toBe('120.6');

        component.closeKeypad();
        expect(component.betAmount()).toBe(121);
      }));

      it('clears with C, and an empty entry leaves the amount alone', fakeAsync(() => {
        openKeypad();
        const before = component.betAmount();
        component.pressKey('9');
        component.pressKey('C');
        expect(component.betDisplay()).toBe('0');

        component.closeKeypad();
        expect(component.betAmount()).toBe(before);
      }));

      it('holds a typed amount to the legal range', fakeAsync(() => {
        openKeypad();
        component.pressKey('5');
        component.closeKeypad();
        expect(component.betAmount()).toBe(component.betMin());
      }));

      it('commits a draft before stepping it with plus and minus', fakeAsync(() => {
        openKeypad();
        component.pressKey('2');
        component.pressKey('0');
        component.pressKey('0');
        component.nudgeBet(1);
        expect(component.betAmount()).toBe(220);
        expect(component.betDraft()).toBeNull();
      }));
    });

    describe('on a phone', () => {
      const at = (cy: string) => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`) as HTMLElement | null;
      /** What is on a button, part by part. */
      const words = (cy: string) =>
        Array.from(at(cy)!.childNodes)
          .filter(part => part.nodeType !== Node.COMMENT_NODE)
          .map(part => part.textContent!.trim())
          .join(' ');
      const raiseButton = () => at('raise-btn') as HTMLButtonElement;

      /** One of the quick amounts, by what it says. */
      const quick = (label: string) =>
        Array.from(at('raise-presets')!.querySelectorAll('button')).find(e => e.textContent!.trim() === label)!;

      const raise = () => {
        raiseButton().click();
        fixture.detectChanges();
      };

      const myTurnOnAPhone = (overrides: Partial<Game> = {}) => {
        TestBed.inject(ScreenService)['_phone'].set(true);
        seatPlayersWithChips(myTurn('FLOP', { minRaiseAmount: 40, currentPot: 300, ...overrides }));
        fixture.detectChanges();
      };

      describe("when it is somebody else's turn", () => {
        const theirTurn = (overrides: Partial<Game> = {}) => myTurnOnAPhone({ currentPlayerIndex: 1, ...overrides });
        const queued = () => Array.from(at('pre-actions')!.querySelectorAll('button'), e => e.textContent!.trim());
        const preCheck = () => at('pre-check') as HTMLButtonElement;

        it('has Check / Fold, Check and Call any, and no Raise', fakeAsync(() => {
          theirTurn();

          expect(queued()).toEqual(['Check / Fold', 'Check', 'Call any']);
          expect(preCheck().disabled).toBe(false);
          expect(at('raise-btn')).toBeNull();
        }));

        it('has the same three facing a bet, where there is no checking', fakeAsync(() => {
          theirTurn({ currentBet: 40 });

          expect(queued()).toEqual(['Check / Fold', 'Check', 'Call any']);
          expect(preCheck().disabled).toBe(true);
          expect(at('raise-btn')).toBeNull();
        }));

        it('lets a queued check go when somebody bets', fakeAsync(() => {
          theirTurn();
          preCheck().click();
          fixture.detectChanges();
          expect(preCheck().getAttribute('aria-pressed')).toBe('true');

          theirTurn({ currentBet: 40 });
          expect(component.preAction()).toBeNull();
          expect(preCheck().getAttribute('aria-pressed')).toBe('false');
        }));

        it('has no Raise beside the note that a hand is folded', fakeAsync(() => {
          theirTurn({
            players: [
              createMockPlayer({ id: 'p1', name: 'You', chips: 1000, folded: true }),
              createMockPlayer({ id: 'p2', name: 'Rival', chips: 800 }),
              createMockPlayer({ id: 'p3', name: 'Third', chips: 800 }),
            ],
          });

          expect(at('folded-message')).not.toBeNull();
          expect(at('pre-actions')).toBeNull();
          expect(at('raise-btn')).toBeNull();
        }));
      });

      it('has Fold, Check and Raise, and no amounts until one is asked for', fakeAsync(() => {
        myTurnOnAPhone();

        expect(words('raise-btn')).toBe('Raise');
        expect(at('fold-btn')).not.toBeNull();
        expect(at('check-btn')).not.toBeNull();
        expect(at('bet-sizing')).toBeNull();
        expect(at('raise-input')).toBeNull();
        expect(at('raise-panel')).toBeNull();
      }));

      it('sizes the bet over the table, with the quick amounts where Fold and Check were', fakeAsync(() => {
        myTurnOnAPhone();
        raise();

        expect(at('bet-keypad')).not.toBeNull();
        expect(at('bet-slider')!.getAttribute('aria-valuemin')).toBe(String(component.betMin()));
        expect(at('bet-slider')!.getAttribute('aria-valuemax')).toBe(String(component.betMax()));
        expect(at('fold-btn')).toBeNull();
        expect(at('check-btn')).toBeNull();
        expect(words('raise-btn')).toBe('Bet 40');

        quick('50%').click();
        fixture.detectChanges();
        expect(words('raise-btn')).toBe('Bet 150');
        expect(at('bet-slider')!.getAttribute('aria-valuenow')).toBe('150');
      }));

      it('says what is being typed, and the slider follows it', fakeAsync(() => {
        myTurnOnAPhone();
        raise();
        for (const key of ['2', '5', '0']) component.pressKey(key);
        fixture.detectChanges();

        expect(words('raise-btn')).toBe('Bet 250');
        expect(at('bet-slider')!.getAttribute('aria-valuenow')).toBe('250');
      }));

      it('starts a new amount with the first key after a slide', fakeAsync(() => {
        myTurnOnAPhone();
        raise();
        component.pressKey('7');
        component.setBet(500);
        component.pressKey('9');
        component.pressKey('0');

        expect(component.betDisplay()).toBe('90');
      }));

      it('says All-In at the top', fakeAsync(() => {
        myTurnOnAPhone();
        raise();
        component.setBet(component.betMax());
        fixture.detectChanges();

        expect(words('raise-btn')).toBe('All-In 1,000');
      }));

      it('makes the bet with the same button, and puts the sizing away', fakeAsync(() => {
        const act = spyOn(gameStore, 'playerAction');
        myTurnOnAPhone();
        raise();
        component.setBet(120);
        raise();

        expect(act).toHaveBeenCalledTimes(1);
        expect(act.calls.mostRecent().args[0]).toEqual(expect.objectContaining({ amount: 120 }));
        expect(component.raising()).toBe(false);
      }));

      it('goes back to Fold and Check without betting', fakeAsync(() => {
        const act = spyOn(gameStore, 'playerAction');
        myTurnOnAPhone();
        raise();
        at('raise-back')!.click();
        fixture.detectChanges();

        expect(at('raise-panel')).toBeNull();
        expect(at('fold-btn')).not.toBeNull();
        expect(act).not.toHaveBeenCalled();
      }));

      it('puts the sizing away when the turn is over', fakeAsync(() => {
        myTurnOnAPhone();
        raise();
        seatPlayersWithChips(myTurn('FLOP', { currentPlayerIndex: 1 }));
        fixture.detectChanges();

        expect(at('raise-panel')).toBeNull();
        expect(component.raising()).toBe(false);
      }));
    });

    it('queues a call of what is owed, beside the bet, on a screen with room for it', fakeAsync(() => {
      seatPlayersWithChips(myTurn('FLOP', { currentPlayerIndex: 1, currentBet: 40 }));
      fixture.detectChanges();
      const at = (cy: string) => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`) as HTMLButtonElement | null;

      expect(at('pre-check-fold')!.textContent!.trim()).toBe('Fold');
      expect(at('pre-call')).not.toBeNull();
      expect(at('pre-check')).toBeNull();
      expect(at('raise-btn')!.disabled).toBe(true);
    }));

    it('keeps the amounts beside the actions on a screen with room for them', fakeAsync(() => {
      seatPlayersWithChips(myTurn('FLOP', { minRaiseAmount: 40 }));
      fixture.detectChanges();
      const at = (cy: string) => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`);

      expect(at('bet-sizing')).not.toBeNull();
      expect(at('raise-input')).not.toBeNull();
      component.toggleKeypad();
      fixture.detectChanges();
      expect(at('bet-keypad')).not.toBeNull();
      expect(at('raise-panel')).toBeNull();
      expect(at('fold-btn')).not.toBeNull();
    }));
  });

  describe('Away mode', () => {
    it('shows for a seat that sat out, with the server countdown', fakeAsync(() => {
      const game = seatPlayersWithChips({ bigBlind: 20 });
      game.players[0] = createMockPlayer({ id: 'p1', name: 'You', chips: 1000, away: true, refillSecondsRemaining: 299 });
      seatPlayersWithChips({ bigBlind: 20, players: game.players });

      expect(component.awayMode()).toBe(true);
      expect(component.awayClock()).toBe('04:59');

      component.ngOnDestroy();
    }));

    it('keeps its own five-minute countdown when the server sends none', fakeAsync(() => {
      localStorage.clear();
      const game = seatPlayersWithChips({ bigBlind: 20 });
      game.players[0] = createMockPlayer({ id: 'p1', name: 'You', chips: 1000, away: true, refillSecondsRemaining: null });
      seatPlayersWithChips({ bigBlind: 20, players: game.players });

      expect(component.awayMode()).toBe(true);
      expect(component.awayClock()).toBe('05:00');

      component.ngOnDestroy();
      localStorage.clear();
    }));

    it('carries its own countdown on across a reload instead of starting over', fakeAsync(() => {
      localStorage.clear();
      localStorage.setItem('away-since:null:p1', String(Date.now() - 61_000));
      const game = seatPlayersWithChips({ bigBlind: 20 });
      game.players[0] = createMockPlayer({ id: 'p1', name: 'You', chips: 1000, away: true, refillSecondsRemaining: null });
      seatPlayersWithChips({ bigBlind: 20, players: game.players });

      expect(component.awayClock()).toBe('03:59');

      component.ngOnDestroy();
      localStorage.clear();
    }));

    it('waits for a hand the player is still in to finish', fakeAsync(() => {
      const game = seatPlayersWithChips({ bigBlind: 20 });
      game.players[0] = createMockPlayer({ id: 'p1', name: 'You', chips: 1000, away: true });
      seatPlayersWithChips({ bigBlind: 20, tableStatus: 'RUNNING', phase: 'FLOP', players: game.players });

      expect(component.awayMode()).toBe(false);
      expect(component.sitOutPending()).toBe(true);
    }));

    it('opens the refill prompt from "I\'m Back" once the stack is empty', fakeAsync(() => {
      const game = seatPlayersWithChips({ bigBlind: 20 });
      game.players[0] = createMockPlayer({ id: 'p1', name: 'You', chips: 0, refillSecondsRemaining: 299 });
      seatPlayersWithChips({ bigBlind: 20, players: game.players });

      expect(component.awayMode()).toBe(true);
      expect(component.refillOpen()).toBe(false);

      component.comeBack();
      tick();
      fixture.detectChanges();
      expect(component.refillOpen()).toBe(true);
      expect(component.refillAmount()).toBe(2000);

      // A refill is a buy-in: 40 big blinds at the least.
      component.setRefill(10);
      expect(component.refillAmount()).toBe(800);

      component.cancelRefill();
      expect(component.refillOpen()).toBe(false);

      component['clearTimers']();
      component.ngOnDestroy();
    }));
  });

  describe('Seats and spectating', () => {
    const sixMax = (players: Player[], extra: Partial<Game> = {}): Game =>
      seatPlayersWithChips({ maxSeats: 6, bigBlind: 50, players, ...extra });

    it('draws every seat the table has, the empty ones included', fakeAsync(() => {
      sixMax([
        createMockPlayer({ id: 'p1', name: 'You', seatPosition: 2 }),
        createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 4 }),
      ]);

      const slots = component.seatSlots();
      expect(slots.length).toBe(6);
      expect(slots.filter(s => s.player).map(s => s.seat)).toEqual([2, 4]);
    }));

    it("turns the ring so the viewer's own seat is at the bottom", fakeAsync(() => {
      sixMax([
        createMockPlayer({ id: 'p1', name: 'You', seatPosition: 2 }),
        createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 4 }),
      ]);

      const display = (seat: number) => component.seatSlots().find(s => s.seat === seat)!.display;
      expect(display(2)).toBe(0);
      expect(display(4)).toBe(2);
      expect(display(1)).toBe(5);
      expect(component.seatedPlayers().map(p => p.id)).toEqual(['p1', 'p2']);
    }));

    it("turns a nine-seat tournament table the same way, the viewer's seat at the bottom", fakeAsync(() => {
      seatPlayersWithChips({
        maxSeats: 9,
        tournamentId: 't-1',
        players: [
          createMockPlayer({ id: 'p1', name: 'You', seatPosition: 7 }),
          createMockPlayer({ id: 'p2', name: 'Next', seatPosition: 8 }),
          createMockPlayer({ id: 'p3', name: 'Across', seatPosition: 2 }),
        ],
      });

      const display = (seat: number) => component.seatSlots().find(s => s.seat === seat)!.display;
      expect(component.seatCount()).toBe(9);
      expect(display(7)).toBe(0);
      // Clockwise from the viewer, as they sit: the next seat along, then on round.
      expect(display(8)).toBe(1);
      expect(display(0)).toBe(2);
      expect(display(2)).toBe(4);
      expect(display(6)).toBe(8);
      // Drawn in the slot the CSS puts at the bottom centre.
      const hero = fixture.nativeElement.querySelector('.seat.hero') as HTMLElement;
      expect(hero.classList).toContain('seat-0');
      expect(fixture.nativeElement.querySelector('[data-cy="poker-table"]').getAttribute('data-seats')).toBe('9');
    }));

    it('keeps the server\'s seat numbers: only where they are drawn turns', fakeAsync(() => {
      sixMax([
        createMockPlayer({ id: 'p1', name: 'You', seatPosition: 4 }),
        createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 1 }),
      ]);

      const slots = component.seatSlots();
      expect(slots.map(s => s.seat)).toEqual([0, 1, 2, 3, 4, 5]);
      expect(slots.find(s => s.seat === 4)!.player!.id).toBe('p1');
      expect(slots.find(s => s.seat === 1)!.player!.id).toBe('p2');
      const rival = fixture.nativeElement.querySelector('[data-player-id="p2"]') as HTMLElement;
      expect(rival.getAttribute('data-cy')).toBe('seat-1');
    }));

    it('makes a viewer with no seat a spectator, who can take any empty seat', fakeAsync(() => {
      sixMax(
        [createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 3 })],
        { viewerPlayerId: undefined });

      expect(component.isSpectator()).toBe(true);
      expect(component.canTakeSeat()).toBe(true);
      expect(component.seatSlots().find(s => s.seat === 0)!.display).toBe(0);
    }));

    it('lets nobody pick a seat at a tournament table, which has nine', fakeAsync(() => {
      seatPlayersWithChips({ maxSeats: 9, tournamentId: 't-1', viewerPlayerId: undefined });

      expect(component.seatCount()).toBe(9);
      expect(component.canTakeSeat()).toBe(false);
    }));
  });

  describe('Buying in', () => {
    const spectating = () => {
      seatPlayersWithChips({
        maxSeats: 6,
        bigBlind: 50,
        viewerPlayerId: undefined,
        players: [createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 1 })],
      });
      component['currentTableId'] = 't1';
    };

    /** The buy-in dialog on screen, once the table has drawn it. */
    const buyInDialog = (): BuyInDialogComponent => {
      fixture.detectChanges();
      const found = fixture.debugElement.query(By.directive(BuyInDialogComponent));
      return found?.componentInstance;
    };

    it('opens the shared buy-in for the seat, at this table and its stakes', fakeAsync(() => {
      spectating();
      component.openBuyIn(3);

      expect(component.buyInOpen()).toBe(true);
      const dialog = buyInDialog();
      expect(dialog).toBeTruthy();
      expect(dialog.table()).toEqual(expect.objectContaining({ id: 't1', bigBlind: 50 }));
      expect(dialog.seat()).toBe(3);
      expect(dialog.bb()).toBe(100);
      expect(fixture.nativeElement.querySelector('[data-cy="buyin-seat"]').textContent).toContain('Seat 4');
    }));

    it('will not open for a taken seat, nor for a player already seated', fakeAsync(() => {
      spectating();
      component.openBuyIn(1);
      expect(component.buyInOpen()).toBe(false);

      seatPlayersWithChips({ maxSeats: 6, bigBlind: 50 });
      component.openBuyIn(4);
      expect(component.buyInOpen()).toBe(false);
    }));

    it('asks the server for the seat and stack, and shows the table it answers with', fakeAsync(() => {
      spectating();
      const tables = TestBed.inject(TableService);
      const seated = new Game();
      seated.players = [createMockPlayer({ id: 'me', name: 'You', seatPosition: 3, chips: 3000 })];
      seated.viewerPlayerId = 'me';
      const join = spyOn(tables, 'joinTable').and.returnValue(of(seated));
      const apply = spyOn(component['store'], 'setGameFromPrivateView');

      component.openBuyIn(3);
      const dialog = buyInDialog();
      dialog.setBb(60);
      dialog.confirm();

      expect(join).toHaveBeenCalledWith('t1', { startingChips: 3000, seatPosition: 3 });
      expect(apply).toHaveBeenCalledWith(seated);
      expect(component.buyInOpen()).toBe(false);
    }));

    it('when the seat was taken first, reloads the table and keeps the buy-in open', fakeAsync(() => {
      spectating();
      const tables = TestBed.inject(TableService);
      spyOn(tables, 'joinTable').and.returnValue(
        throwError(() => ({ status: 409, error: { message: 'Seat 4 has just been taken. Pick another seat.' } })));

      component.openBuyIn(3);
      const dialog = buyInDialog();
      dialog.confirm();

      expect(component['store'].loadTable).toHaveBeenCalledWith('t1');
      expect(dialog.requestedSeat()).toBeNull();
      expect(dialog.error()).toContain('taken');
      expect(component.buyInOpen()).toBe(true);
    }));

    it('takes a seat taken for it from outside -- Quick Join, the lobby -- at once', fakeAsync(() => {
      spectating();
      const seated = new Game();
      seated.viewerPlayerId = 'me';
      const apply = spyOn(component['store'], 'setGameFromPrivateView');

      component.adoptSeat(seated);

      expect(apply).toHaveBeenCalledWith(seated);
    }));
  });

  describe('Table info', () => {
    it("describes a cash table: stakes, buy-ins, seats, and its own rules", fakeAsync(() => {
      seatPlayersWithChips({
        name: 'Addis',
        maxSeats: 6,
        smallBlind: 10,
        bigBlind: 20,
        turnSeconds: 30,
        players: [
          createMockPlayer({ id: 'p1', name: 'You', seatPosition: 0 }),
          createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 3 }),
          createMockPlayer({ id: 'p3', name: 'Gone', seatPosition: 4, leaving: true }),
        ],
      });

      const info = component.tableInfo()!;
      expect(info.name).toBe('Addis');
      expect(info.game).toBe("Texas Hold'em");
      expect(info.format).toBe('Cash game');
      expect(info.potType).toBe('No Limit');
      expect([info.smallBlind, info.bigBlind]).toEqual([10, 20]);
      expect([info.minBuyIn, info.maxBuyIn]).toEqual([800, 2000]);
      expect([info.seated, info.maxSeats]).toEqual([2, 6]);
      expect(info.turnSeconds).toBe(30);
      expect(info.awayMinutes).toBe(5);
    }));

    it('says nothing of buy-ins or the away clock at a tournament table', fakeAsync(() => {
      seatPlayersWithChips({ maxSeats: 9, tournamentId: 't-1', ante: 25, bigBlind: 200, smallBlind: 100 });

      const info = component.tableInfo()!;
      expect(info.format).toBe('Tournament');
      expect(info.minBuyIn).toBeNull();
      expect(info.maxBuyIn).toBeNull();
      expect(info.awayMinutes).toBeNull();
      expect(info.ante).toBe(25);
      expect(info.maxSeats).toBe(9);
    }));
  });

  describe('Add Stack', () => {
    const seated = (chips: number, overrides: Partial<Game> = {}) => {
      seatPlayersWithChips({
        maxSeats: 6,
        bigBlind: 50,
        players: [
          createMockPlayer({ id: 'p1', name: 'You', chips, seatPosition: 0 }),
          createMockPlayer({ id: 'p2', name: 'Rival', chips: 3000, seatPosition: 1 }),
        ],
        ...overrides,
      });
      component['currentTableId'] = 't1';
    };

    it('tops a stack up to the 100 big blind maximum', fakeAsync(() => {
      seated(3000);
      component.openAddStack();

      expect(component.topUpOpen()).toBe(true);
      expect(component.topUpRoom()).toBe(2000);
      expect(component.topUpAmount()).toBe(2000);
      expect(component.topUpPresets().map(p => p.label)).toEqual(['+10 BB', '+25 BB', 'Max']);

      component.setTopUp(99_999);
      expect(component.topUpAmount()).toBe(2000);
    }));

    it('sends the chips for this table, and says when they wait for the hand to end', fakeAsync(() => {
      seated(3000, { tableStatus: 'RUNNING', phase: 'FLOP' });
      const tables = TestBed.inject(TableService);
      const topUp = spyOn(tables, 'topUp').and.returnValue(of(new Game()));
      spyOn(component['store'], 'setGameFromPrivateView');

      component.openAddStack();
      component.setTopUp(500);
      expect(component.topUpWaits()).toBe(true);
      component.confirmTopUp();

      expect(topUp).toHaveBeenCalledWith('t1', 'p1', 500);
      expect(component.topUpOpen()).toBe(false);
    }));

    it('refills an empty stack instead, as a new buy-in', fakeAsync(() => {
      seated(0);
      component.openAddStack();

      expect(component.topUpOpen()).toBe(false);
      expect(component.refillRequested()).toBe(true);
    }));

    it('has nothing to add to a stack already at the maximum', fakeAsync(() => {
      seated(5000);
      component.openAddStack();
      expect(component.topUpOpen()).toBe(false);
    }));

    it('offers a spectator the buy-in, not chips', fakeAsync(() => {
      seatPlayersWithChips({
        maxSeats: 6,
        bigBlind: 50,
        viewerPlayerId: undefined,
        players: [createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 1 })],
      });
      component.openAddStack();

      expect(component.topUpOpen()).toBe(false);
      expect(component.buyInOpen()).toBe(true);
    }));
  });

  describe('Tab state', () => {
    it("reports the player's own cards and folded state for the table's tab", fakeAsync(() => {
      const hand = [{ suit: 'HEARTS', value: 'ACE' }, { suit: 'SPADES', value: 'KING' }] as Card[];
      seatPlayersWithChips({
        tableStatus: 'RUNNING',
        phase: 'FLOP',
        bigBlind: 50,
        smallBlind: 25,
        players: [
          createMockPlayer({ id: 'p1', name: 'You', hand, folded: true }),
          createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 1 }),
        ],
      });

      const tab = component.tabState();
      expect(tab.heroCards).toEqual(hand);
      expect(tab.folded).toBe(true);
      expect(tab.seated).toBe(true);
      expect(tab.stakes).toBe('25 / 50');
    }));

    it("puts nobody's cards on a spectator's tab", fakeAsync(() => {
      seatPlayersWithChips({ viewerPlayerId: undefined, tableStatus: 'RUNNING' });
      expect(component.tabState().heroCards).toEqual([]);
      expect(component.tabState().seated).toBe(false);
    }));

    it("anchors the player's turn to the server's time left", fakeAsync(() => {
      const before = Date.now();
      seatPlayersWithChips({
        tableStatus: 'RUNNING',
        phase: 'FLOP',
        currentPlayerIndex: 0,
        turnSeconds: 30,
        turnSecondsRemaining: 12,
      });

      const tab = component.tabState();
      expect(tab.heroTurn).toBe(true);
      expect(tab.turnSeconds).toBe(30);
      expect(tab.turnEndsAt! - before).toBeGreaterThanOrEqual(12_000);
      expect(tab.turnEndsAt! - before).toBeLessThan(13_000);
    }));
  });

  describe('VPIP stars', () => {
    it('fills VPIP / 100 x 5 stars, to the fraction', fakeAsync(() => {
      seatPlayersWithChips();
      component['vpipByName'].set(new Map([['You', 40], ['Rival', 70]]));

      expect(component.starFills()['You']).toEqual([1, 1, 0, 0, 0]);
      const rival = component.starFills()['Rival'];
      expect(rival.slice(0, 3)).toEqual([1, 1, 1]);
      expect(rival[3]).toBeCloseTo(0.5);
      expect(rival[4]).toBe(0);
    }));

    it('leaves every star empty without enough hands to rate', fakeAsync(() => {
      seatPlayersWithChips();
      component['vpipByName'].set(new Map([['You', null]]));

      expect(component.starFills()['You']).toEqual([0, 0, 0, 0, 0]);
      expect(component.starFills()['Rival']).toEqual([0, 0, 0, 0, 0]);
      expect(component.starLabel(component.sortedPlayers()[0])).toContain('not enough hands');
    }));
  });

  describe('Nameplate', () => {
    const seat = (id: string) => fixture.nativeElement.querySelector(`[data-player-id="${id}"]`) as HTMLElement;
    const text = (id: string, selector: string) => seat(id).querySelector(selector)?.textContent?.trim() ?? null;

    it('has the name, then the stars, then the stack, and no coin', fakeAsync(() => {
      seatPlayersWithChips();

      const parts = Array.from(seat('p2').querySelectorAll('.pod > *'), el => el.className.split(' ')[0])
        .filter(name => name !== 'pod-clock');
      expect(parts).toEqual(['pod-name', 'pod-stars', 'pod-chips']);
      expect(seat('p2').querySelector('.pod .coin')).toBeNull();
    }));

    it('prints the stack as plain digits', fakeAsync(() => {
      seatPlayersWithChips({
        players: [
          createMockPlayer({ id: 'p1', name: 'You', chips: 1000 }),
          createMockPlayer({ id: 'p2', name: 'Rival', chips: 155817, seatPosition: 1 }),
        ],
      });

      expect(text('p2', '[data-cy="player-chips"]')).toBe('155817');
    }));

    it('says All-In where the stack was, once there is none', fakeAsync(() => {
      seatPlayersWithChips({
        players: [
          createMockPlayer({ id: 'p1', name: 'You', chips: 1000 }),
          createMockPlayer({ id: 'p2', name: 'Rival', chips: 0, isAllIn: true, seatPosition: 1 }),
        ],
      });

      expect(text('p2', '[data-cy="player-all-in"]')).toBe('All-In');
      expect(text('p2', '[data-cy="player-chips"]')).toBeNull();
      expect(text('p2', '[data-cy="player-status"]')).toBeNull();
    }));

    it('shows the chips an all-in won back', () => {
      expect(component.isAllInForAll(createMockPlayer({ isAllIn: true, chips: 900 }))).toBe(false);
      expect(component.isAllInForAll(createMockPlayer({ isAllIn: true, chips: 0, folded: true }))).toBe(false);
    });

    it('tags a fold over the picture', fakeAsync(() => {
      seatPlayersWithChips({
        players: [
          createMockPlayer({ id: 'p1', name: 'You', chips: 1000 }),
          createMockPlayer({ id: 'p2', name: 'Rival', chips: 800, folded: true, seatPosition: 1 }),
        ],
      });

      expect(text('p2', '[data-cy="player-status"]')).toBe('Fold');
      expect(text('p1', '[data-cy="player-status"]')).toBeNull();
    }));

    it('colours a name the same every time, and not every name alike', () => {
      const tint = (name: string) => component.avatarTint(createMockPlayer({ name }));

      expect(tint('Abebe')).toBe(tint('Abebe'));
      expect(new Set(['Abebe', 'Mekdes', 'Tesfaye', 'Kidist', 'Yonas', 'Sara'].map(tint)).size).toBeGreaterThan(1);
      expect(tint('\u12A0\u1260\u1260')).toMatch(/^#[0-9a-f]{6}$/);
    });
  });

  describe('Hand labels', () => {
    const card = (suit: string, value: string) => ({ suit, value }) as Player['hand'][number];
    const ACES = [card('HEARTS', 'ACE'), card('CLUBS', 'ACE')];
    const JACKS = [card('SPADES', 'JACK'), card('CLUBS', 'JACK')];
    const BOARD = [card('SPADES', 'ACE'), card('DIAMONDS', 'ACE'), card('CLUBS', 'FOUR')];

    /** You with aces, Rival with jacks and Third out of it, as the server would send them. */
    const deal = (game: Partial<Game>, rival: Partial<Player> = {}, you: Partial<Player> = {}) =>
      seatPlayersWithChips({
        players: [
          createMockPlayer({ id: 'p1', name: 'You', chips: 0, hand: ACES, cardCount: 2, ...you }),
          createMockPlayer({ id: 'p2', name: 'Rival', chips: 0, hand: [], cardCount: 2, seatPosition: 1, ...rival }),
          createMockPlayer({ id: 'p3', name: 'Third', chips: 500, folded: true, hand: [], cardCount: 2, seatPosition: 2 }),
        ],
        ...game,
      });

    const labels = () => Object.fromEntries(component.handLabels());
    const drawn = (id: string) =>
      fixture.nativeElement.querySelector(`[data-player-id="${id}"] [data-cy="hand-label"]`)?.textContent.trim() ?? null;

    it('names no hand while it is still being played', fakeAsync(() => {
      deal({ communityCards: BOARD });
      expect(labels()).toEqual({});
      expect(drawn('p1')).toBeNull();
    }));

    it('names every hand still in, card by card, once all are all in', fakeAsync(() => {
      const faceUp = { hand: JACKS, revealed: true, isAllIn: true };

      deal({ runningOut: true, communityCards: [] }, faceUp, { revealed: true, isAllIn: true });
      expect(labels()).toEqual({ p1: "Pair of A's", p2: "Pair of J's" });

      deal({ runningOut: true, communityCards: BOARD }, faceUp, { revealed: true, isAllIn: true });
      expect(labels()).toEqual({ p1: 'Four of a Kind A', p2: "Two Pair A's and J's" });
      expect(drawn('p2')).toBe("Two Pair A's and J's");
      expect(drawn('p3')).toBeNull();
    }));

    it('names what a showdown turned over, and your own hand, but not one kept hidden', fakeAsync(() => {
      deal({ isFinished: true, communityCards: BOARD, winnerIds: ['p1'] }, {}, { revealed: true });
      expect(labels()).toEqual({ p1: 'Four of a Kind A' });

      deal({ isFinished: true, communityCards: BOARD, winnerIds: ['p2'] }, { hand: JACKS, revealed: true });
      expect(labels()).toEqual({ p1: 'Four of a Kind A', p2: "Two Pair A's and J's" });
    }));

    it('names nothing from one card of two', fakeAsync(() => {
      deal({ isFinished: true, communityCards: BOARD, winnerIds: ['p1'] }, { hand: [JACKS[0]], shownCards: 1 });
      expect(labels()).toEqual({ p1: 'Four of a Kind A' });
    }));

    it('names nothing when the pot was won by everybody else folding', fakeAsync(() => {
      deal({ isFinished: true, communityCards: BOARD, winnerIds: ['p1'] }, { folded: true });
      expect(labels()).toEqual({});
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
