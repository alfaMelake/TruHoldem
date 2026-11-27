/// <reference types="cypress" />

/**
 * Tournaments in the browser: the list, the lobby, the tournament's own table page, and the
 * administration pages.
 *
 * Signed in as a real account (registered against the running backend), so everything the
 * app loads around the tournament works; the tournament and admin endpoints themselves are
 * answered here, with data shaped exactly like the server's, so each test sets up the state
 * it is about. Run against a stack with a backend, e.g.
 *   npx cypress run --spec cypress/e2e/tournament.cy.ts --config baseUrl=http://localhost:4200
 */
describe('Tournaments', () => {
  const PASSWORD = 'Cypress-Pass1!';
  let session: { access: string; refresh: string; username: string };

  const level = (n: number, sb: number, bb: number, ante = 0) => ({ level: n, smallBlind: sb, bigBlind: bb, ante });

  const standing = (rank: number, name: string, chips: number, extra: Record<string, unknown> = {}) => ({
    rank, entryId: `entry-${rank}`, playerId: `player-${rank}`, playerName: name, entryNumber: 1, chips,
    status: 'PLAYING', finishPosition: null, prizeWon: 0, rebuysUsed: 0, addOnsUsed: 0, tableId: 'table-2', tableNumber: 2,
    ...extra,
  });

  const summary = (id: string, name: string, status: string, extra: Record<string, unknown> = {}) => ({
    id, name, type: 'FREEZEOUT', status, registeredPlayers: 4, playersRemaining: 4, maxPlayers: 9, buyIn: 100,
    startingChips: 3000, prizePool: 400, currentLevel: 1, smallBlind: 25, bigBlind: 50, levelDurationMinutes: 15,
    lateRegistrationOpen: false, createdByName: 'organiser', scheduledStartTime: null, registrationOpensAt: null,
    createdAt: '2026-11-01T10:00:00Z', startTime: null, ...extra,
  });

  const detail = (id: string, status: string, extra: Record<string, unknown> = {}) => ({
    id, name: id === 't-run' ? 'Friday Freezeout' : 'Sunday Cup', description: null, type: 'FREEZEOUT', status,
    stateVersion: 7, createdByUserId: 'organiser-id', createdByName: 'organiser',
    registeredPlayers: 5, uniquePlayers: 5, playersRemaining: 5, minPlayers: 2, maxPlayers: 9, seatsPerTable: 9,
    currentLevel: 3, currentBlinds: level(3, 100, 200, 200), nextBlinds: level(4, 150, 300, 300),
    secondsToNextLevel: 540, levelDurationMinutes: 15,
    blindLevels: [level(1, 25, 50), level(2, 50, 100, 100), level(3, 100, 200, 200), level(4, 150, 300, 300)],
    breakEveryLevels: 0, breakDurationMinutes: 5, secondsLeftInBreak: 0, onBreak: false, handForHand: false,
    finalTablePending: false, scheduledStartTime: null, registrationOpensAt: null, registrationOpen: status === 'REGISTERING',
    lateRegistrationLevels: 0, lateRegistrationOpen: false, startingChips: 3000, averageStack: 3000,
    chipLeaderStack: 4200, chipLeaderName: 'Alem', buyIn: 100, prizePool: 500, payoutsFinal: status !== 'REGISTERING',
    payoutStructure: [65, 35], payouts: [{ position: 1, percentage: 65, amount: 325 }, { position: 2, percentage: 35, amount: 175 }],
    paidPositions: 2, rebuyAmount: 0, rebuyDeadlineLevel: 0, maxRebuys: 0, rebuyPeriodOpen: false, addOnAmount: 0,
    addOnChips: 0, addOnWindowOpen: false, maxReentries: 0, totalRebuys: 0, totalAddOns: 0, waitlistEnabled: false,
    waitlistCount: 0, timeBankSeconds: 30, tableCount: status === 'REGISTERING' ? 0 : 1,
    tables: status === 'REGISTERING' ? [] : [{ id: 'table-2', gameId: 'game-1', tableNumber: 2, playerCount: 5, isFinalTable: true, playerIds: [] }],
    players: [standing(1, 'Alem', 4200), standing(2, 'You', 3000, { playerId: 'me-id' }), standing(3, 'Biruk', 2800),
      standing(4, 'Chaltu', 2500), standing(5, 'Dawit', 2500)],
    createdAt: '2026-11-01T10:00:00Z', startTime: null, endTime: null, duration: null,
    ...extra,
  });

  const me = (extra: Record<string, unknown> = {}) => ({
    registered: false, organiser: false, canControl: false, admin: false, playerId: 'me-id', entryId: null, entryNumber: 0,
    status: null, chips: 0, pendingChips: 0, tableId: null, tableNumber: null, gameId: null, canRebuy: false, rebuysUsed: 0,
    canAddOn: false, awaitingRebuy: false, rebuySecondsLeft: 0, canReenter: false, reentriesLeft: 0, finishPosition: null,
    prizeWon: 0, timeBankSeconds: 30, canRegister: true, canUnregister: false, waitlisted: false, waitlistPosition: 0,
    canJoinWaitlist: false, ...extra,
  });

  const seat = (seatPosition: number, id: string, name: string, chips: number, extra: Record<string, unknown> = {}) => ({
    id, name, hand: [], cardCount: 2, revealed: false, chips, betAmount: 0, totalBetInRound: 0, folded: false,
    sittingOut: false, leaving: false, isAllIn: false, hasActed: false, seatPosition, shownCards: 0, away: false,
    refillSecondsRemaining: null, pendingTopUp: 0, avatarUrl: null, canRaise: true, waitingForBigBlind: false,
    postBlindNow: false, missedSmallBlind: false, missedBigBlind: false, timeBankSeconds: 30, usingTimeBank: false,
    ...extra,
  });

  /** A nine-seat final table, five players, the button dead on the empty seat 4. */
  const finalTable = {
    id: 'game-1', name: 'Friday Freezeout · Table 2', maxSeats: 9, tableStatus: 'RUNNING', openSeats: 4, joinable: false,
    players: [
      seat(0, 'p-alem', 'Alem', 4000, { betAmount: 200, totalBetInRound: 200 }),
      seat(2, 'p-me', 'You', 2900, { betAmount: 100, totalBetInRound: 100, hand: [{ suit: 'HEARTS', value: 'ACE' }, { suit: 'SPADES', value: 'KING' }] }),
      seat(5, 'p-biruk', 'Biruk', 2800, { usingTimeBank: true, timeBankSeconds: 25 }),
      seat(6, 'p-chaltu', 'Chaltu', 2500),
      seat(8, 'p-dawit', 'Dawit', 2500),
    ],
    viewerPlayerId: 'p-me', communityCards: [], currentPot: 500, phase: 'PRE_FLOP', currentPlayerIndex: 2, currentBet: 200,
    smallBlind: 100, bigBlind: 200, dealerPosition: 4, winnerName: null, winningHandDescription: null, winningAmount: 0,
    winnerIds: [], isFinished: false, handNumber: 31, lastRaiseAmount: 200, minRaiseAmount: 200, turnSeconds: 40,
    turnSecondsRemaining: 22, tournamentId: 't-run', ante: 200, rabbitCards: [], runningOut: false, straddleOpen: false,
    straddleAmount: 0, straddleSeconds: 0, actionSequence: 12, minRaiseTo: 400, pots: [], buttonSeat: 4, deadButton: true,
  };

  before(() => {
    const stamp = Date.now().toString(36).slice(-6);
    const phoneNumber = '+2519' + String(Math.floor(Math.random() * 1e8)).padStart(8, '0');
    const username = `cy_${stamp}`;
    cy.request('POST', '/api/auth/register', { phoneNumber, username, password: PASSWORD });
    cy.request('POST', '/api/auth/login', { phoneNumber, password: PASSWORD }).then(response => {
      session = { access: response.body.accessToken, refresh: response.body.refreshToken, username };
    });
  });

  /**
   * Opens a page signed in. `admin` only changes what this client believes -- the stored
   * account, and the roles its sign-in renewal and profile read back -- never the server,
   * whose admin API these tests answer themselves.
   */
  const visit = (path: string, admin = false) => {
    if (admin) {
      // The app renews its sign-in as it starts, and takes the roles from the answer.
      cy.intercept('POST', /\/api\/auth\/refresh$/, {
        body: { accessToken: session.access, refreshToken: session.refresh, tokenType: 'Bearer', expiresIn: 3600,
          username: session.username, roles: ['USER', 'ADMIN'] },
      });
      cy.intercept('GET', /\/api\/v1\/users\/profile$/, {
        body: { id: 'admin-id', username: session.username, firstName: '', lastName: '', roles: ['USER', 'ADMIN'],
          totalGamesPlayed: 0, totalWinnings: 0 },
      });
    }
    return cy.visit(path, {
    onBeforeLoad(win) {
      win.localStorage.setItem('access_token', session.access);
      win.localStorage.setItem('refresh_token', session.refresh);
      win.localStorage.setItem('user', JSON.stringify({
        id: '', username: session.username, firstName: '', lastName: '',
        roles: admin ? ['USER', 'ADMIN'] : ['USER'], totalGamesPlayed: 0, totalWinnings: 0,
      }));
    },
  });
  };

  const answer = (id: string, d: object, m: object) => {
    cy.intercept('GET', new RegExp(`/api/v1/tournaments/${id}$`), { body: d }).as(`detail-${id}`);
    cy.intercept('GET', new RegExp(`/api/v1/tournaments/${id}/me$`), { body: m }).as(`me-${id}`);
  };

  beforeEach(() => {
    cy.intercept('GET', /\/api\/v1\/tournaments\?status=all/, {
      body: [summary('t-reg', 'Sunday Cup', 'REGISTERING'), summary('t-run', 'Friday Freezeout', 'RUNNING')],
    }).as('list');
  });

  describe('the list', () => {
    it('shows open and running tournaments, each a way into its lobby', () => {
      visit('/tournaments');
      cy.wait('@list');
      cy.get('[data-cy="tournament-list"]').should('be.visible');
      cy.get('[data-cy="open-tournaments-section"]').should('contain.text', 'Sunday Cup');
      cy.get('[data-cy="running-tournaments-section"]').should('contain.text', 'Friday Freezeout');
    });
  });

  describe('the lobby', () => {
    it('gives the organiser the edit, start and cancel controls before the start, with nine seats a table at most', () => {
      answer('t-reg', detail('t-reg', 'REGISTERING'), me({ organiser: true, canControl: true }));
      visit('/tournaments/t-reg');
      cy.get('[data-cy="tournament-name"]').should('contain.text', 'Sunday Cup');
      cy.get('[data-cy="payouts-provisional"]').should('be.visible');
      cy.get('[data-cy="blind-structure"]').should('contain.text', 'BB ante');
      cy.get('[data-cy="start-btn"]').should('be.visible');
      cy.get('[data-cy="pause-btn"]').should('not.exist');

      cy.get('[data-cy="edit-btn"]').click();
      cy.get('[data-cy="create-tournament"]').should('contain.text', 'Edit tournament');
      cy.get('[data-cy="seats-select"] option').then(options => {
        const labels = [...options].map(o => o.textContent!.trim());
        expect(labels).to.include('9 (full ring)');
        expect(labels.some(l => l.startsWith('10'))).to.equal(false);
      });

      cy.intercept('PUT', /\/api\/v1\/tournaments\/t-reg$/, req => {
        expect(req.body.name).to.equal('Sunday Cup, renamed');
        expect(req.body.seatsPerTable).to.be.at.most(9);
        req.reply(detail('t-reg', 'REGISTERING', { name: 'Sunday Cup, renamed' }));
      }).as('edit');
      cy.get('[data-cy="name-input"]').clear().type('Sunday Cup, renamed');
      cy.get('[data-cy="create-submit"]').click();
      cy.wait('@edit');
    });

    it('leaves a running tournament to the administrators: no pause for its organiser', () => {
      answer('t-run', detail('t-run', 'RUNNING'), me({ organiser: true, canControl: false, registered: true, status: 'PLAYING',
        chips: 3000, gameId: 'game-1', tableId: 'table-2', tableNumber: 2 }));
      visit('/tournaments/t-run');
      cy.get('[data-cy="go-to-table-btn"]').should('be.visible');
      cy.get('[data-cy="pause-btn"]').should('not.exist');
      cy.get('[data-cy="cancel-btn"]').should('not.exist');
      cy.get('[data-cy="payouts-final"]').should('be.visible');
    });
  });

  describe('the tournament table page', () => {
    beforeEach(() => {
      answer('t-run', detail('t-run', 'FINAL_TABLE'), me({ registered: true, status: 'PLAYING', chips: 2900,
        tableId: 'table-2', tableNumber: 2, gameId: 'game-1', playerId: 'me-id' }));
      cy.intercept('GET', /\/api\/v1\/poker\/tables\/game-1$/, { body: finalTable }).as('table');
      cy.intercept('POST', /\/api\/v1\/poker\/tables\/game-1\/.*/, { statusCode: 204 });
      cy.intercept('GET', /\/api\/v1\/poker\/tables\/game-1\/.+/, { body: [] });
    });

    it('is its own page: the clock, the field, the payouts and a big blind ante, round the table', () => {
      visit('/tournaments/t-run/play');
      cy.wait('@table');
      cy.get('[data-cy="tournament-table"]').should('be.visible');
      cy.get('[data-cy="blind-timer"]').should('contain.text', 'BB ante');
      cy.get('[data-cy="players-left"]').should('contain.text', '5/5');
      cy.get('[data-cy="my-stack"]').should('contain.text', '2,900');
      cy.get('[data-cy="panel-payouts"]').should('contain.text', '325');
      cy.get('[data-cy="tournament-table-name"]').should('contain.text', 'Table 2');
      cy.get('[data-cy="tournament-table-stakes"]').should('contain.text', 'BB ante 200');
    });

    it('draws the dead button on its empty seat, and a seat on its time bank', () => {
      visit('/tournaments/t-run/play');
      cy.wait('@table');
      cy.get('[data-cy="empty-seat-4"] [data-cy="dead-button"]').should('exist');
      cy.get('[data-cy="dead-button-chip"]').should('be.visible');
      cy.get('[data-player-name="Biruk"] [data-cy="time-bank-badge"]').should('exist');
      cy.get('[data-cy="my-time-bank"]').should('contain.text', '30s');
      // Nobody takes a seat or buys in at a tournament table.
      cy.get('[data-cy="take-seat-btn"]').should('not.exist');
      cy.get('[data-cy="join-table-btn"]').should('not.exist');
    });

    it('sends a tournament table opened in the cash room to the tournament page', () => {
      // The cash room reopens, on a fresh page, only the tables the player is seated at.
      cy.intercept('GET', /\/api\/v1\/poker\/tables\/mine$/, {
        body: [{ id: 'game-1', name: 'Friday Freezeout · Table 2', status: 'RUNNING', tournamentId: 't-run', smallBlind: 100,
          bigBlind: 200, ante: 200, seatedPlayers: 5, maxSeats: 9, seatPosition: 2, chips: 2900 }],
      });
      visit('/game?tableId=game-1');
      cy.location('pathname', { timeout: 20000 }).should('eq', '/tournaments/t-run/play');
      cy.get('[data-cy="tournament-table"]').should('be.visible');
    });

    it('puts the standings and payouts in a panel on a phone', () => {
      cy.viewport('iphone-x');
      visit('/tournaments/t-run/play');
      cy.wait('@table');
      cy.get('[data-cy="standings-btn"]').click();
      cy.get('[data-cy="standings-panel"]').should('have.class', 'is-open')
        .and('contain.text', 'Payouts').and('contain.text', 'Alem');
    });
  });

  describe('administration', () => {
    const adminDetail = {
      tournament: detail('t-run', 'RUNNING'),
      entries: [{ entryId: 'e-1', playerId: 'player-1', playerName: 'Alem', entryNumber: 1, status: 'PLAYING', chips: 4200,
        pendingChips: 0, tableNumber: 2, finishPosition: null, prizeWon: 0, prizeWithheld: 0, rebuysUsed: 0, addOnsUsed: 0,
        timeBankSeconds: 30, bustedAt: null, disqualifiedReason: null, registeredAt: '2026-11-01T10:00:00Z' }],
      waitlist: [],
      tables: [],
      integrity: { chipsExpected: 15000, chipsAccountedFor: 15000, prizePool: 500, prizesAwarded: 0, fieldFinal: true,
        duplicatePlaces: [], missingPlaces: [], ok: true },
      events: [{ sequence: 7, type: 'BLIND_LEVEL_INCREASED', data: '{"level":3}', createdAt: '2026-11-01T10:45:00Z' }],
      audit: [],
    };

    it('keeps a player who is not an administrator out', () => {
      visit('/admin/tournaments');
      cy.location('pathname').should('eq', '/');
    });

    it('lists the tournaments by state, and pauses one only with a confirmation, sending the reason', () => {
      cy.intercept('GET', /\/api\/v1\/admin\/tournaments$/, {
        body: { counts: { RUNNING: 1, REGISTERING: 1 }, scheduled: [summary('t-reg', 'Sunday Cup', 'REGISTERING')],
          inProgress: [summary('t-run', 'Friday Freezeout', 'RUNNING')], completed: [], cancelled: [] },
      }).as('overview');
      cy.intercept('GET', /\/api\/v1\/admin\/tournaments\/t-run$/, { body: adminDetail }).as('adminDetail');

      visit('/admin/tournaments', true);
      cy.wait('@overview');
      cy.get('[data-cy="count-RUNNING"]').should('contain.text', '1');
      cy.get('[data-cy="admin-section-in-progress"] [data-cy="admin-tournament-row"]').first().click();
      cy.wait('@adminDetail');
      cy.get('[data-cy="admin-integrity"]').should('contain.text', 'OK');

      cy.intercept('POST', /\/api\/v1\/admin\/tournaments\/t-run\/pause$/, req => {
        expect(req.body).to.deep.equal({ reason: 'Server maintenance' });
        req.reply({ statusCode: 204 });
      }).as('pause');
      cy.get('[data-cy="admin-pause"]').click();
      cy.get('[data-cy="admin-confirm"]').should('be.visible');
      cy.get('[data-cy="admin-confirm-reason"]').type('Server maintenance');
      cy.get('[data-cy="admin-confirm-btn"]').click();
      cy.wait('@pause');
      cy.get('[data-cy="admin-notice"]').should('contain.text', 'Paused');
    });

    it('will not disqualify anybody without a reason', () => {
      cy.intercept('GET', /\/api\/v1\/admin\/tournaments\/t-run$/, { body: adminDetail }).as('adminDetail');
      visit('/admin/tournaments/t-run', true);
      cy.wait('@adminDetail');
      cy.get('[data-cy="admin-tab-entries"]').click();
      cy.get('[data-cy="admin-entry-Alem"] [data-cy="admin-disqualify"]').click();
      cy.get('[data-cy="admin-confirm-btn"]').should('be.disabled');
      cy.get('[data-cy="admin-confirm"]').contains('button', 'Back').click();
      cy.get('[data-cy="admin-confirm"]').should('not.exist');
    });
  });
});
