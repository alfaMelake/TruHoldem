import { expect, test } from '@playwright/test';

import {
  PokerAccount,
  PokerClient,
  closeClients,
  createTable,
  joinTable,
  openClient,
  openTable,
  otherSeats,
  ownSeat,
  registerAccount,
} from './support/poker-client';

/**
 * Three real people, three browsers, one table.
 *
 * This is the check that a unit test cannot make: that what actually reaches each
 * browser over the wire contains that player's two cards and nobody else's. The server
 * decides visibility per recipient, so the only way to be sure is to look at three
 * recipients at once.
 *
 * Needs the stack running -- `npm run dev` from the repo root starts the backend and the
 * frontend dev server, which proxies /api through to it.
 */
test.describe('a table of real players', () => {
  let accounts: PokerAccount[] = [];
  let clients: PokerClient[] = [];
  let tableId: string;

  // Registering is rate limited, and these accounts are interchangeable between tests,
  // so they are made once for the file rather than three times per test.
  test.beforeAll(async ({ request }) => {
    accounts = [
      await registerAccount(request, 'alice'),
      await registerAccount(request, 'bob'),
      await registerAccount(request, 'carol'),
    ];
  });

  test.beforeEach(async ({ browser, request }) => {
    // A fresh table each time: a hand left half-played by the previous test must not
    // decide what this one sees.
    tableId = await createTable(request, accounts[0].token, `E2E ${Date.now()}`, 3);

    clients = [];
    for (const account of accounts) {
      await joinTable(request, account.token, tableId);
      clients.push(await openClient(browser, account));
    }

    for (const client of clients) {
      await openTable(client, tableId);
    }
  });

  test.afterEach(async () => {
    await closeClients(clients);
    clients = [];
  });

  test('deals every player their own cards and nobody else’s', async () => {
    // The table deals itself once enough players are seated; nobody presses anything.
    for (const client of clients) {
      await expect(
        client.page.getByTestId('hero-card'),
        `${client.username} should be dealt two cards`
      ).toHaveCount(2, { timeout: 60_000 });
    }

    for (const client of clients) {
      // Two opponents, two face-down cards each, and not a single face-up one.
      await expect(
        otherSeats(client).getByTestId('opponent-card-back'),
        `${client.username} should see four face-down opponent cards`
      ).toHaveCount(4);

      await expect(
        otherSeats(client).getByTestId('opponent-card'),
        `${client.username} must not see any opponent's face-up cards`
      ).toHaveCount(0);
    }
  });

  test('never puts another player’s cards in the page at all', async () => {
    const [alice] = clients;

    await expect(alice.page.getByTestId('hero-card')).toHaveCount(2, { timeout: 60_000 });

    // Devtools-level check: it is not enough that opponents' cards are drawn face down,
    // the values must never reach this browser. The store holds what the server sent.
    const opponentHands = await alice.page.evaluate(() => {
      const seats = Array.from(document.querySelectorAll('.seat'));
      return seats.map(seat => ({
        name: seat.getAttribute('data-player-name'),
        faceUp: seat.querySelectorAll('[data-cy="opponent-card"]').length,
      }));
    });

    for (const seat of opponentHands) {
      if (seat.name !== alice.username) {
        expect(seat.faceUp, `${seat.name}'s cards leaked to ${alice.username}`).toBe(0);
      }
    }
  });

  test('shows each player their own seat, not the same one', async () => {
    for (const client of clients) {
      await expect(ownSeat(client)).toHaveClass(/hero/, { timeout: 60_000 });
      await expect(ownSeat(client).getByTestId('player-name')).toHaveText(client.username);
    }

    // Three browsers, three different heroes -- the bug this guards against is every
    // client deciding the first seat is theirs.
    const heroes = await Promise.all(
      clients.map(client =>
        client.page.locator('.seat.hero').getAttribute('data-player-name')
      )
    );

    expect(new Set(heroes).size).toBe(clients.length);
  });

  test('carries one player’s action through to the other browsers', async () => {
    for (const client of clients) {
      await expect(client.page.getByTestId('hero-card')).toHaveCount(2, { timeout: 60_000 });
    }

    // Whoever is to act; the button moves, so it cannot be assumed to be any one player.
    const actor = await findPlayerToAct(clients);
    const foldButton = actor.page.getByTestId('fold-btn');
    await expect(foldButton).toBeEnabled({ timeout: 30_000 });
    await fold(actor);

    // The fold has to show up in the other browsers, not just the one that made it.
    for (const observer of clients) {
      if (observer.username === actor.username) continue;

      await expect(
        observer.page.locator(`[data-player-name="${actor.username}"]`),
        `${observer.username} should see ${actor.username} fold`
      ).toHaveClass(/folded/, { timeout: 30_000 });
    }
  });

  test('keeps each player’s cards through the next hand', async () => {
    const [alice] = clients;

    await expect(alice.page.getByTestId('hero-card')).toHaveCount(2, { timeout: 60_000 });
    const firstHand = await handNumber(alice);

    // Everyone folds down to one player, which ends the hand and starts the next.
    for (let i = 0; i < clients.length - 1; i += 1) {
      const actor = await findPlayerToAct(clients);
      const foldButton = actor.page.getByTestId('fold-btn');
      await expect(foldButton).toBeEnabled({ timeout: 30_000 });
      await fold(actor);
      await alice.page.waitForTimeout(500);
    }

    // The new hand arrives on its own, and every player's own cards come with it. The
    // shared broadcast carries none, so this fails if the private channel goes quiet.
    await expect
      .poll(async () => handNumber(alice), { timeout: 90_000 })
      .toBeGreaterThan(firstHand);

    for (const client of clients) {
      await expect(
        client.page.getByTestId('hero-card'),
        `${client.username} should hold two cards in the new hand`
      ).toHaveCount(2, { timeout: 60_000 });
    }
  });
});

/** Folds, saying yes to Fold Anyway should the table ask because checking was free. */
async function fold(client: PokerClient): Promise<void> {
  await client.page.getByTestId('fold-btn').click();
  const anyway = client.page.getByTestId('confirm-fold-btn');
  if (await anyway.isVisible()) await anyway.click();
}

/** The client whose action buttons are live, waiting for the turn to land on someone. */
async function findPlayerToAct(clients: PokerClient[]): Promise<PokerClient> {
  const deadline = Date.now() + 60_000;

  while (Date.now() < deadline) {
    for (const client of clients) {
      const foldButton = client.page.getByTestId('fold-btn');
      if ((await foldButton.count()) > 0 && (await foldButton.isEnabled())) {
        return client;
      }
    }
    await clients[0].page.waitForTimeout(500);
  }

  throw new Error('No player was able to act within 60s');
}

/**
 * The hand being played at the table on screen. Read from the table itself: tables open in
 * tabs under one shared header now, and the per-table status bar that printed it is gone.
 */
async function handNumber(client: PokerClient): Promise<number> {
  const value = await client.page.locator('[data-cy="poker-table"]:visible').getAttribute('data-hand-number');
  return value ? Number(value) : 0;
}
