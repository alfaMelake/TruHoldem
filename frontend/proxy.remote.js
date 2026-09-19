/*
 * Dev-server proxy that points at the deployed Render backend, so the frontend
 * can be worked on without running Spring Boot and Postgres locally. This is
 * what `npm run dev` uses; `npm run dev:local` proxies to a local backend via
 * proxy.conf.js instead.
 *
 * The app keeps its relative '/api' paths, so nothing in the source changes.
 */
const target = 'https://truholdem-api.onrender.com';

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
    logLevel: 'debug'
  }
};
