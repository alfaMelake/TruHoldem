import { APIRequestContext, APIResponse, Browser, BrowserContext, Page, expect } from '@playwright/test';

/**
 * One real player: their own browser context, their own account, their own seat.
 *
 * Each client gets a separate {@link BrowserContext} rather than a separate tab, because
 * the JWT lives in localStorage and tabs of one context share it -- two tabs would be the
 * same player twice, which is exactly the bug these tests exist to catch.
 */
export interface PokerClient {
  username: string;
  token: string;
  context: BrowserContext;
  page: Page;
}

/** An account that exists on the server, before any browser is attached to it. */
export interface PokerAccount {
  username: string;
  phoneNumber: string;
  token: string;
  refreshToken: string;
}

const PASSWORD = 'E2ePassw0rd!';

/** Unique per run, so repeated runs never collide on an already-registered username. */
export function uniqueUsername(prefix: string): string {
  const stamp = Date.now().toString(36);
  const noise = Math.random().toString(36).slice(2, 7);
  return `${prefix}_${stamp}${noise}`.slice(0, 40);
}

/** An Ethiopian mobile number, as unlikely to have been used by an earlier run as the name. */
export function uniquePhoneNumber(): string {
  const digits = Math.floor(Math.random() * 1e8).toString().padStart(8, '0');
  return `+2519${digits}`;
}

/**
 * Sends a request, waiting out the auth endpoints' rate limiter.
 *
 * Registering several accounts back to back is exactly the burst that limiter exists to
 * stop, and turning it off for the tests would leave it untested. The server says how
 * long to wait, so this waits that long -- the same thing a real client should do.
 */
async function postWithBackoff(
  request: APIRequestContext,
  url: string,
  data: unknown,
  attempts = 6
): Promise<APIResponse> {
  let response = await request.post(url, { data });

  for (let attempt = 1; attempt < attempts && response.status() === 429; attempt += 1) {
    let waitSeconds = 3;
    try {
      const body = await response.json();
      waitSeconds = Number(body?.retryAfterSeconds) || waitSeconds;
    } catch {
      // A rate-limit response without a parseable body still means "wait".
    }

    await new Promise(resolve => setTimeout(resolve, (waitSeconds + 1) * 1000));
    response = await request.post(url, { data });
  }

  return response;
}

/**
 * Registers an account and returns it with a token.
 *
 * Done over the API rather than through the sign-up form: these tests are about what
 * happens at the table, and driving registration in the UI three times over would make
 * every failure look like a registration failure.
 */
export async function registerAccount(
  request: APIRequestContext,
  prefix: string
): Promise<PokerAccount> {
  const username = uniqueUsername(prefix);
  const phoneNumber = uniquePhoneNumber();

  const register = await postWithBackoff(request, '/api/auth/register', {
    phoneNumber,
    username,
    password: PASSWORD,
  });

  if (!register.ok() && register.status() !== 409) {
    throw new Error(
      `Registration failed for ${username}: ${register.status()} ${await register.text()}`
    );
  }

  const login = await postWithBackoff(request, '/api/auth/login', {
    phoneNumber,
    password: PASSWORD,
  });

  if (!login.ok()) {
    throw new Error(`Login failed for ${username}: ${login.status()} ${await login.text()}`);
  }

  const body = await login.json();
  return {
    username,
    phoneNumber,
    token: body.accessToken as string,
    refreshToken: body.refreshToken as string,
  };
}

/**
 * Opens a browser for an account, already signed in.
 *
 * The tokens are written into localStorage before the app boots, under the same keys
 * AuthService uses, so the page loads authenticated without driving the login form.
 *
 * The refresh token matters as much as the access token: AuthService starts a refresh
 * timer that fires immediately, and a refresh with no token fails and logs the session
 * straight back out to /login.
 */
export async function openClient(
  browser: Browser,
  account: PokerAccount
): Promise<PokerClient> {
  const context = await browser.newContext();
  await context.addInitScript(
    ({ accessToken, refreshToken, name }) => {
      localStorage.setItem('access_token', accessToken);
      localStorage.setItem('refresh_token', refreshToken);
      localStorage.setItem('user', JSON.stringify({ username: name }));
    },
    {
      accessToken: account.token,
      refreshToken: account.refreshToken,
      name: account.username,
    }
  );

  const page = await context.newPage();
  return { username: account.username, token: account.token, context, page };
}

/** Creates a table through the API and returns its id. */
export async function createTable(
  request: APIRequestContext,
  token: string,
  name: string,
  maxSeats: number
): Promise<string> {
  const response = await request.post('/api/v1/poker/tables', {
    headers: { Authorization: `Bearer ${token}` },
    data: { name, maxSeats, smallBlind: 10, bigBlind: 20 },
  });

  expect(response.ok(), `Creating table failed: ${await response.text()}`).toBeTruthy();
  const body = await response.json();
  return body.id as string;
}

/** Takes a seat at a table. The seat is labelled with the caller's own account name. */
export async function joinTable(
  request: APIRequestContext,
  token: string,
  tableId: string,
  startingChips = 2000
): Promise<void> {
  const response = await request.post(`/api/v1/poker/tables/${tableId}/join`, {
    headers: { Authorization: `Bearer ${token}` },
    data: { startingChips },
  });

  expect(response.ok(), `Joining table failed: ${await response.text()}`).toBeTruthy();
}

/** Opens a client's browser on a table it already has a seat at. */
export async function openTable(client: PokerClient, tableId: string): Promise<void> {
  await client.page.goto(`/game?tableId=${tableId}`);
  await expect(client.page.getByTestId('poker-table')).toBeVisible();
}

/** The seat belonging to this client, located by the name the server labelled it with. */
export function ownSeat(client: PokerClient) {
  return client.page.locator(`[data-player-name="${client.username}"]`);
}

/** Every seat at the table except this client's own. */
export function otherSeats(client: PokerClient) {
  return client.page.locator(`.seat:not([data-player-name="${client.username}"])`);
}

export async function closeClients(clients: PokerClient[]): Promise<void> {
  for (const client of clients) {
    await client.context.close();
  }
}
