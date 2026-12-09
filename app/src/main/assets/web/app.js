/* Écrans de Kumolys pour Android : pont vers l'app, traductions, choix d'un dossier. */
'use strict';

const App = window.KumolysApp;
let seq = 0;
const waiting = new Map();
window.__cb = (id, error, value) => {
  const w = waiting.get(id);
  if (!w) return;
  waiting.delete(id);
  if (error) w.reject(Object.assign(new Error(error), { code: error }));
  else w.resolve(value);
};
/** Appel asynchrone du pont : App[name](id, ...args) puis window.__cb(id, erreur, valeur). */
function call(name, ...args) {
  return new Promise((resolve, reject) => {
    const id = 'c' + ++seq;
    waiting.set(id, { resolve, reject });
    App[name](id, ...args);
  });
}
function state() {
  return JSON.parse(App.state());
}

// ---- traductions (français par défaut)
const LANGS = ['en', 'de', 'es', 'it', 'pt', 'nl', 'pl', 'ru', 'hu', 'cs', 'ja', 'ko', 'zh-Hans', 'zh-Hant'];
function langIndex() {
  const l = (navigator.language || 'fr').toLowerCase();
  if (l.startsWith('zh')) return /tw|hk|mo|hant/.test(l) ? LANGS.indexOf('zh-Hant') : LANGS.indexOf('zh-Hans');
  return LANGS.indexOf(l.split('-')[0]);
}
const LI = langIndex();
function T(fr, vars) {
  const row = window.KUMOLYS_I18N && window.KUMOLYS_I18N[fr];
  let s = LI >= 0 && row && row[LI] ? row[LI] : fr;
  if (vars) for (const k of Object.keys(vars)) s = s.split('{' + k + '}').join(String(vars[k]));
  return s;
}
function translatePage() {
  document.documentElement.lang = LI >= 0 ? LANGS[LI] : 'fr';
  for (const el of document.querySelectorAll('[data-t]')) el.textContent = T(el.dataset.t);
  for (const el of document.querySelectorAll('[data-tp]')) el.placeholder = T(el.dataset.tp);
}

// ---- petits outils
const $ = (s) => document.querySelector(s);
function el(tag, attrs, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (k === 'class') e.className = v;
    else if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
    else if (v !== false && v != null) e.setAttribute(k, v === true ? '' : v);
  }
  for (const k of kids.flat()) if (k != null && k !== false) e.append(k.nodeType ? k : document.createTextNode(String(k)));
  return e;
}
function row({ title, sub, right, onclick, cls }) {
  return el('button', { class: 'row ' + (cls || ''), type: 'button', onclick },
    el('div', { class: 't' }, el('div', {}, title), sub ? el('div', { class: 's' }, sub) : null),
    right || null);
}
const chev = () => el('span', { class: 'chev' }, '›');
const sw = (on) => el('span', { class: 'sw' + (on ? ' on' : '') });
function formatBytes(n) {
  if (!(n >= 0)) return '';
  const u = ['o', 'Ko', 'Mo', 'Go', 'To'];
  let i = 0;
  while (n >= 1024 && i < u.length - 1) { n /= 1024; i++; }
  return (i ? n.toFixed(n < 10 ? 1 : 0).replace('.', ',') : n) + ' ' + T(u[i]);
}
function errorText(e) {
  switch (e && e.code) {
    case 'invalid': return T('Adresse invalide.');
    case 'dns': return T('Serveur introuvable.');
    case 'tls': return T('Connexion sécurisée impossible (certificat non reconnu).');
    case 'network': return T('Serveur injoignable.');
    case 'not_connected': return T('Ouvrez Kumolys et connectez-vous une première fois sur ce téléphone.');
    case 'http_404': case 'not_found': case 'not_kumolys': case 'error': return T('Ce n’est pas un serveur Kumolys.');
    default: return T('Erreur : {code}', { code: (e && e.code) || '?' });
  }
}
function sheet(title, build) {
  const bg = el('div', { class: 'sheet-bg', onclick: (ev) => { if (ev.target === bg) close(); } });
  const box = el('div', { class: 'sheet' }, el('div', { class: 'hd' }), title ? el('h3', {}, title) : null);
  bg.append(box);
  document.body.append(bg);
  const close = () => { bg.remove(); backStack.pop(); };
  backStack.push(close);
  build(box, close);
  return close;
}
/** Retour d'Android : ferme la feuille ouverte, sinon la page se ferme. */
const backStack = [];
window.kumolysBack = () => {
  const f = backStack[backStack.length - 1];
  if (!f) return false;
  f();
  return true;
};

// ---- choix d'un dossier de Kumolys (envoi des photos, Envoyer dans Kumolys)
const FOLDER_SVG = '<svg viewBox="0 0 24 24"><path d="M3 6a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z" fill="#fff"/></svg>';
function folderIcon() {
  const i = el('span', { class: 'ficon' });
  i.innerHTML = FOLDER_SVG;
  return i;
}
/**
 * Navigateur de dossiers dans `host` : emplacements (Personnel, favoris, groupes, serveur,
 * partagés), fil d'Ariane, sous-dossiers, nouveau dossier. onChange({space, path, label}).
 */
