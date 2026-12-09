'use strict';
translatePage();
const st = state();
const shared = st.shared || [];
let server = st.servers.find((s) => s.origin === st.current) || st.servers[0];
let folder = { space: 'home', path: '/' };
let conflict = 'rename';
const CONFLICTS = { rename: 'Garder les deux', replace: 'Remplacer', fail: 'Ne pas envoyer' };
$('#cancel').onclick = () => App.close();
$('#send').onclick = () => {
  $('#send').disabled = true;
  App.send(server.origin, folder.space, folder.path, conflict);
};

function render() {
  const m = $('#main');
  m.innerHTML = '';
  const total = shared.reduce((n, f) => n + Math.max(0, f.size), 0);
  const files = el('ul', { class: 'files' });
  for (const f of shared.slice(0, 6)) files.append(el('li', {}, el('span', {}, f.name), el('span', {}, formatBytes(f.size))));
  if (shared.length > 6) files.append(el('li', {}, el('span', {}, T('et {n} autres', { n: shared.length - 6 }))));
  m.append(el('div', { class: 'sec' }, shared.length === 1 ? T('1 fichier') : T('{n} fichiers', { n: shared.length }),
    total ? ' · ' + formatBytes(total) : ''), files);
  if (!shared.length) {
    m.append(el('div', { class: 'card' }, T('Rien à envoyer.')));
    return;
  }
  m.append(el('div', { class: 'lbl', style: 'margin:10px 0 6px 20px' }, T('Serveur')));
  const srv = row({ title: server.host, sub: server.user, right: st.servers.length > 1 ? chev() : null,
    onclick: () => st.servers.length > 1 && sheet(T('Serveur'), (box, close) => {
      for (const s of st.servers)
        box.append(row({ title: s.host, sub: s.user, right: s.origin === server.origin ? el('span', { class: 'ok' }, '✓') : null,
          onclick: () => { close(); server = s; folder = { space: 'home', path: '/' }; render(); } }));
    }) });
  srv.prepend(el('img', { class: 'mini', src: 'logo.svg', alt: '' }));
  m.append(el('div', { class: 'box' }, srv));
  m.append(el('div', { class: 'lbl', style: 'margin:14px 0 0 20px' }, T('Dossier')));
  if (!server.connected) {
    $('#send').disabled = true;
    m.append(el('div', { class: 'card' }, T('Ouvrez Kumolys et connectez-vous une première fois sur ce téléphone.'),
      el('button', { class: 'btn', type: 'button', style: 'margin-top:12px', onclick: () => App.openKumolys() }, T('Ouvrir Kumolys'))));
    return;
  }
  const picker = el('div');
  m.append(picker);
  FolderPicker(picker, server.origin, folder, (v) => {
    folder = v;
    $('#send').disabled = false;
  });
  m.append(row({ title: T('Si un fichier existe déjà'), sub: T(CONFLICTS[conflict]), right: chev(),
    onclick: () => sheet(T('Si un fichier existe déjà'), (box, close) => {
      for (const [k, label] of Object.entries(CONFLICTS))
        box.append(row({ title: T(label), right: k === conflict ? el('span', { class: 'ok' }, '✓') : null,
          onclick: () => { close(); conflict = k; render(); } }));
    }) }));
  m.append(el('div', { style: 'height:30px' }));
}
render();
