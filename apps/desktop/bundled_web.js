'use strict';

const fs = require('node:fs');
const path = require('node:path');

// Only the versioned static control document and its own UI files are local.
// API requests, downloads, OAuth, and the WebSocket remain on the configured
// HTTPS origin. No URL-controlled filesystem path or new trusted origin.
const ASSETS = Object.freeze({
  '/v1/mcp': ['index.html', 'text/html; charset=utf-8'],
  '/v1/mcp/': ['index.html', 'text/html; charset=utf-8'],
  '/v1/mcp/web/app.js': ['app.js', 'application/javascript; charset=utf-8'],
  '/v1/mcp/web/styles.css': ['styles.css', 'text/css; charset=utf-8'],
  '/v1/mcp/web/pyodide-worker.js': ['pyodide-worker.js', 'application/javascript; charset=utf-8'],
});
const configured = new WeakSet();

function bundledAsset(request, origin) {
  if (request.method !== 'GET') return null;
  let url;
  try { url = new URL(request.url); } catch { return null; }
  if (url.origin !== origin) return null;
  return Object.prototype.hasOwnProperty.call(ASSETS, url.pathname) ? ASSETS[url.pathname] : null;
}

function installBundledWeb(ses, { origin, root, version }) {
  if (configured.has(ses)) return;
  const files = new Map();
  for (const [filename] of Object.values(ASSETS)) {
    if (!files.has(filename)) files.set(filename, fs.readFileSync(path.join(root, filename)));
  }
  ses.protocol.handle('https', request => {
    const asset = bundledAsset(request, origin);
    if (!asset) return ses.fetch(request, { bypassCustomProtocolHandlers: true });
    const [filename, mime] = asset;
    return new Response(files.get(filename), {
      status: 200,
      headers: {
        'Content-Type': mime,
        'Cache-Control': 'no-store',
        'X-Content-Type-Options': 'nosniff',
        'Referrer-Policy': 'no-referrer',
        'X-AILinux-Bundled-UI': String(version),
      },
    });
  });
  configured.add(ses);
}

module.exports = { bundledAsset, installBundledWeb };