function FolderPicker(host, origin, start, onChange) {
  let spaces = [];
  let tab = 'home';
  let cur = { space: start.space || 'home', path: start.path || '/' };
  const spaceName = (id) => {
    const s = spaces.find((x) => x.id === id);
    if (!s) return id;
    return s.kind === 'home' ? T('Personnel') : s.name;
  };
  const label = () => [spaceName(cur.space), ...cur.path.split('/').filter(Boolean)].join(' › ');
  const changed = () => onChange({ space: cur.space, path: cur.path, label: label() });

  async function render() {
    host.innerHTML = '';
    const chips = el('div', { class: 'chips' });
    const kinds = [['home', T('Personnel')], ['fav', '★ ' + T('Favoris')], ['group', T('Dossiers de groupe')],
      ['external', T('Dossiers serveur')], ['share', T('Partagés avec moi')]];
    for (const [k, name] of kinds) {
      if (k !== 'home' && k !== 'fav' && !spaces.some((s) => s.kind === k && s.isDir)) continue;
      chips.append(el('button', { class: 'chip' + (tab === k ? ' on' : ''), type: 'button',
        onclick: () => { tab = k; if (k === 'home') cur = { space: 'home', path: '/' }; changed(); render(); } }, name));
    }
    host.append(chips);
    const box = el('div', { class: 'box' });
    host.append(box);
    if (tab === 'fav' || tab === 'group' || tab === 'external' || tab === 'share') {
      box.append(el('div', { class: 'row muted' }, el('span', { class: 'spin' })));
      let items;
      try {
        items = tab === 'fav'
          ? (await call('favorites', origin)).filter((e) => e.isDir).map((e) => ({ space: e.space, path: e.path, name: e.name }))
          : spaces.filter((s) => s.kind === tab && s.isDir).map((s) => ({ space: s.id, path: '/', name: s.name }));
      } catch (e) {
        box.innerHTML = '';
        box.append(el('div', { class: 'row err' }, errorText(e)));
        return;
      }
      box.innerHTML = '';
      if (!items.length) box.append(el('div', { class: 'row muted' }, T('Aucun dossier ici.')));
      for (const it of items) {
        const r = row({ title: it.name, sub: it.space === 'home' ? it.path : null, right: chev(),
          onclick: () => { tab = 'home'; cur = { space: it.space, path: it.path }; changed(); render(); } });
        r.prepend(folderIcon());
        box.append(r);
      }
      return;
    }
    // Fil d'Ariane
    const crumb = el('div', { class: 'crumb' });
    const parts = cur.path.split('/').filter(Boolean);
    crumb.append(el('button', { type: 'button', onclick: () => { cur.path = '/'; changed(); render(); } }, spaceName(cur.space)));
    parts.forEach((p, i) => {
      crumb.append(' › ', el('button', { type: 'button', onclick: () => { cur.path = '/' + parts.slice(0, i + 1).join('/'); changed(); render(); } }, p));
    });
    box.append(crumb);
    const list = el('div', {}, el('div', { class: 'row muted' }, el('span', { class: 'spin' })));
    box.append(list);
    box.append(row({ title: '＋ ' + T('Nouveau dossier'), cls: 'link', onclick: newFolder }));
    try {
      const entries = (await call('list', origin, cur.space, cur.path)).filter((e) => e.isDir);
      list.innerHTML = '';
      if (!entries.length) list.append(el('div', { class: 'row muted' }, T('Pas de sous-dossier.')));
      for (const e of entries) {
        const r = row({ title: e.name, right: chev(), onclick: () => { cur.path = e.path; changed(); render(); } });
        r.prepend(folderIcon());
        list.append(r);
      }
    } catch (e) {
      list.innerHTML = '';
      list.append(el('div', { class: 'row err' }, errorText(e)));
    }
  }

  function newFolder() {
    sheet(T('Nouveau dossier'), (box, close) => {
      const input = el('input', { class: 'fld', type: 'text', maxlength: 200 });
      const msg = el('div', { class: 'err', style: 'padding:8px 4px 0' });
      const ok = el('button', { class: 'btn', type: 'button', style: 'margin-top:14px', onclick: async () => {
        const name = input.value.trim().replace(/[\\/]/g, '');
        if (!name) return;
        const path = (cur.path === '/' ? '' : cur.path) + '/' + name;
        ok.disabled = true;
        try {
          await call('mkdir', origin, cur.space, path);
          close();
          cur.path = path;
          changed();
          render();
        } catch (e) {
          msg.textContent = errorText(e);
          ok.disabled = false;
        }
      } }, T('Créer'));
      box.append(el('div', { class: 'pad' }, input, msg, ok));
      setTimeout(() => input.focus(), 50);
    });
  }

  (async () => {
    host.append(el('div', { class: 'row muted' }, el('span', { class: 'spin' })));
    try {
      spaces = await call('spaces', origin);
    } catch (e) {
      host.innerHTML = '';
      host.append(el('div', { class: 'card err' }, errorText(e)));
      return;
    }
    changed();
    render();
  })();
  return { get: () => ({ ...cur, label: label() }) };
}
