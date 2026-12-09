#!/usr/bin/env node
/**
 * Instance Kumolys factice pour l'essai dans l'émulateur (CI) : répond à /api/v1/health,
 * simule une session ouverte (/auth/me) et délivre un jeton d'appareil, puis sert une page
 * qui montre si le pont Android (window.KumolysAndroid) est bien injecté.
 *
 *   node scripts/fake-server.mjs [port]   (3100 par défaut ; adb reverse tcp:3100 tcp:3100)
 */
import { createServer } from 'node:http';

const port = Number(process.argv[2] ?? 3100);
const json = (res, status, body) => {
  res.writeHead(status, { 'Content-Type': 'application/json' });
  res.end(JSON.stringify(body));
};
const page = `<!doctype html><html lang="fr"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<title>Kumolys</title><style>
body{margin:0;font-family:system-ui,sans-serif;background:linear-gradient(160deg,#1d4ed8,#0f172a);color:#fff;min-height:100vh}
h1{font-size:22px;margin:24px 20px 4px}p{margin:0 20px 16px;opacity:.8}
.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(76px,1fr));gap:18px;padding:12px 20px}
.app{text-align:center;font-size:12px}.app div{width:60px;height:60px;margin:0 auto 6px;border-radius:16px;background:#fff3;display:grid;place-items:center;font-size:28px}
#bridge{margin:16px 20px;padding:12px;border-radius:12px;background:#0006;font-size:14px}
</style></head><body><h1>Kumolys (serveur d'essai)</h1><p>Interface tactile simulée pour l'essai de l'APK.</p>
<div class="grid">${[
  ['📁', 'Fichiers'],
  ['✉️', 'Mail'],
  ['📅', 'Cal'],
  ['🎬', 'Substation'],
  ['📝', 'Markdown'],
  ['👥', 'Contacts'],
  ['⚙️', 'Réglages'],
  ['🖼️', 'Images'],
]
  .map(([i, n]) => `<div class="app"><div>${i}</div>${n}</div>`)
  .join('')}</div><div id="bridge">…</div>
<script>function show(){var b=window.KumolysAndroid;document.getElementById('bridge').textContent=
b?'Pont Android : app '+b.version:'Pont Android absent';}show();
window.addEventListener('kumolys:android-ready',show);setInterval(show,1000);</script></body></html>`;

let devices = 0;
createServer((req, res) => {
  const url = new URL(req.url, 'http://x');
  const p = url.pathname;
  console.log(req.method, req.url);
  if (p === '/api/v1/health') return json(res, 200, { status: 'ok', version: '1.1.0' });
  if (p === '/api/v1/auth/me') return json(res, 200, { user: { id: 1, username: 'essai' } });
  if (p === '/api/v1/me/devices/android' && req.method === 'POST')
    return json(res, 201, { id: ++devices, token: `kmd_${'essai'.padEnd(42, 'x')}${devices}` });
  if (p === '/api/v1/notifications')
    return json(res, 200, {
      items: [
        {
          id: 1,
          kind: 'mail',
          title: 'Nouveau message',
          body: 'Essai de notification depuis le serveur factice',
          link: 'mail:',
          createdAt: new Date().toISOString(),
        },
      ],
    });
  if (p.startsWith('/api/')) return json(res, 404, { error: 'not_found' });
  res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
  res.end(page);
}).listen(port, () => console.log(`Kumolys factice sur ${port}`));
