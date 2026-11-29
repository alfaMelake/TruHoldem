import { expect, test } from '@playwright/test';

import {
  PokerAccount,
  PokerClient,
  closeClients,
  createTable,
  joinTable,
  openClient,
  openTable,
  registerAccount,
} from './support/poker-client';

/** A table the lobby offers, left alone by the other specs. */
const LOBBY_TABLE = 'Gondar';

/**
 * The way a table actually fills: one player sits down and waits with the table open,
 * and a second arrives later. The first hand has to reach both of them -- including the
 * one who has been looking at an empty table all along.
 */
test.describe('a table starting with a player already waiting', () => {
  let accounts: PokerAccount[] = [];
  let clients: PokerClient[] = [];

  test.beforeAll(async ({ request }) => {
    accounts = [await registerAccount(request, 'first'), await registerAccount(request, 'second')];
  });

  test.afterEach(async () => {
    await closeClients(clients);
    clients = [];
  });

  test('deals the first hand to the player who was waiting', async ({ browser, request }) => {
    const [first, second] = accounts;
    const tableId = await createTable(request, first.token, `E2E start ${Date.now()}`, 6);

    await joinTable(request, first.token, tableId);
    const waiting = await openClient(browser, first);
    clients.push(waiting);
    await openTable(waiting, tableId);
    await expect(waiting.page.getByTestId('waiting-for-players-message')).toBeVisible({ timeout: 30_000 });

    // Long enough for the first player's page to settle into waiting for company.
    await waiting.page.waitForTimeout(3_000);

    await joinTable(request, second.token, tableId);
    const arriving = await openClient(browser, second);
    clients.push(arriving);
    await openTable(arriving, tableId);

    for (const client of clients) {
      await expect(
        client.page.getByTestId('hero-card'),
        `${client.username} should be dealt two cards`
      ).toHaveCount(2, { timeout: 30_000 });
    }
    await expect(waiting.page.getByTestId('waiting-for-players-message')).toHaveCount(0);
  });

  test('deals the first hand to a waiting player whose feed missed it', async ({ browser, request }) => {
    const [first, second] = accounts;
    const tableId = await createTable(request, first.token, `E2E missed ${Date.now()}`, 6);

    await joinTable(request, first.token, tableId);
    const waiting = await openClient(browser, first);
    clients.push(waiting);

    // The socket stays up but, once the player is waiting, delivers nothing about the
    // table: neither the second player sitting down nor the deal.
    let deaf = false;
    await waiting.page.routeWebSocket(/\/ws/, ws => {
      const server = ws.connectToServer();
      server.onMessage(message => {
        const aboutTheTable = typeof message === 'string' && message.startsWith('MESSAGE') && message.includes('/game/');
        if (!(deaf && aboutTheTable)) ws.send(message);
      });
    });
    await openTable(waiting, tableId);
    await expect(waiting.page.getByTestId('waiting-for-players-message')).toBeVisible({ timeout: 30_000 });
    deaf = true;

    await joinTable(request, second.token, tableId);
    const arriving = await openClient(browser, second);
    clients.push(arriving);
    await openTable(arriving, tableId);

    for (const client of clients) {
      await expect(
        client.page.getByTestId('hero-card'),
        `${client.username} should be dealt two cards`
      ).toHaveCount(2, { timeout: 30_000 });
    }
  });

  test('deals the first hand when both players sit down from the lobby', async ({ browser }) => {
    const [first, second] = accounts;
    // As a player does it: the buy-in on a lobby card, then buy in.
    const sit = async (client: PokerClient) => {
      await client.page.goto('/tables');
      await client.page.getByTestId('table-card').filter({ hasText: LOBBY_TABLE }).getByTestId('join-table-btn').click();
      await client.page.getByTestId('buyin-accept-btn').click();
      await expect(client.page.getByTestId('poker-table')).toBeVisible();
    };

    const waiting = await openClient(browser, first);
    clients.push(waiting);
    await sit(waiting);
    await expect(waiting.page.getByTestId('waiting-for-players-message')).toBeVisible({ timeout: 30_000 });
    await waiting.page.waitForTimeout(3_000);

    const arriving = await openClient(browser, second);
    clients.push(arriving);
    await sit(arriving);

    for (const client of clients) {
      await expect(
        client.page.getByTestId('hero-card'),
        `${client.username} should be dealt two cards`
      ).toHaveCount(2, { timeout: 30_000 });
    }
  });
});
