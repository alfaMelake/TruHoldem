const fs = require('fs');
const path = require('path');

function getBackendPort() {
  const portFilePath = path.join(__dirname, '..', '.backend-port');

  try {
    if (fs.existsSync(portFilePath)) {
      const port = fs.readFileSync(portFilePath, 'utf8').trim();
      console.log(`[Proxy] Backend port detected from file: ${port}`);
      return port;
    }
  } catch (e) {
    console.warn(`[Proxy] Could not read port file: ${e.message}`);
  }

  const envPort = process.env.BACKEND_PORT || '8080';
  console.log(`[Proxy] Using fallback port: ${envPort}`);
  return envPort;
}

const BACKEND_PORT = getBackendPort();

/**
 * Explains a proxy failure instead of letting it surface as a bare 504.
 *
 * With no backend on the target port every API call fails identically, and the
 * only thing the browser shows is "Error occurred while trying to proxy" with
 * an HTTP 504 -- which looks like a broken application rather than a backend
 * that was never started.
 */
function onError(err, req, res) {
  const refused = err.code === 'ECONNREFUSED';
  const lines = refused
    ? [
        '',
        `  No backend is listening on http://localhost:${BACKEND_PORT}.`,
        '',
        '  Start one with:     npm run dev        (from the repo root: backend + frontend)',
        '  Or use the deployed API instead:',
        '                      npm run dev:remote (frontend only, proxies to Render)',
        '',
      ]
    : ['', `  Proxy error talking to localhost:${BACKEND_PORT}: ${err.code || err.message}`, ''];

  console.error(lines.join('\n'));

  if (res && !res.headersSent && res.writeHead) {
    res.writeHead(504, { 'Content-Type': 'application/json' });
    res.end(
      JSON.stringify({
        message: refused
          ? `No backend on localhost:${BACKEND_PORT}. Run "npm run dev:remote" to use the deployed API, or start the local backend.`
          : `Proxy error: ${err.code || err.message}`,
      })
    );
  }
}

const target = `http://localhost:${BACKEND_PORT}`;

module.exports = {
  "/api": {
    target,
    "secure": false,
    "changeOrigin": true,
    // The STOMP endpoint is /api/ws, so this rule has to pass upgrades through.
    "ws": true,
    "logLevel": "debug",
    onError
  },
  "/ws": {
    target,
    "secure": false,
    "ws": true,
    "changeOrigin": true,
    "logLevel": "debug",
    onError
  }
};
