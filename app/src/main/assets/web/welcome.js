'use strict';
translatePage();
const st = state();
const addr = $('#addr');
const status = $('#status');
const go = $('#go');
let found = null;
let timer = 0;
let ask = 0;

if (st.servers.length) {
  $('#topbar').hidden = false;
  $('#back').onclick = () => App.close();
}

function show(kind, text) {
  status.className = kind;
  status.textContent = text;
}

async function check() {
  const value = addr.value.trim();
  found = null;
  go.disabled = true;
  if (!value) return show('', '');
  const mine = ++ask;
  status.className = 'muted';
  status.replaceChildren(el('span', { class: 'spin' }), ' ', T('Vérification…'));
  try {
    const r = await call('check', value);
    if (mine !== ask) return;
    found = r;
    go.disabled = false;
    const secure = r.origin.startsWith('https:');
    show('ok', '✓ ' + T('Kumolys {version} trouvé', { version: r.version }) + (secure ? ' · ' + T('connexion sécurisée') : ''));
  } catch (e) {
    if (mine !== ask) return;
    show('err', errorText(e));
  }
}

addr.addEventListener('input', () => {
  clearTimeout(timer);
  timer = setTimeout(check, 600);
});
addr.addEventListener('keydown', (e) => {
  if (e.key === 'Enter') {
    clearTimeout(timer);
    if (found) App.connect(found.origin);
    else check();
  }
});
go.onclick = () => found && App.connect(found.origin);
$('#qr').onclick = () => App.scanQr();
window.kumolysQr = (server) => {
  addr.value = server;
  check();
};
if (st.server) {
  addr.value = st.server;
  check();
}
