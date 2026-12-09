#!/usr/bin/env node
/**
 * Essai de l'APK de débogage dans l'émulateur (CI) : premier lancement, connexion à une
 * instance factice (scripts/fake-server.mjs, joignable par adb reverse sur 127.0.0.1:3100),
 * interface de l'instance avec le pont Android, puis réglages de l'app et envoi des photos.
 * Les WebView se pilotent par le protocole DevTools (Runtime.evaluate).
 *
 *   node scripts/android-smoke.mjs <dossier des captures> <nom de l'appareil>
 */
import { execFileSync } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';

const PKG = 'app.kumolys.cloud';
const SERVER = 'http://127.0.0.1:3100';
const out = process.argv[2] ?? 'captures';
const label = process.argv[3] ?? 'telephone';
mkdirSync(out, { recursive: true });
const adb = (...args) => execFileSync('adb', args, { encoding: 'utf8' }).trim();
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const shot = (name) => {
  writeFileSync(`${out}/${label}-${name}.png`, execFileSync('adb', ['exec-out', 'screencap', '-p']));
  console.log(`capture ${label}-${name}.png`);
};

adb('reverse', 'tcp:3100', 'tcp:3100');
adb('shell', 'pm', 'grant', PKG, 'android.permission.POST_NOTIFICATIONS');
adb('shell', 'am', 'start', '-W', '-n', `${PKG}/.MainActivity`);
await sleep(5000);
shot('1-bienvenue');

const pid = adb('shell', 'pidof', PKG);
adb('forward', 'tcp:9222', `localabstract:webview_devtools_remote_${pid}`);

/** Session DevTools sur la page dont l'adresse contient `part`. */
async function attach(part, tries = 20) {
  for (let t = 0; t < tries; t++) {
    const pages = await (await fetch('http://127.0.0.1:9222/json')).json();
    const page = pages.find((p) => p.type === 'page' && p.url.includes(part));
    if (page) {
      const ws = new WebSocket(page.webSocketDebuggerUrl);
      await new Promise((r, j) => {
        ws.onopen = r;
        ws.onerror = j;
      });
      let seq = 0;
      const pending = new Map();
      ws.onmessage = (ev) => {
        const msg = JSON.parse(ev.data);
        if (msg.id && pending.has(msg.id)) {
          pending.get(msg.id)(msg);
          pending.delete(msg.id);
        }
      };
      const run = async (expression) => {
        const id = ++seq;
        ws.send(JSON.stringify({ id, method: 'Runtime.evaluate', params: { expression, awaitPromise: true, returnByValue: true } }));
        const res = await new Promise((r) => pending.set(id, r));
        if (res.result?.exceptionDetails)
          throw new Error(`${expression}\n→ ${JSON.stringify(res.result.exceptionDetails)}`);
        return res.result?.result?.value;
      };
      return { run, close: () => ws.close() };
    }
    await sleep(1000);
  }
  throw new Error(`page introuvable : ${part}`);
}
async function until(page, expression, what, ms = 20000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    if (await page.run(expression)) return;
    await sleep(500);
  }
  throw new Error(`délai dépassé : ${what}`);
}

const welcome = await attach('welcome.html');
await welcome.run(`(() => { const a = document.querySelector('#addr'); a.value = ${JSON.stringify(SERVER)};
  a.dispatchEvent(new Event('input')); return true; })()`);
await until(welcome, `!document.querySelector('#go').disabled`, 'serveur reconnu');
shot('2-serveur-trouve');
await welcome.run(`document.querySelector('#go').click()`);
welcome.close();

const kumolys = await attach('127.0.0.1:3100');
await until(kumolys, `document.getElementById('bridge')?.textContent.startsWith('Pont Android : app')`, 'pont Android');
await sleep(1500);
shot('3-kumolys');
// Jeton d'appareil demandé après connexion (toutes les 10 s au plus).
await sleep(11000);
await kumolys.run(`window.KumolysAndroid.openSettings()`);
kumolys.close();

const settings = await attach('settings.html');
await sleep(2500);
shot('4-reglages');
const photos = await settings.run(`(() => { const b = [...document.querySelectorAll('[data-page="photos"], .row')]
  .find((e) => /photo/i.test(e.textContent)); if (b) { b.click(); return true; } return false; })()`);
settings.close();
if (photos) {
  await attach('photos.html');
  await sleep(2500);
  shot('5-photos');
}

adb('shell', 'input', 'keyevent', 'KEYCODE_BACK');
adb('shell', 'input', 'keyevent', 'KEYCODE_BACK');
await sleep(1500);
shot('6-retour');
adb('shell', 'cmd', 'statusbar', 'expand-notifications');
await sleep(1500);
shot('7-notifications');
adb('shell', 'cmd', 'statusbar', 'collapse');
console.log('Essai terminé');
process.exit(0);
