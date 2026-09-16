/*
 * Bakes the backend's address into the production Angular bundle.
 *
 * Angular resolves `environment.*` at build time, so a static host has no way to
 * hand the bundle a backend URL at runtime. On Render the frontend is a static
 * site on its own domain, which means the app can no longer reach the API with
 * the relative '/api' it uses behind the dev proxy and behind nginx -- '/api'
 * would resolve to the static site itself and return index.html.
 *
 * Run this before `ng build`. With API_BASE_URL unset it does nothing, so the
 * Docker/nginx same-origin setup keeps its relative paths.
 *
 *   API_BASE_URL=https://truholdem-api.onrender.com node scripts/set-api-url.js
 */
const fs = require('fs');
const path = require('path');

const apiBase = (process.env.API_BASE_URL || '').trim().replace(/\/+$/, '');

if (!apiBase) {
  console.log('[set-api-url] API_BASE_URL not set - leaving environment.prod.ts on relative paths.');
  process.exit(0);
}

if (!/^https?:\/\//.test(apiBase)) {
  console.error(`[set-api-url] API_BASE_URL must start with http:// or https:// (got "${apiBase}")`);
  process.exit(1);
}

// The STOMP client needs an absolute ws:// or wss:// URL; anything relative it
// resolves against the page's own origin, which is the static site.
const wsBase = apiBase.replace(/^http/, 'ws');

const replacements = {
  apiUrl: `${apiBase}/api`,
  wsUrl: `${wsBase}/api/ws`,
  googleOAuthUrl: `${apiBase}/api/auth/oauth2/authorize/google`,
  githubOAuthUrl: `${apiBase}/api/auth/oauth2/authorize/github`,
};

const target = path.join(__dirname, '..', 'src', 'environments', 'environment.prod.ts');
let source = fs.readFileSync(target, 'utf8');

for (const [key, value] of Object.entries(replacements)) {
  const pattern = new RegExp(`(\\b${key}\\s*:\\s*)'[^']*'`);
  if (!pattern.test(source)) {
    console.error(`[set-api-url] Could not find "${key}" in environment.prod.ts - refusing to build a bundle pointed at the wrong host.`);
    process.exit(1);
  }
  source = source.replace(pattern, `$1'${value}'`);
}

fs.writeFileSync(target, source);
console.log(`[set-api-url] environment.prod.ts now points at ${apiBase}`);
