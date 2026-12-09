#!/usr/bin/env node
/**
 * Clé de signature de l'APK Android (comme la clé des mises à jour, scripts/update-key.mjs) :
 * un keystore PKCS12 et ses mots de passe, gardés seulement en copie chiffrée.
 *
 *   node scripts/android-key.mjs generate <copie.json>   nouveau keystore → copie chiffrée
 *   node scripts/android-key.mjs restore <copie.json> <dossier>
 *        → <dossier>/kumolys-substation.jks et <dossier>/keystore.properties
 *
 * La phrase secrète est lue dans KUMOLYS_KEY_PASSPHRASE ou demandée au clavier. Copie chiffrée :
 * scrypt (N=2^17) + AES-256-GCM, au format JSON (secret GitHub KUMOLYS_ANDROID_KEY_BACKUP).
 */
import { execFileSync } from 'node:child_process';
import { createCipheriv, createDecipheriv, createHash, randomBytes, scryptSync } from 'node:crypto';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { createInterface } from 'node:readline/promises';

const [cmd, a, b] = process.argv.slice(2);
const SCRYPT = { N: 2 ** 17, r: 8, p: 1, maxmem: 256 * 1024 * 1024 };
const ALIAS = 'kumolys-substation';

async function passphrase() {
  if (process.env.KUMOLYS_KEY_PASSPHRASE) return process.env.KUMOLYS_KEY_PASSPHRASE;
  const rl = createInterface({ input: process.stdin, output: process.stderr });
  const p = await rl.question('Phrase secrète : ');
  rl.close();
  return p;
}

const sha256 = (buf) => createHash('sha256').update(buf).digest('hex');

if (cmd === 'generate' && a) {
  const pass = await passphrase();
  if (pass.length < 16) throw new Error('Phrase secrète trop courte (16 caractères minimum)');
  const dir = mkdtempSync(path.join(tmpdir(), 'kumolys-key-'));
  const jks = path.join(dir, 'k.jks');
  const storePassword = randomBytes(24).toString('base64url');
  try {
    execFileSync(
      'keytool',
      [
        '-genkeypair',
        '-noprompt',
        '-storetype',
        'PKCS12',
        '-keystore',
        jks,
        '-alias',
        ALIAS,
        '-keyalg',
        'RSA',
        '-keysize',
        '4096',
        '-validity',
        '10000',
        '-storepass',
        storePassword,
        '-keypass',
        storePassword,
        '-dname',
        'CN=Kumolys Substation, O=Kumolys',
      ],
      { stdio: ['ignore', 'ignore', 'inherit'] },
    );
    const store = readFileSync(jks);
    const cert = execFileSync('keytool', [
      '-exportcert',
      '-rfc',
      '-keystore',
      jks,
      '-alias',
      ALIAS,
      '-storepass',
      storePassword,
    ]);
    const der = Buffer.from(cert.toString().replace(/-----[^-]+-----|\s/g, ''), 'base64');
    const payload = JSON.stringify({
      alias: ALIAS,
      storePassword,
      keystore: store.toString('base64'),
    });
    const salt = randomBytes(16);
    const iv = randomBytes(12);
    const key = scryptSync(pass, salt, 32, SCRYPT);
    const c = createCipheriv('aes-256-gcm', key, iv);
    const data = Buffer.concat([c.update(payload, 'utf8'), c.final()]);
    const out = {
      format: 'kumolys-android-key-backup/1',
      certificateSha256: sha256(der),
      kdf: { name: 'scrypt', ...SCRYPT, salt: salt.toString('base64') },
      cipher: {
        name: 'aes-256-gcm',
        iv: iv.toString('base64'),
        tag: c.getAuthTag().toString('base64'),
      },
      data: data.toString('base64'),
    };
    writeFileSync(a, `${JSON.stringify(out, null, 2)}\n`, { mode: 0o600, flag: 'wx' });
    console.log(`Copie chiffrée écrite : ${a}`);
    console.log(`Empreinte SHA-256 du certificat : ${out.certificateSha256}`);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
} else if (cmd === 'restore' && a && b) {
  const box = JSON.parse(readFileSync(a, 'utf8'));
  const pass = await passphrase();
  const { N, r, p, maxmem } = box.kdf;
  const key = scryptSync(pass, Buffer.from(box.kdf.salt, 'base64'), 32, { N, r, p, maxmem });
  const d = createDecipheriv('aes-256-gcm', key, Buffer.from(box.cipher.iv, 'base64'));
  d.setAuthTag(Buffer.from(box.cipher.tag, 'base64'));
  const { alias, storePassword, keystore } = JSON.parse(
    Buffer.concat([d.update(Buffer.from(box.data, 'base64')), d.final()]).toString('utf8'),
  );
  const jks = path.resolve(b, 'kumolys-substation.jks');
  writeFileSync(jks, Buffer.from(keystore, 'base64'), { mode: 0o600 });
  writeFileSync(
    path.join(b, 'keystore.properties'),
    `storeFile=${jks}\nstorePassword=${storePassword}\nkeyAlias=${alias}\nkeyPassword=${storePassword}\n`,
    { mode: 0o600 },
  );
  console.log(`Keystore restauré : ${jks}`);
} else {
  console.error('Usage : android-key.mjs generate <copie.json> | restore <copie.json> <dossier>');
  process.exit(2);
}
