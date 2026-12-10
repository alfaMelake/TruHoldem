import { HttpClientTestingModule } from '@angular/common/http/testing';
import { GameSettingsService } from '../services/game-settings.service';
import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, tick } from '@angular/core/testing';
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
import { Subject, of, throwError } from 'rxjs';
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
        RouterTestingModule.withRoutes([
          { path: 'tables', children: [] },
          { path: 'tournaments/:id/play', children: [] },
        ]),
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

    it('empties purple over the first ten seconds of forty, then red over the last thirty', fakeAsync(() => {
      const turn = (left: number) => seatPlayersWithChips({
        tableStatus: 'RUNNING',
        currentPlayerIndex: 0,
        turnSeconds: 40,
        turnSecondsRemaining: left,
        players: [
          createMockPlayer({ id: 'p1', name: 'You', seatPosition: 0 }),
          createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 1 }),
        ],
      });
      const bar = () => fixture.nativeElement.querySelector('[data-cy="turn-indicator"]') as HTMLElement;

      turn(40);
      expect(component.turnStage().final).toBe(false);
      expect(component.turnStage().fill).toBeCloseTo(1, 1);

      turn(35);
      expect(component.turnStage().final).toBe(false);
      expect(component.turnStage().fill).toBeCloseTo(0.5, 1);
      expect(bar().classList).not.toContain('is-final');

      // The first stage is over: the red one starts full.
      turn(30);
      expect(component.turnStage().final).toBe(true);
      expect(component.turnStage().fill).toBeCloseTo(1, 1);

      turn(15);
      fixture.detectChanges();
      expect(component.turnStage().fill).toBeCloseTo(0.5, 1);
      expect(bar().classList).toContain('is-final');
      expect(bar().style.transform).toMatch(/^scaleX\(0\.[45]/);
    }));

    it('draws a turn no longer than the red stage in red throughout', fakeAsync(() => {
      seatPlayersWithChips({ tableStatus: 'RUNNING', currentPlayerIndex: 0, turnSeconds: 5, turnSecondsRemaining: 5 });

      expect(component.turnStage()).toEqual({ fill: expect.closeTo(1, 1), final: true });
    }));

    it('shows no clock at a table that has not dealt yet', fakeAsync(() => {
      seatPlayersWithChips({ tableStatus: 'WAITING', currentPlayerIndex: 0, turnSeconds: 30 });

      expect(component.activeTurnPlayerId()).toBeNull();
      expect(component.turnProgress()).toBeNull();
    }));
  });

  describe('Rules the server decides', () => {
    const button = (cy: string) => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`) as HTMLButtonElement | null;

    /** The viewer (p1) on the clock, facing a bet, with what the server says they may do. */
    const facing = (you: Partial<Player>, currentBet: number): Game => {
      const game = seatPlayersWithChips({
        tableStatus: 'RUNNING',
        handNumber: 2,
        phase: 'PRE_FLOP',
        currentPlayerIndex: 0,
        currentBet,
        minRaiseAmount: 80,
        minRaiseTo: currentBet + 80,
        bigBlind: 20,
        players: [
          createMockPlayer({ id: 'p1', name: 'You', seatPosition: 0, cardCount: 2, ...you }),
          createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 1, cardCount: 2, betAmount: currentBet }),
        ],
      });
      fixture.detectChanges();
      return game;
    };

    it('offers only call or fold when a short all-in has not re-opened the betting', fakeAsync(() => {
      facing({ chips: 900, betAmount: 100, canRaise: false }, 120);

      expect(component.canRaise()).toBe(false);
      expect(button('call-btn')).toBeTruthy();
      expect(button('fold-btn')).toBeTruthy();
      expect(button('all-in-btn')).toBeNull();
      expect(button('raise-btn')?.disabled).toBe(true);
    }));

    it('offers All-In as the call when the stack does not cover it', fakeAsync(() => {
      facing({ chips: 15, betAmount: 0, canRaise: false }, 100);

      expect(button('call-btn')).toBeNull();
      expect(button('all-in-btn')).toBeTruthy();
    }));

    it('takes the least raise from the server', fakeAsync(() => {
      facing({ chips: 900, betAmount: 0, canRaise: true }, 15);

      expect(component.betMin()).toBe(95);
    }));

    it('shows the main pot and each side pot while the hand is played', fakeAsync(() => {
      facing({ chips: 900, betAmount: 0 }, 20);
      seatPlayersWithChips({
        ...component.game()!,
        pots: [
          { amount: 500, eligiblePlayerIds: ['p1', 'p2'], winners: [] },
          { amount: 473, eligiblePlayerIds: ['p2'], winners: [] },
        ],
      } as Partial<Game>);
      fixture.detectChanges();

      const pills = Array.from(fixture.nativeElement.querySelectorAll('[data-cy="side-pot"]')) as HTMLElement[];
      const label = (p: HTMLElement) =>
        `${p.querySelector('.side-pot-label')?.textContent?.trim()} ${p.querySelector('.numeric')?.textContent?.trim()}`;
      expect(pills.map(label)).toEqual(['Main 500', 'Side 1 473']);
      expect(pills[1].title).toContain('Rival');
    }));

    it("shows each winner what they won from the settled pots, a split included", fakeAsync(() => {
      seatPlayersWithChips({
        tableStatus: 'WAITING',
        isFinished: true,
        winnerIds: ['p1', 'p2'],
        winningAmount: 550,
        pots: [
          { amount: 300, eligiblePlayerIds: ['p1', 'p2'], winners: [{ playerId: 'p1', amount: 150 }, { playerId: 'p2', amount: 150 }] },
          { amount: 400, eligiblePlayerIds: ['p2'], winners: [{ playerId: 'p2', amount: 400 }] },
        ],
      });
      const [you, rival] = component.game()!.players;

      expect(component.wonAmount(you)).toBe(150);
      expect(component.wonAmount(rival)).toBe(550);
      expect(component.showsWinAmount(you)).toBe(true);
    }));

    it('lets a player waiting for the big blind post now', fakeAsync(() => {
      seatPlayersWithChips({
        tableStatus: 'RUNNING',
        handNumber: 3,
        currentPlayerIndex: 1,
        bigBlind: 20,
        smallBlind: 10,
        players: [
          createMockPlayer({ id: 'p1', name: 'You', seatPosition: 0, folded: true, sittingOut: true,
            waitingForBigBlind: true, missedSmallBlind: true }),
          createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 1, cardCount: 2 }),
        ],
      });
      component['currentTableId'] = 't1';
      fixture.detectChanges();
      const post = spyOn(TestBed.inject(TableService), 'postBlind').and.returnValue(of(new Game()));
      spyOn(component['store'], 'setGameFromPrivateView');

      expect(fixture.nativeElement.querySelector('[data-cy="waiting-for-bb-message"]')?.textContent)
        .toContain('Waiting for the big blind');
      const postNow = button('post-blind-now-btn')!;
      expect(postNow.textContent).toContain('30');      // a big blind live and the missed small blind
      postNow.click();

      expect(post).toHaveBeenCalledWith('t1', 'p1', true);
    }));
  });

  describe('Run it twice', () => {
    const c = (value: string, suit: string) => ({ value, suit }) as Card;
    const flop = [c('EIGHT', 'DIAMONDS'), c('TWO', 'HEARTS'), c('QUEEN', 'DIAMONDS')];
    const firstRun = [...flop, c('TEN', 'DIAMONDS'), c('EIGHT', 'HEARTS')];
    const secondRun = [...flop, c('NINE', 'SPADES'), c('SEVEN', 'SPADES')];
    const button = (cy: string) => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`) as HTMLButtonElement | null;
    const all = (cy: string) => Array.from(fixture.nativeElement.querySelectorAll(`[data-cy="${cy}"]`)) as HTMLElement[];

    /** Everyone all in on the flop, choosing: the viewer's own answer as given. */
    const choosing = (mine: 'PENDING' | 'ONCE' | 'TWICE' | null, overrides: Partial<Game> = {}): Game => {
      const game = seatPlayersWithChips({
        tableStatus: 'RUNNING',
        handNumber: 3,
        phase: 'FLOP',
        currentPlayerIndex: -1,
        currentPot: 2000,
        communityCards: flop,
        runItDeciding: true,
        runItSecondsRemaining: 7,
        runItSeconds: 10,
        runCount: 1,
        players: [
          createMockPlayer({ id: 'p1', name: 'You', seatPosition: 0, chips: 0, isAllIn: mine !== null,
            folded: mine === null, cardCount: 2, runItChoice: mine }),
          createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 1, chips: 0, isAllIn: true, cardCount: 2,
            runItChoice: 'DECIDED' }),
          createMockPlayer({ id: 'p3', name: 'Third', seatPosition: 2, chips: 400, cardCount: 2,
            runItChoice: 'PENDING' }),
        ],
        ...overrides,
      });
      component['currentTableId'] = 't1';
      fixture.detectChanges();
      return game;
    };

    /** The clock on a seat's nameplate, by player id. */
    const clockOn = (id: string) =>
      fixture.nativeElement.querySelector(`[data-player-id="${id}"] [data-cy="run-it-clock"]`) as HTMLElement | null;

    it('asks the viewer in the dock, in place of the betting buttons, with nothing in the middle', fakeAsync(() => {
      choosing('PENDING');

      expect(component.runItAsked()).toBe(true);
      expect(button('run-once-btn')?.textContent).toContain('Run Once');
      expect(button('run-twice-btn')?.textContent).toContain('Run Twice');
      expect(button('run-once-btn')?.closest('.action-dock')).not.toBeNull();
      expect(button('run-twice-btn')?.closest('.action-dock')).not.toBeNull();
      expect(button('fold-btn')).toBeNull();
      expect(button('raise-btn')).toBeNull();
      expect(button('pre-actions')).toBeNull();
      expect(fixture.nativeElement.querySelector('.table-centre [data-cy="run-once-btn"]')).toBeNull();
      discardPeriodicTasks();
    }));

    it('runs the time left to answer on the viewer\'s own nameplate only, like a turn clock', fakeAsync(() => {
      choosing('PENDING');

      expect(clockOn('p1')).not.toBeNull();
      expect(clockOn('p1')!.classList).toContain('pod-clock');
      expect(clockOn('p1')!.style.transform).toMatch(/^scaleX\(0\.(69|7)/);
      expect(clockOn('p2')).toBeNull();
      expect(clockOn('p3')).toBeNull();
      expect(component.runItTimeShare()).toBeCloseTo(0.7, 1);
      discardPeriodicTasks();
    }));

    it('counts from each new figure the server sends, so every screen shows the same time', fakeAsync(() => {
      choosing('PENDING');
      choosing('PENDING', { runItSecondsRemaining: 4.2 });

      expect(component.runItTimeShare()).toBeCloseTo(0.42, 1);
      discardPeriodicTasks();
    }));

    it('takes the clock off the nameplate once the viewer has answered', fakeAsync(() => {
      choosing('PENDING');
      spyOn(TestBed.inject(TableService), 'runIt').and.returnValue(of(new Game()));
      spyOn(component['store'], 'setGameFromPrivateView');

      button('run-twice-btn')!.click();
      fixture.detectChanges();

      expect(clockOn('p1')).toBeNull();
      discardPeriodicTasks();
    }));

    it('sends the answer, then shows it while the others choose', fakeAsync(() => {
      choosing('PENDING');
      const answer = spyOn(TestBed.inject(TableService), 'runIt').and.returnValue(of(new Game()));
      spyOn(component['store'], 'setGameFromPrivateView');

      button('run-twice-btn')!.click();
      fixture.detectChanges();

      expect(answer).toHaveBeenCalledWith('t1', 'p1', true);
      expect(button('run-twice-btn')).toBeNull();
      expect(button('run-it-status')?.textContent).toContain('You chose twice');
      discardPeriodicTasks();
    }));

    it('asks again in the next hand, though its answer came back after the last choice closed', fakeAsync(() => {
      choosing('PENDING');
      const reply = new Subject<Game>();
      spyOn(TestBed.inject(TableService), 'runIt').and.returnValue(reply);
      spyOn(component['store'], 'setGameFromPrivateView');

      // The last to answer: the table hears the choice closed before the answer's own reply.
      button('run-twice-btn')!.click();
      choosing('PENDING', { runItDeciding: false, runCount: 2 });
      reply.next(new Game());
      fixture.detectChanges();

      // The next hand's choice opens: asked again, not told it chose twice.
      choosing('PENDING', { handNumber: 4 });
      expect(component.runItAsked()).toBe(true);
      expect(button('run-twice-btn')).not.toBeNull();
      expect(button('run-it-status')).toBeNull();
      discardPeriodicTasks();
    }));

    it('takes one answer: a second press while the first is on its way sends nothing', fakeAsync(() => {
      choosing('PENDING');
      const answer = spyOn(TestBed.inject(TableService), 'runIt').and.returnValue(new Subject<Game>());

      button('run-once-btn')!.click();
      fixture.detectChanges();
      button('run-twice-btn')!.click();

      expect(answer).toHaveBeenCalledTimes(1);
      expect(answer).toHaveBeenCalledWith('t1', 'p1', false);
      expect(button('run-twice-btn')!.disabled).toBe(true);
      discardPeriodicTasks();
    }));

    it('shows a player not asked who has answered, never how, and no buttons', fakeAsync(() => {
      choosing(null);

      expect(component.runItAsked()).toBe(false);
      expect(button('run-once-btn')).toBeNull();
      expect(button('run-twice-btn')).toBeNull();
      expect(button('run-it-status')?.textContent).toContain('1 of 2 answered');
      discardPeriodicTasks();
    }));

    it('deals the first run as it always does until the second run begins', fakeAsync(() => {
      seatPlayersWithChips({
        tableStatus: 'RUNNING', handNumber: 3, phase: 'RIVER', currentPlayerIndex: -1, runningOut: true,
        runCount: 2, runItSharedCards: 3, communityCards: firstRun, secondBoard: flop,
      });

      expect(component.secondRunStarted()).toBe(false);
      expect(button('second-run')).toBeNull();
      expect(all('community-card').some(card => card.classList.contains('run-raised'))).toBe(false);
      expect(button('runout-note')?.textContent).toContain('running it twice');
    }));

    it('lays the second run under the first, whose own cards rise; the shared flop stays', fakeAsync(() => {
      seatPlayersWithChips({
        tableStatus: 'RUNNING', handNumber: 3, phase: 'RIVER', currentPlayerIndex: -1, runningOut: true,
        runCount: 2, runItSharedCards: 3, communityCards: firstRun, secondBoard: secondRun,
      });

      const board = all('community-card');
      expect(board).toHaveLength(5);
      expect(board.map(card => card.classList.contains('run-raised'))).toEqual([false, false, false, true, true]);
      expect(all('second-run-card')).toHaveLength(2);
      expect(component.secondRunSlots().map(slot => slot.card)).toEqual([null, null, null, secondRun[3], secondRun[4]]);
    }));

    it('with an all-in before the flop, runs two whole boards', fakeAsync(() => {
      seatPlayersWithChips({
        tableStatus: 'RUNNING', handNumber: 3, phase: 'RIVER', currentPlayerIndex: -1, runningOut: true,
        runCount: 2, runItSharedCards: 0, communityCards: firstRun, secondBoard: secondRun.slice(0, 3),
      });

      expect(all('community-card').every(card => card.classList.contains('run-raised'))).toBe(true);
      expect(all('second-run-card')).toHaveLength(3);
    }));
  });

  describe('Straddles', () => {
    const ace = { suit: 'SPADES', value: 'ACE' } as Card;
    const king = { suit: 'HEARTS', value: 'KING' } as Card;

    /** A hand whose straddle the seat at `index` is deciding, with nobody's cards turned over. */
    const deciding = (index: number, overrides: Partial<Game> = {}): Game => {
      const game = seatPlayersWithChips({
        tableStatus: 'RUNNING',
        handNumber: 3,
        phase: 'PRE_FLOP',
        currentPlayerIndex: index,
        currentBet: 20,
        currentPot: 30,
        turnSeconds: 40,
        turnSecondsRemaining: 5,
        straddleOpen: true,
        straddleAmount: 40,
        straddleSeconds: 5,
        players: [
          createMockPlayer({ id: 'p1', name: 'You', seatPosition: 0, cardCount: 2, hand: [] }),
          createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 1, cardCount: 2, betAmount: 10 }),
          createMockPlayer({ id: 'p3', name: 'Third', seatPosition: 2, cardCount: 2, betAmount: 20 }),
        ],
        ...overrides,
      });
      component['currentTableId'] = 't1';
      fixture.detectChanges();
      return game;
    };
    const button = (cy: string) => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`) as HTMLButtonElement | null;

    it('offers the viewer Decline and Straddle in place of the action buttons', fakeAsync(() => {
      deciding(0);

      expect(component.straddleChoice()).toBe(true);
      expect(component.canPlayerAct()).toBe(false);
      expect(button('straddle-decline-btn')?.textContent).toContain('Decline');
      expect(button('straddle-btn')?.textContent).toContain('Straddle');
      expect(button('straddle-btn')?.textContent).toContain('40');
      for (const gone of ['fold-btn', 'check-btn', 'call-btn', 'raise-btn', 'all-in-btn', 'pre-actions']) {
        expect(button(gone)).toBeNull();
      }
    }));

    it('sends the answer, straddling or declining', fakeAsync(() => {
      deciding(0);
      const answer = spyOn(TestBed.inject(TableService), 'straddle').and.returnValue(of(new Game()));
      spyOn(component['store'], 'setGameFromPrivateView');

      button('straddle-btn')!.click();
      expect(answer).toHaveBeenCalledWith('t1', 'p1', true);

      button('straddle-decline-btn')!.click();
      expect(answer).toHaveBeenCalledWith('t1', 'p1', false);
    }));

    it('takes one press while the answer is on its way', fakeAsync(() => {
      deciding(0);
      const answer = spyOn(TestBed.inject(TableService), 'straddle').and.returnValue(new Subject<Game>());

      button('straddle-btn')!.click();
      fixture.detectChanges();
      button('straddle-decline-btn')!.click();

      expect(answer).toHaveBeenCalledTimes(1);
      expect(button('straddle-btn')!.disabled).toBe(true);
    }));

    it('shows nobody else the straddle buttons, nor the betting ones yet', fakeAsync(() => {
      deciding(1);

      expect(component.straddleChoice()).toBe(false);
      for (const gone of ['straddle-btn', 'straddle-decline-btn', 'fold-btn', 'call-btn']) {
        expect(button(gone)).toBeNull();
      }
    }));

    it('runs the decision on a five-second clock in the first stage colour', fakeAsync(() => {
      deciding(1, { turnSecondsRemaining: 2.5 });
      fixture.detectChanges();

      expect(component.turnStage().final).toBe(false);
      expect(component.turnStage().fill).toBeCloseTo(0.5, 1);
      const bar = fixture.nativeElement.querySelector('[data-cy="turn-indicator"]') as HTMLElement;
      expect(bar.classList).not.toContain('is-final');
    }));

    it("lays the viewer's cards face down until the straddles are settled", fakeAsync(() => {
      deciding(1);
      const drawn = () => component.canvasState().seats.find(seat => seat.hero)?.cards;

      expect(component.heroCards()).toEqual([null, null]);
      expect(fixture.nativeElement.querySelectorAll('[data-cy="hero-card-slot"]').length).toBe(2);
      expect(drawn()).toEqual([null, null]);

      deciding(1, {
        straddleOpen: false,
        straddleAmount: 0,
        players: [
          createMockPlayer({ id: 'p1', name: 'You', seatPosition: 0, cardCount: 2, hand: [ace, king] }),
          createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 1, cardCount: 2, betAmount: 10 }),
          createMockPlayer({ id: 'p3', name: 'Third', seatPosition: 2, cardCount: 2, betAmount: 20 }),
        ],
      });
      expect(drawn()).toEqual([ace, king]);
    }));

    it('tells the tab the decision is a straddle, on its own clock', fakeAsync(() => {
      deciding(0);

      expect(component.tabState()).toEqual(expect.objectContaining({ heroTurn: true, straddle: true, turnSeconds: 5 }));
    }));

    it('fires nothing queued on a straddle decision', fakeAsync(() => {
      deciding(1);
      component.togglePreAction('CHECK_FOLD');
      const fold = spyOn(component, 'fold');

      deciding(0);

      expect(fold).not.toHaveBeenCalled();
      expect(component.preAction()).toBe('CHECK_FOLD');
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

  describe('The table menu', () => {
    it('stands up from the seat and stays at the table to watch', fakeAsync(() => {
      seatPlayersWithChips();
      component['currentTableId'] = 't1';
      const leave = spyOn(TestBed.inject(TableService), 'leaveTable').and.returnValue(of(null));
      const closeTab = jest.fn();
      component.closeTab.subscribe(closeTab);
      const navigate = jest.spyOn(TestBed.inject(Router), 'navigate');
      expect(component.canStandUp()).toBe(true);

      component.standUp();
      tick();

      expect(leave).toHaveBeenCalledWith('t1', 'p1');
      expect(closeTab).not.toHaveBeenCalled();
      expect(navigate).not.toHaveBeenCalled();
      expect(gameStore.loadTable).toHaveBeenCalledWith('t1');
    }));

    it('asks before standing up, and stands up only when told yes', fakeAsync(() => {
      seatPlayersWithChips();
      component['currentTableId'] = 't1';
      const leave = spyOn(TestBed.inject(TableService), 'leaveTable').and.returnValue(of(null));
      const confirm = () => fixture.nativeElement.querySelector('[data-cy="stand-up-confirm"]') as HTMLElement | null;
      const press = (cy: string) => {
        (fixture.nativeElement.querySelector(`[data-cy="${cy}"]`) as HTMLElement).click();
        fixture.detectChanges();
      };

      component.askToStandUp();
      fixture.detectChanges();
      expect(confirm()!.textContent).toContain('Stand up?');
      expect(confirm()!.querySelector('[data-cy="stand-up-between-hands"]')!.textContent).toContain('stay at the table to watch');
      expect(leave).not.toHaveBeenCalled();

      press('stay-seated-btn');
      expect(confirm()).toBeNull();
      expect(leave).not.toHaveBeenCalled();

      component.askToStandUp();
      fixture.detectChanges();
      press('confirm-stand-up-btn');
      tick();
      expect(confirm()).toBeNull();
      expect(leave).toHaveBeenCalledWith('t1', 'p1');
    }));

    it('says standing up mid-hand folds the cards', fakeAsync(() => {
      seatPlayersWithChips({ tableStatus: 'RUNNING', phase: 'FLOP' });
      component.askToStandUp();
      fixture.detectChanges();
      const confirm = fixture.nativeElement.querySelector('[data-cy="stand-up-confirm"]') as HTMLElement;
      expect(confirm.textContent).toContain('Stand up from this hand?');
      expect(confirm.textContent).toContain('Standing up folds it');
      expect(confirm.querySelector('[data-cy="confirm-stand-up-btn"]')!.textContent).toContain('Fold & stand up');
    }));

    it('says nothing once the seat has gone after standing up', fakeAsync(() => {
      seatPlayersWithChips();
      component['currentTableId'] = 't1';
      spyOn(TestBed.inject(TableService), 'leaveTable').and.returnValue(of(null));
      const info = jest.spyOn(component['errorHandler'], 'addInfo');
      component.askToStandUp();
      component.confirmStandUp();
      tick();

      // The table without this player in it: watching now.
      seatPlayersWithChips({ viewerPlayerId: undefined, players: [createMockPlayer({ id: 'p2', name: 'Rival' })] });
      tick();
      expect(info).not.toHaveBeenCalled();
      expect(component.humanPlayer()).toBeFalsy();
    }));

    it('cannot stand up without a seat, or twice from a seat being given up', fakeAsync(() => {
      seatPlayersWithChips({ viewerPlayerId: undefined, players: [createMockPlayer({ id: 'p2', name: 'Rival' })] });
      expect(component.canStandUp()).toBe(false);
      const leave = spyOn(TestBed.inject(TableService), 'leaveTable').and.returnValue(of(null));
      component.standUp();
      expect(leave).not.toHaveBeenCalled();

      seatPlayersWithChips({
        players: [createMockPlayer({ id: 'p1', name: 'You', leaving: true }), createMockPlayer({ id: 'p2', name: 'Rival' })],
      });
      expect(component.canStandUp()).toBe(false);
    }));

    it('asks before leaving from a seat, and just closes the table when watching', fakeAsync(() => {
      seatPlayersWithChips();
      const leaveTable = spyOn(component, 'leaveTable');
      component.leaveGame();
      expect(component.leaveConfirmOpen()).toBe(true);
      expect(leaveTable).not.toHaveBeenCalled();
      fixture.detectChanges();
      expect(fixture.nativeElement.querySelector('[data-cy="leave-confirm"]').textContent).toContain('Leave this table?');

      component.leaveConfirmOpen.set(false);
      seatPlayersWithChips({ viewerPlayerId: undefined, players: [createMockPlayer({ id: 'p2', name: 'Rival' })] });
      component.leaveGame();
      expect(component.leaveConfirmOpen()).toBe(false);
      expect(leaveTable).toHaveBeenCalled();
    }));

    it('adds money only for a seated player whose stack is below the table maximum', fakeAsync(() => {
      const seatedWith = (chips: number, extra: Partial<Player> = {}) => seatPlayersWithChips({
        bigBlind: 20,
        players: [createMockPlayer({ id: 'p1', name: 'You', chips, ...extra }), createMockPlayer({ id: 'p2', name: 'Rival' })],
      });

      // Below the maximum of 100 big blinds (2,000 here), an empty stack included.
      seatedWith(1000);
      expect(component.canAddMoney()).toBe(true);
      seatedWith(0);
      expect(component.canAddMoney()).toBe(true);

      // A full stack, one above it, and one that chips already waiting would fill.
      seatedWith(2000);
      expect(component.canAddMoney()).toBe(false);
      seatedWith(3500);
      expect(component.canAddMoney()).toBe(false);
      seatedWith(1500, { pendingTopUp: 500 });
      expect(component.canAddMoney()).toBe(false);

      // A seat being given up, and no seat at all, even with seats free to buy into.
      seatedWith(1000, { leaving: true });
      expect(component.canAddMoney()).toBe(false);
      seatPlayersWithChips({ viewerPlayerId: undefined, players: [createMockPlayer({ id: 'p2', name: 'Rival' })] });
      expect(component.canTakeSeat()).toBe(true);
      expect(component.canAddMoney()).toBe(false);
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

    describe('shown to the table by touch', () => {
      const ace = { suit: 'SPADES', value: 'ACE' } as Card;
      const king = { suit: 'HEARTS', value: 'KING' } as Card;
      const NOW = { revealed: false };

      const midHand = (you: Partial<Player> = {}): Game => {
        const game = seatPlayersWithChips({
          tableStatus: 'RUNNING',
          handNumber: 4,
          phase: 'FLOP',
          currentPot: 120,
          players: [
            createMockPlayer({ id: 'p1', name: 'You', seatPosition: 0, hand: [ace, king], ...NOW, ...you }),
            createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 1, cardCount: 2 }),
          ],
        });
        component['currentTableId'] = 't1';
        return game;
      };
      const slots = (): HTMLElement[] =>
        Array.from(fixture.nativeElement.querySelectorAll('[data-cy="hero-card-slot"]'));
      const touchTop = (index: number) =>
        (slots()[index].querySelector('[data-cy="hero-card-show"]') as HTMLButtonElement).click();

      it('shows the card touched, while the hand is being played', fakeAsync(() => {
        midHand();
        const tables = TestBed.inject(TableService);
        const show = spyOn(tables, 'showCards').and.returnValue(of(new Game()));
        spyOn(component['store'], 'setGameFromPrivateView');

        touchTop(1);

        expect(show).toHaveBeenCalledWith('t1', 'p1', 2, true);
      }));

      it('hides a card the table can already see', fakeAsync(() => {
        midHand({ shownCards: 1 });
        const tables = TestBed.inject(TableService);
        const show = spyOn(tables, 'showCards').and.returnValue(of(new Game()));
        spyOn(component['store'], 'setGameFromPrivateView');

        touchTop(0);

        expect(show).toHaveBeenCalledWith('t1', 'p1', 1, false);
      }));

      it('lifts the card at the touch, before the server has answered', fakeAsync(() => {
        midHand();
        const tables = TestBed.inject(TableService);
        spyOn(tables, 'showCards').and.returnValue(new Subject<Game>());

        touchTop(0);
        fixture.detectChanges();

        expect(slots()[0].classList).toContain('is-shown');
        expect(slots()[1].classList).not.toContain('is-shown');
        expect(slots()[0].querySelector('[data-cy="hero-card-eye"]')).toBeTruthy();
        expect(component.canvasState().seats.find(seat => seat.hero)?.shown).toBe(1);
      }));

      it('puts the card back when the server will not show it', fakeAsync(() => {
        midHand();
        const tables = TestBed.inject(TableService);
        spyOn(tables, 'showCards').and.returnValue(throwError(() => ({ error: { message: 'No' } })));
        spyOn(component['store'], 'setError');

        touchTop(0);
        fixture.detectChanges();

        expect(slots()[0].classList).not.toContain('is-shown');
        expect(component['store'].setError).toHaveBeenCalledWith('No');
      }));

      it('marks the cards you chose to show, with an eye over each', fakeAsync(() => {
        midHand({ shownCards: 2 });
        expect(slots().map(slot => slot.classList.contains('is-shown'))).toEqual([false, true]);
        expect(fixture.nativeElement.querySelectorAll('[data-cy="hero-card-eye"]').length).toBe(1);
        expect(slots()[1].querySelector('[data-cy="hero-card-eye"]')).toBeTruthy();
      }));

      it('marks nothing on a hand turned over for everybody that you did not choose to show', fakeAsync(() => {
        midHand({ revealed: true, shownCards: 0 });

        expect(slots().map(slot => slot.classList.contains('is-shown'))).toEqual([false, false]);
        expect(fixture.nativeElement.querySelectorAll('[data-cy="hero-card-eye"]').length).toBe(0);
        // Face up for everyone: there is nothing left to switch.
        expect(fixture.nativeElement.querySelector('[data-cy="hero-card-show"]')).toBeNull();
        expect(component.heroShown()).toBe(3);
      }));

      it('keeps the eye on a card you showed when the hand is then turned over whole', fakeAsync(() => {
        midHand({ revealed: true, shownCards: 1 });

        expect(slots().map(slot => slot.classList.contains('is-shown'))).toEqual([true, false]);
        expect(fixture.nativeElement.querySelectorAll('[data-cy="hero-card-eye"]').length).toBe(1);
      }));

      it('gives the Show button the same mark once both are shown', fakeAsync(() => {
        midHand({ hand: [ace, king] });
        seatPlayersWithChips({
          isFinished: true,
          players: [
            createMockPlayer({ id: 'p1', name: 'You', seatPosition: 0, hand: [ace, king] }),
            createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 1, cardCount: 2 }),
          ],
        });
        component['currentTableId'] = 't1';
        const tables = TestBed.inject(TableService);
        const show = spyOn(tables, 'showCards').and.returnValue(new Subject<Game>());

        expect(component.canShowCards()).toBe(true);
        component.showCards(3);
        fixture.detectChanges();

        expect(show).toHaveBeenCalledWith('t1', 'p1', 3, true);
        expect(slots().every(slot => slot.classList.contains('is-shown'))).toBe(true);
        expect(component.canShowCards()).toBe(false);
      }));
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

    it('puts the pot over the board, and the chips already in it under the board', fakeAsync(() => {
      handInPlay();
      const centre = fixture.nativeElement.querySelector('.table-centre') as HTMLElement;
      const order = Array.from(centre.children).map(el => el.className.split(' ')[0]);

      expect(order.indexOf('pot-row')).toBeLessThan(order.indexOf('board'));
      expect(order.indexOf('board')).toBeLessThan(order.indexOf('pile-row'));
      expect(centre.querySelector('[data-cy="pot-value"]')?.textContent?.trim()).toBe('150');
      // 150 in the pot, 50 and 100 of it still in front of the seats.
      expect(component.potInMiddle()).toBe(0);
      expect(centre.querySelector('[data-cy="pot-chips"]')).toBeNull();
    }));

    it('stacks the pile with what the rounds before this one put in', fakeAsync(() => {
      seatPlayersWithChips({
        tableStatus: 'RUNNING',
        handNumber: 7,
        currentPot: 400,
        players: [
          createMockPlayer({ id: 'p1', name: 'You', seatPosition: 0, hand: [ace, king], betAmount: 60 }),
          createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 3, cardCount: 2, betAmount: 60 }),
        ],
      });

      expect(component.potInMiddle()).toBe(280);
      expect(fixture.nativeElement.querySelector('[data-cy="pot-chips-value"]')?.textContent?.trim()).toBe('280');
    }));

    it('stands a bet on its chips, with no coin beside the amount', fakeAsync(() => {
      handInPlay();
      const bet = fixture.nativeElement.querySelector('[data-player-id="p2"] [data-cy="player-bet"]') as HTMLElement;

      expect(Array.from(bet.children).map(el => el.className)).toEqual(['chip-stack', 'bet-pill']);
      expect(bet.querySelector('.coin')).toBeNull();
      expect(bet.textContent?.trim()).toBe('100');
    }));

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

      // On the Buy-In sheet, with how long the seat is held.
      fixture.detectChanges();
      expect(document.body.querySelector('[data-cy="refill-modal"]')).toBeTruthy();
      expect(document.body.querySelector('[data-cy="refill-notice"]')!.textContent)
        .toMatch(/buy in again within 0\d:\d\d to keep your seat/);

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

  });

  describe('Tournament tables', () => {
    // A tournament table has a page of its own, with the tournament's clock and field
    // round it; opened here (an old link, say) it goes there.
    it('sends a tournament table opened in the cash room to its tournament page', fakeAsync(() => {
      const router = TestBed.inject(Router);
      const navigate = jest.spyOn(router, 'navigate').mockResolvedValue(true);
      seatPlayersWithChips({ maxSeats: 9, tournamentId: 't-1' });
      expect(navigate).toHaveBeenCalledWith(['/tournaments', 't-1', 'play']);
    }));

    it('keeps a cash table where it is', fakeAsync(() => {
      const router = TestBed.inject(Router);
      const navigate = jest.spyOn(router, 'navigate').mockResolvedValue(true);
      seatPlayersWithChips({ maxSeats: 6 });
      expect(navigate).not.toHaveBeenCalled();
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
      expect(document.body.querySelector('[data-cy="buyin-game"]')!.textContent).toContain("NL Hold'em");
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
      // From a big blind up to the room left.
      expect(component.topUpMin()).toBe(50);

      component.setTopUp(99_999);
      expect(component.topUpAmount()).toBe(2000);
      component.setTopUp(1);
      expect(component.topUpAmount()).toBe(50);
    }));

    it('adds chips on the Buy-In sheet, which says when they wait for the hand to end', fakeAsync(() => {
      seated(3000, { tableStatus: 'RUNNING', phase: 'FLOP' });
      component.openAddStack();
      fixture.detectChanges();

      const sheet = document.body.querySelector('[data-cy="topup-modal"]') as HTMLElement;
      expect(sheet.querySelector('.bi-title')!.textContent).toContain('Buy-In');
      expect(document.body.querySelector('[data-cy="topup-charge"]')!.textContent).toContain('2,000');
      expect(document.body.querySelector('[data-cy="topup-notice"]')!.textContent)
        .toContain('the chips join your stack when it ends');

      (document.body.querySelector('[data-cy="topup-close-btn"]') as HTMLElement).click();
      expect(component.topUpOpen()).toBe(false);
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

      // With this sheet's own key: the same press sent twice adds the chips once.
      expect(topUp).toHaveBeenCalledWith('t1', 'p1', 500, expect.any(String));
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

  describe('Table settings', () => {
    const settings = () => TestBed.inject(GameSettingsService);
    const at = (cy: string) => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`) as HTMLElement | null;
    const checkIsFree: Partial<Game> = {
      tableStatus: 'RUNNING', phase: 'FLOP', handNumber: 4, currentBet: 0, currentPlayerIndex: 0, bigBlind: 20,
    };

    // Settings are saved as they change: none of these may reach the next test.
    afterEach(() => {
      settings().resetToDefaults();
      TestBed.tick();
      localStorage.removeItem('truholdem_game_settings');
    });

    it('counts in big blinds by the kind of table: Display Stack In BB for cash, the tournament box for tournaments', fakeAsync(() => {
      settings().update({ stackInBigBlinds: true, tournamentStackInBigBlinds: false });
      seatPlayersWithChips({ bigBlind: 20 });
      expect(component.chipUnit()).toBe(20);

      seatPlayersWithChips({ bigBlind: 20, tournamentId: 'tour-1' });
      expect(component.chipUnit()).toBe(0);

      settings().update({ stackInBigBlinds: false, tournamentStackInBigBlinds: true });
      expect(component.chipUnit()).toBe(20);
      seatPlayersWithChips({ bigBlind: 20 });
      expect(component.chipUnit()).toBe(0);
    }));

    it("writes the hero's bet amount in big blinds too", fakeAsync(() => {
      settings().update({ stackInBigBlinds: true });
      seatPlayersWithChips({ ...checkIsFree, minRaiseAmount: 20, currentPot: 300 });
      component.setBet(60);
      fixture.detectChanges();
      expect(at('raise-btn')!.textContent).toContain('3 BB');
    }));

    it('hides what each player has bet with Display Bet Amounts unticked, and keeps the pot', fakeAsync(() => {
      const players = [
        createMockPlayer({ id: 'p1', name: 'You', chips: 1000, betAmount: 40 }),
        createMockPlayer({ id: 'p2', name: 'Rival', chips: 800, betAmount: 40 }),
      ];
      seatPlayersWithChips({ ...checkIsFree, currentPot: 80, players });
      const bets = fixture.nativeElement.querySelectorAll('[data-cy="player-bet"]').length;
      expect(bets).toBeGreaterThan(0);
      expect(fixture.nativeElement.querySelectorAll('.bet-pill').length).toBe(bets);

      settings().update({ showBetAmounts: false });
      fixture.detectChanges();
      expect(fixture.nativeElement.querySelectorAll('.bet-pill').length).toBe(0);
      // The chips are still there, without the amount; the pot is untouched.
      expect(fixture.nativeElement.querySelectorAll('[data-cy="player-bet"]').length).toBe(bets);
      expect(at('pot-value')!.textContent).toContain('80');
    }));

    it('offers nothing to show after the hand with Auto Muck Cards ticked', fakeAsync(() => {
      const hand = [{ suit: 'HEARTS', value: 'ACE' }, { suit: 'SPADES', value: 'KING' }] as Card[];
      const players = [
        createMockPlayer({ id: 'p1', name: 'You', chips: 1000, hand }),
        createMockPlayer({ id: 'p2', name: 'Rival', chips: 800 }),
      ];
      seatPlayersWithChips({ isFinished: true, players });
      expect(component.canShowCards()).toBe(true);

      settings().update({ autoMuck: true });
      expect(component.canShowCards()).toBe(false);
      expect(component.canToggleShown()).toBe(false);
    }));

    it('asks before folding when checking is free, and checks or folds as told', fakeAsync(() => {
      const act = spyOn(gameStore, 'playerAction');
      seatPlayersWithChips(checkIsFree);
      expect(component.canCheck()).toBe(true);

      at('fold-btn')!.click();
      fixture.detectChanges();
      expect(at('fold-confirm')!.textContent).toContain('Fold when you can check?');
      expect(act).not.toHaveBeenCalled();

      at('check-instead-btn')!.click();
      fixture.detectChanges();
      expect(act).toHaveBeenCalledWith(expect.objectContaining({ action: 'CHECK' }));
      expect(at('fold-confirm')).toBeNull();

      component.requestFold();
      fixture.detectChanges();
      at('confirm-fold-btn')!.click();
      expect(act).toHaveBeenLastCalledWith(expect.objectContaining({ action: 'FOLD' }));
    }));

    it('folds at once facing a bet, or with the box unticked', fakeAsync(() => {
      const act = spyOn(gameStore, 'playerAction');
      seatPlayersWithChips({ ...checkIsFree, currentBet: 40 });
      component.requestFold();
      expect(component.foldConfirmOpen()).toBe(false);
      expect(act).toHaveBeenCalledWith(expect.objectContaining({ action: 'FOLD' }));

      act.calls.reset();
      settings().update({ confirmFoldWhenCheck: false });
      seatPlayersWithChips(checkIsFree);
      component.requestFold();
      expect(component.foldConfirmOpen()).toBe(false);
      expect(act).toHaveBeenCalledWith(expect.objectContaining({ action: 'FOLD' }));
    }));

    it('posts the big blind at once on coming in, with Wait For BB unticked', fakeAsync(() => {
      component['currentTableId'] = 't1';
      const post = spyOn(TestBed.inject(TableService), 'postBlind').and.returnValue(of(new Game()));
      spyOn(component as never, 'applyOwnView');
      const waiting = () => [
        createMockPlayer({ id: 'p1', name: 'You', chips: 1000, waitingForBigBlind: true, sittingOut: true }),
        createMockPlayer({ id: 'p2', name: 'Rival', chips: 800 }),
      ];
      seatPlayersWithChips({ players: waiting() });
      expect(post).toHaveBeenCalledWith('t1', 'p1', true);

      // Once for each wait: the same wait does not post again.
      seatPlayersWithChips({ players: waiting() });
      expect(post).toHaveBeenCalledTimes(1);
    }));

    it('waits for the big blind with Wait For BB ticked', fakeAsync(() => {
      settings().update({ waitForBigBlind: true });
      component['currentTableId'] = 't1';
      const post = spyOn(TestBed.inject(TableService), 'postBlind').and.returnValue(of(new Game()));
      seatPlayersWithChips({
        players: [
          createMockPlayer({ id: 'p1', name: 'You', chips: 1000, waitingForBigBlind: true, sittingOut: true }),
          createMockPlayer({ id: 'p2', name: 'Rival', chips: 800 }),
        ],
      });
      expect(post).not.toHaveBeenCalled();
    }));

    it('offers nothing to throw with Allow Throwables unticked', fakeAsync(() => {
      const game = seatPlayersWithChips();
      expect(component.canThrowAt(game.players[1])).toBe(true);
      settings().update({ allowThrowables: false });
      expect(component.canThrowAt(game.players[1])).toBe(false);
    }));
  });

  describe('Seat options', () => {
    const at = (cy: string) => fixture.nativeElement.querySelector(`[data-cy="${cy}"]`) as HTMLElement | null;
    const myTurn = (overrides: Partial<Game> = {}): Partial<Game> => ({
      tableStatus: 'RUNNING', phase: 'FLOP', handNumber: 4, currentBet: 0, currentPlayerIndex: 0, bigBlind: 20,
      ...overrides,
    });

    it('opens from the tick at the right of the dock, with Sit out, Auto Straddle and Fold to Any Bet', fakeAsync(() => {
      seatPlayersWithChips();
      // The tick, cut out of a disc.
      expect(at('player-options-btn')!.innerHTML).toContain('1.7-1.7 2 2 4.8-4.8');
      expect(at('player-options-menu')).toBeNull();

      at('player-options-btn')!.click();
      fixture.detectChanges();
      const names = Array.from(at('player-options-menu')!.querySelectorAll('.option-label'), e => e.textContent!.trim());
      expect(names).toEqual(['Sit out', 'Auto Straddle', 'Fold to Any Bet']);
      expect((at('sit-out-checkbox') as HTMLInputElement).checked).toBe(false);
    }));

    it('sits out from its box', fakeAsync(() => {
      seatPlayersWithChips();
      component['currentTableId'] = 't1';
      const sitOut = spyOn(TestBed.inject(TableService), 'sitOut').and.returnValue(of(new Game()));
      spyOn(component as never, 'applyOwnView');
      component.togglePlayerMenu();
      fixture.detectChanges();

      at('sit-out-checkbox')!.click();
      expect(sitOut).toHaveBeenCalledWith('t1', 'p1', true);
    }));

    it('folds to a bet, and checks when checking is free, with Fold to Any Bet ticked', fakeAsync(() => {
      const act = spyOn(gameStore, 'playerAction');
      component.toggleFoldToAnyBet();
      expect(component.foldToAnyBet()).toBe(true);

      seatPlayersWithChips(myTurn({ currentBet: 40 }));
      expect(act).toHaveBeenLastCalledWith(expect.objectContaining({ action: 'FOLD' }));

      seatPlayersWithChips(myTurn({ currentPlayerIndex: 1, handNumber: 5 }));
      seatPlayersWithChips(myTurn({ handNumber: 5 }));
      expect(act).toHaveBeenLastCalledWith(expect.objectContaining({ action: 'CHECK' }));
      // No question first: the box said what to do.
      expect(component.foldConfirmOpen()).toBe(false);
    }));

    it('leaves the turn alone with Fold to Any Bet unticked', fakeAsync(() => {
      const act = spyOn(gameStore, 'playerAction');
      seatPlayersWithChips(myTurn({ currentBet: 40 }));
      expect(act).not.toHaveBeenCalled();
    }));

    it('takes every straddle offered with Auto Straddle ticked', fakeAsync(() => {
      component['currentTableId'] = 't1';
      const answer = spyOn(TestBed.inject(TableService), 'straddle').and.returnValue(of(new Game()));
      spyOn(component as never, 'applyOwnView');
      component.toggleAutoStraddle();

      seatPlayersWithChips(myTurn({
        phase: 'PRE_FLOP', currentBet: 20, straddleOpen: true, straddleAmount: 40, straddleSeconds: 5,
        players: [
          createMockPlayer({ id: 'p1', name: 'You', seatPosition: 0, cardCount: 2, hand: [] }),
          createMockPlayer({ id: 'p2', name: 'Rival', seatPosition: 1, cardCount: 2, betAmount: 20 }),
        ],
      }));
      expect(component.straddleChoice()).toBe(true);
      expect(answer).toHaveBeenCalledWith('t1', 'p1', true);
    }));

    it('gives way to the action buttons when the turn comes', fakeAsync(() => {
      seatPlayersWithChips(myTurn({ currentPlayerIndex: 1 }));
      component.togglePlayerMenu();
      fixture.detectChanges();
      expect(at('player-options-menu')).toBeTruthy();

      seatPlayersWithChips(myTurn());
      expect(component.playerMenuOpen()).toBe(false);
      expect(at('player-options-menu')).toBeNull();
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

    it('lights your cards for any share of the pot -- a split, one run of two -- and not when you won none', fakeAsync(() => {
      const lit = () => (Array.from(fixture.nativeElement.querySelectorAll('[data-cy="hero-card"]')) as HTMLElement[])
        .filter(card => card.classList.contains('is-highlighted') || !!card.querySelector('.is-highlighted')).length;
      const rival = { hand: JACKS, revealed: true };

      // Run twice, one run each: both took chips, so both are winners.
      deal({ isFinished: true, communityCards: BOARD, runCount: 2, winnerIds: ['p2', 'p1'] }, rival, { revealed: true });
      expect(component.isWinner(component.humanPlayer()!)).toBe(true);
      expect(lit()).toBe(2);

      deal({ isFinished: true, communityCards: BOARD, winnerIds: ['p2'] }, rival, { revealed: true });
      expect(lit()).toBe(0);
    }));

    it('run twice, keeps each first-run hand and names its second-run hand under it', fakeAsync(() => {
      const faceUp = { hand: JACKS, revealed: true, isAllIn: true };
      const flop = [card('SPADES', 'ACE'), card('DIAMONDS', 'SEVEN'), card('CLUBS', 'FOUR')];
      const firstRun = [...flop, card('HEARTS', 'TWO'), card('CLUBS', 'NINE')];
      const secondRun = [...flop, card('HEARTS', 'JACK'), card('DIAMONDS', 'JACK')];
      const runTwice = { runningOut: true, runCount: 2, runItSharedCards: 3, communityCards: firstRun };
      const drawnSecond = (id: string) =>
        fixture.nativeElement.querySelector(`[data-player-id="${id}"] [data-cy="hand-label-run2"]`)?.textContent.trim() ?? null;

      // The first run dealt: one box each, as always.
      deal({ ...runTwice, secondBoard: flop }, faceUp, { revealed: true, isAllIn: true });
      expect(drawn('p2')).toBe("Pair of J's");
      expect(drawnSecond('p2')).toBeNull();

      // The second run under way: the first run's box stays, the second's goes under it.
      deal({ ...runTwice, secondBoard: secondRun }, faceUp, { revealed: true, isAllIn: true });
      expect(labels()).toEqual({ p1: 'Three of a Kind A', p2: "Pair of J's" });
      expect(Object.fromEntries(component.secondRunHandLabels())).toEqual({ p1: "Full House A's and J's", p2: 'Four of a Kind J' });
      expect(drawn('p2')).toBe("Pair of J's");
      expect(drawnSecond('p2')).toBe('Four of a Kind J');
      expect(drawnSecond('p3')).toBeNull();

      // And both stay up once the hand is settled.
      deal({ ...runTwice, runningOut: false, isFinished: true, secondBoard: secondRun, winnerIds: ['p1', 'p2'] },
        faceUp, { revealed: true, isAllIn: true });
      expect(drawn('p1')).toBe('Three of a Kind A');
      expect(drawnSecond('p1')).toBe("Full House A's and J's");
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
