'use strict';
translatePage();
$('#back').onclick = () => App.close();

function serverRow(s, st) {
  const sub = [s.user, s.origin === st.current ? T('utilisé') : null,
    s.connected ? null : T('pas encore connecté')].filter(Boolean).join(' · ');
  const r = row({ title: s.host, sub, right: s.origin === st.current ? el('span', { class: 'ok' }, '✓') : chev(),
    onclick: () => serverActions(s, st) });
  r.prepend(el('img', { class: 'mini', src: 'logo.svg', alt: '' }));
  return r;
}

function serverActions(s, st) {
  sheet(s.host, (box, close) => {
    if (s.origin !== st.current)
      box.append(row({ title: T('Utiliser ce serveur'), onclick: () => { close(); App.use(s.origin); } }));
    else box.append(row({ title: T('Ouvrir Kumolys'), onclick: () => { close(); App.openKumolys(); } }));
    box.append(row({ title: T('Se déconnecter et retirer ce serveur'), cls: 'danger', onclick: () => {
      close();
      sheet(T('Retirer {host} ?', { host: s.host }), (b2, close2) => {
        b2.append(el('p', { class: 'pad muted', style: 'margin-bottom:14px' },
          T('Cet appareil est déconnecté de ce serveur : plus de notifications ni d’envois. Vos fichiers restent dans Kumolys.')));
        const btn = el('button', { class: 'btn', type: 'button', style: 'background:#c0392b', onclick: async () => {
          btn.disabled = true;
          try { await call('remove', s.origin); } catch (e) { /* retiré quand même */ }
          close2();
          if (!state().servers.length) App.addServer();
          render();
        } }, T('Retirer'));
        b2.append(el('div', { class: 'pad' }, btn));
      });
    } }));
  });
}

function render() {
  const st = state();
  const m = $('#main');
  m.innerHTML = '';
  m.append(el('div', { class: 'sec' }, T('Serveurs')));
  for (const s of st.servers) m.append(serverRow(s, st));
  m.append(row({ title: '＋ ' + T('Ajouter un serveur'), cls: 'link', onclick: () => App.addServer() }));

  m.append(el('div', { class: 'sec' }, T('Notifications')));
  if (!st.notifAllowed && st.notifMode !== 'off')
    m.append(row({ title: T('Les notifications de Kumolys sont bloquées dans Android.'), sub: T('Toucher pour les autoriser.'),
      cls: 'err', onclick: () => App.openChannels() }));
  const modes = [
    ['instant', T('Instantanées'), T('Reste connecté ; une petite notification permanente l’indique')],
    ['periodic', T('Toutes les 15 minutes'), T('Économise la batterie')],
    ['off', T('Désactivées'), null],
  ];
  for (const [id, title, sub] of modes) {
    const r = row({ title, sub, onclick: () => { App.setNotifMode(id); setTimeout(render, 300); } });
    r.prepend(el('span', { class: 'rad' + (st.notifMode === id ? ' on' : '') }));
    m.append(r);
  }
  m.append(row({ title: T('Choisir par app'), sub: T('Mail, Cal, Fichiers, mentions, co-édition…'), right: chev(),
    onclick: () => App.openChannels() }));

  m.append(el('div', { class: 'sec' }, T('Sécurité')));
  const lockRow = row({
    title: T('Verrouiller avec l’empreinte ou le code'),
    sub: st.lockAvailable ? T('À l’ouverture et après 5 min en arrière-plan')
      : T('Définissez d’abord un code de verrouillage dans les paramètres du téléphone.'),
    right: sw(st.lock),
    onclick: async () => {
      if (!st.lockAvailable) return;
      try { await call('setLock', !st.lock); } catch (e) { /* annulé */ }
      render();
    },
  });
  m.append(lockRow);

  m.append(el('div', { class: 'sec' }, T('Fichiers')));
  m.append(row({ title: T('Envoi automatique des photos'), sub: st.photos.enabled ? T('Activé') : T('Désactivé'),
    right: chev(), onclick: () => App.open('photos') }));
  m.append(row({ title: T('Dossier des téléchargements'), sub: T('Téléchargements') + '/Kumolys' }));

  m.append(el('div', { class: 'sec' }, T('À propos')));
  m.append(row({ title: 'Kumolys ' + st.version, sub: T('Logiciel libre, licence AGPL-3.0') }));
  const src = row({ title: T('Code source'), sub: 'github.com/nekogawayukimi/kumolys_android', right: chev(),
    onclick: () => { location.href = 'https://github.com/nekogawayukimi/kumolys_android'; } });
  m.append(src);
  if (st.current)
    m.append(el('div', { class: 'pad', style: 'margin:22px 0 30px' },
      el('button', { class: 'btn', type: 'button', onclick: () => App.openKumolys() }, T('Ouvrir Kumolys'))));
}
window.kumolysRefresh = render;
render();
