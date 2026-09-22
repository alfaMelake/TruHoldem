/*
 * Dev-server proxy that points at the deployed Render backend, so the frontend
 * can be worked on without running Spring Boot and Postgres locally:
 *
 *   npm run dev:remote
 *
 * `npm run dev` uses proxy.conf.js and a local backend instead.
 *
 * The app keeps its relative '/api' paths, so nothing in the source changes.
 */
const target = 'https://truholdem-api.onrender.com';

/**
 * How long to wait for the API.
 *
 * The free Render instance sleeps after about fifteen minutes idle. Waking it
 * has been measured here at anything from 7 to over 90 seconds, so the ceiling
 * is well clear of the worst case -- at 90s a genuine cold start was still
 * being cut off and reported as a failure.
 */
const COLD_START_MS = 180_000;

/**
 * How often to poke the API so it never goes to sleep mid-session.
 *
 * Render idles a free instance out at roughly fifteen minutes. Pinging inside
 * that window means the cold start is paid once, at `ng serve`, instead of by
 * whichever request happens to come after a break.
 */
const KEEP_AWAKE_MS = 10 * 60_000;

/**
 * Wakes the API as soon as the dev server starts.
 *
 * The free instance sleeps after about fifteen minutes idle, and the request
 * that wakes it can take longer than a minute. Without this the first sign-in
 * of a session is the request that pays that cost, so the button sits spinning
 * with no indication that anything is happening. Warming it here moves the wait
 * to the build, which the developer is already waiting through.
 */
function ping(onDone) {
  require('https')
    .get(`${target}/api/actuator/health`, { timeout: COLD_START_MS }, (res) => {
      res.resume();
      onDone(null, res.statusCode);
    })
    .on('timeout', function () {
      this.destroy();
      onDone(new Error('timeout'));
    })
    .on('error', (e) => onDone(e));
}

function warmUp() {
  const started = Date.now();
  process.stdout.write(`\n  Waking ${target} …`);

  ping((err, status) => {
    const secs = ((Date.now() - started) / 1000).toFixed(1);
    if (err) {
      // A cold instance can refuse or reset the first connection while it is
      // still starting, so one failure is not a verdict.
      console.log(` ${err.code || err.message} after ${secs}s — retrying in the background.\n`);
      setTimeout(warmUp, 15_000).unref();
      return;
    }
    console.log(` awake (${status}, ${secs}s)\n`);
  });
}

warmUp();

// Keep it awake for as long as the dev server runs. unref'd so it never holds
// the process open on its own.
setInterval(() => ping(() => {}), KEEP_AWAKE_MS).unref();

function onError(err, req, res) {
  console.error(`\n  Proxy error talking to ${target}: ${err.code || err.message}\n`);

  if (res && !res.headersSent && res.writeHead) {
    res.writeHead(504, { 'Content-Type': 'application/json' });
    res.end(
      JSON.stringify({
        message:
          'Could not reach the deployed API. It may be waking from sleep — wait a moment and try again.',
      })
    );
  }
}

module.exports = {
  '/api': {
    target,
    secure: true,
    changeOrigin: true,
    // The STOMP endpoint is /api/ws, so this rule has to pass upgrades through.
    ws: true,
    // The deployed API's CORS_ORIGINS/WEBSOCKET_ORIGINS only list the Render
    // static site. Chrome still sends Origin: http://localhost:4200 on
    // same-origin POSTs and on the WebSocket handshake, which the backend would
    // reject, so the proxy rewrites it to an origin the backend accepts.
    headers: { Origin: 'https://truholdem-web.onrender.com' },
    // Only the outgoing request gets a deadline. `timeout` would also apply to
    // the incoming socket, which on this route is a long-lived STOMP
    // WebSocket -- that connection is idle by design between hands and must
    // not be torn down for it.
    proxyTimeout: COLD_START_MS,
    logLevel: 'debug',
    onError
  }
};
