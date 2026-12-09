'use strict';
translatePage();
$('#back').onclick = () => App.close();

function monthExample() {
  const d = new Date();
  const m = d.toLocaleDateString(navigator.language || 'fr', { month: 'long' });
  return d.getFullYear() + ' › ' + String(d.getMonth() + 1).padStart(2, '0') + '-' + m.charAt(0).toUpperCase() + m.slice(1);
}
function save(patch) {
  App.setPhotos(JSON.stringify(patch));
  setTimeout(render, 150);
}
function serverOf(st) {
  const p = st.photos;
  const ok = st.servers.filter((s) => s.connected);
  return ok.find((s) => s.origin === p.server) || ok.find((s) => s.origin === st.current) || ok[0] || null;
}

async function enable(st) {
  const server = serverOf(st);
  if (!server) return;
  const allowed = st.mediaAllowed || (await call('askMedia'));
  if (!allowed) return render();
  save({ enabled: true, server: server.origin });
}

function chooseFolder(st, server) {
  let picked = { space: st.photos.space, path: st.photos.path };
  sheet(T('Dossier sur Kumolys'), (box, close) => {
    const host = el('div');
    box.append(host);
    FolderPicker(host, server.origin, picked, (v) => { picked = v; });
    box.append(el('div', { class: 'pad', style: 'margin-top:16px' }, el('button', { class: 'btn', type: 'button', onclick: () => {
      close();
      save({ space: picked.space, path: picked.path });
    } }, T('Choisir ce dossier'))));
  });
}

async function chooseBuckets(st) {
  const all = await call('buckets');
  const chosen = new Set(st.photos.buckets);
  sheet(T('Albums du téléphone'), (box, close) => {
    const list = el('div');
    const draw = () => {
      list.innerHTML = '';
      const allRow = row({ title: T('Tous les albums'), onclick: () => { chosen.clear(); draw(); } });
      allRow.prepend(el('span', { class: 'chk' + (chosen.size === 0 ? ' on' : '') }));
      list.append(allRow);
      for (const b of all) {
        const r = row({ title: b, onclick: () => { chosen.has(b) ? chosen.delete(b) : chosen.add(b); draw(); } });
        r.prepend(el('span', { class: 'chk' + (chosen.has(b) ? ' on' : '') }));
        list.append(r);
      }
    };
    draw();
    box.append(list, el('div', { class: 'pad', style: 'margin-top:16px' }, el('button', { class: 'btn', type: 'button', onclick: () => {
      close();
      save({ buckets: [...chosen] });
    } }, T('Valider'))));
  });
}

let statusTimer = 0;
async function render() {
  clearTimeout(statusTimer);
  const st = state();
  const p = st.photos;
  const m = $('#main');
  m.innerHTML = '';
  const server = serverOf(st);
  if (!server) {
    m.append(el('div', { class: 'card' }, T('Ouvrez Kumolys et connectez-vous une première fois sur ce téléphone.')));
    return;
  }
  const host = server.host + (server.user ? ' · ' + server.user : '');
  m.append(row({ title: el('b', {}, T('Envoyer mes photos et vidéos')), sub: T('Vers {host}', { host }), right: sw(p.enabled),
    onclick: () => (p.enabled ? save({ enabled: false }) : enable(st)) }));
  if (st.servers.filter((s) => s.connected).length > 1)
    m.append(row({ title: T('Serveur'), sub: server.host, right: chev(), onclick: () => sheet(T('Serveur'), (box, close) => {
      for (const s of st.servers.filter((x) => x.connected))
        box.append(row({ title: s.host, sub: s.user, right: s.origin === server.origin ? el('span', { class: 'ok' }, '✓') : null,
          onclick: () => { close(); save({ server: s.origin, space: 'home', path: '/Photos/Téléphone' }); } }));
    }) }));
  const where = (p.space === 'home' ? T('Personnel') : T('Dossier partagé')) + ' ' + p.path.split('/').filter(Boolean).map((x) => '› ' + x).join(' ');
  m.append(row({ title: T('Dossier sur Kumolys'), sub: where, right: chev(), onclick: () => chooseFolder(st, server) }));
  m.append(row({ title: T('Ranger par mois'), sub: monthExample(), right: sw(p.byMonth), onclick: () => save({ byMonth: !p.byMonth }) }));
  m.append(row({ title: T('Albums du téléphone'), sub: p.buckets.length ? p.buckets.join(', ') : T('Tous les albums'), right: chev(),
    onclick: () => (st.mediaAllowed ? chooseBuckets(st) : call('askMedia').then(render)) }));

  m.append(el('div', { class: 'sec' }, T('Quand envoyer')));
  m.append(row({ title: T('Seulement en Wi-Fi'), right: sw(p.wifi), onclick: () => save({ wifi: !p.wifi }) }));
  m.append(row({ title: T('Seulement en charge'), right: sw(p.charging), onclick: () => save({ charging: !p.charging }) }));
  if (p.enabled)
    m.append(row({ title: T('Photos d’avant l’activation'),
      sub: p.since === 0 ? T('Envoyées aussi') : T('Pas envoyées'), right: chev(),
      onclick: () => sheet(T('Photos d’avant l’activation'), (box, close) => {
        box.append(row({ title: T('Ne pas envoyer les anciennes photos'), right: p.since !== 0 ? el('span', { class: 'ok' }, '✓') : null,
          onclick: () => { close(); } }));
        box.append(row({ title: T('Envoyer aussi les anciennes photos'), sub: T('Peut prendre longtemps et beaucoup de données.'),
          right: p.since === 0 ? el('span', { class: 'ok' }, '✓') : null,
          onclick: () => { close(); save({ includeOld: true }); } }));
      }) }));

  if (!p.enabled) return;
  if (!st.mediaAllowed) {
    m.append(row({ title: T('Autoriser l’accès aux photos'), sub: T('Sans cet accès, rien ne peut être envoyé.'), cls: 'err',
      onclick: () => call('askMedia').then(render) }));
    return;
  }
  const card = el('div', { class: 'card' }, el('span', { class: 'spin' }));
  m.append(card);
  const refresh = async () => {
    let s;
    try { s = await call('photoStatus'); } catch (e) { return; }
    card.innerHTML = '';
    if (s.running && s.total > 0) {
      card.append(el('div', {}, T('Envoi en cours · {n} sur {total}', { n: Math.min(s.done + 1, s.total), total: s.total })),
        el('div', { class: 'bar' }, el('i', { style: 'width:' + Math.round((100 * s.done) / s.total) + '%' })));
    } else {
      card.append(el('div', {}, s.pending ? T('{n} en attente d’envoi', { n: s.pending }) : T('Tout est envoyé.')));
    }
    if (s.lastFull)
      card.append(el('div', { class: 'muted', style: 'margin-top:8px' }, T('Dernier envoi complet : {date}', {
        date: new Date(s.lastFull).toLocaleString(navigator.language || 'fr', { dateStyle: 'medium', timeStyle: 'short' }) })));
    if (!s.running && s.pending)
      card.append(el('button', { class: 'btn g', type: 'button', style: 'margin-top:12px', onclick: () => { App.photosNow(); setTimeout(refresh, 1500); } },
        T('Envoyer maintenant')));
    statusTimer = setTimeout(refresh, s.running ? 2000 : 10000);
  };
  refresh();
}
window.kumolysRefresh = render;
render();
