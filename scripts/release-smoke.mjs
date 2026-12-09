#!/usr/bin/env node
/**
 * Essai de l'APK signée (minifiée par R8) : elle démarre, affiche l'écran de bienvenue et ne
 * plante pas, y compris à l'ouverture des réglages par un lien kumolys://connect.
 *
 *   node scripts/release-smoke.mjs <dossier des captures> <nom de l'appareil>
 */
import { execFileSync } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';

const PKG = 'app.kumolys.cloud';
const out = process.argv[2] ?? 'captures';
const label = process.argv[3] ?? 'telephone';
mkdirSync(out, { recursive: true });
const adb = (...args) => execFileSync('adb', args, { encoding: 'utf8' }).trim();
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const shot = (name) =>
  writeFileSync(`${out}/${label}-${name}.png`, execFileSync('adb', ['exec-out', 'screencap', '-p']));

function check(step) {
  const crash = adb('logcat', '-d', '-s', 'AndroidRuntime:E');
  if (/FATAL EXCEPTION/.test(crash)) {
    console.error(crash);
    throw new Error(`APK signée : plantage (${step})`);
  }
  let pid = '';
  try {
    pid = adb('shell', 'pidof', PKG);
  } catch {
    // processus absent
  }
  if (!pid) throw new Error(`APK signée : l'app ne tourne plus (${step})`);
  console.log(`APK signée OK : ${step}`);
}

adb('shell', 'am', 'start', '-W', '-n', `${PKG}/.MainActivity`);
await sleep(5000);
shot('8-signee-bienvenue');
check('démarrage');
adb('shell', 'am', 'start', '-W', '-a', 'android.intent.action.VIEW', '-d', 'kumolys://connect?server=km.exemple.fr');
await sleep(4000);
shot('9-signee-lien');
check('lien kumolys://connect');
process.exit(0);
