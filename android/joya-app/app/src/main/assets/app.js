'use strict';
// The app's page. MainActivity.kt does the network: `ask` sends it a request
// and window.onNative gets the answers. In a plain browser there is no Native
// and only the demo works.
const $ = (id) => document.getElementById(id);
const KINDS = { badge: 'Joya Badge', bike: 'Joya Bike', joya2d: 'Joya 2D', tira: 'Tira', show: 'warrolight' };
const ask = (what, args) => window.Native && Native.send(JSON.stringify(Object.assign({ do: what }, args)));

let S = null;          // the Joya on screen
let known = [];
let home = true;       // the list, also reachable with a Joya connected
let wifi = false;
let busy = '';         // what the home screen is waiting for
let demo = false;
let dragging = null;   // the slider under the finger keeps its own value

// --- answers ---------------------------------------------------------------
window.onNative = (m) => {
  if (m.event === 'error') { busy = ''; toast(m.text); render(); return; }
  if (m.event !== 'state') return;
  known = m.known; wifi = m.wifi;
  if (demo) return;
  if (busy && !m.done) return; // news from before the answer
  const was = S && S.name, asked = busy; // an error has already cleared it
  busy = '';
  S = m.joya;
  if (!S) home = true; else if (asked || S.name !== was) home = false;
  render();
};

let toastTimer;
function toast(text) {
  $('toast').textContent = text; $('toast').hidden = false;
  clearTimeout(toastTimer); toastTimer = setTimeout(() => { $('toast').hidden = true; }, 4500);
}

// Shows the change at once; the Joya's answer confirms or corrects it.
function set(key, value) {
  if (key in S) S[key] = typeof S[key] === 'number' ? +value : value;
  if (key === 'effect' || key === 'pal') S.auto = 0;
  render();
  if (!demo) ask('set', { key, value: String(value) });
}
const DEMO = { type: 'board', kind: 'badge', name: 'Demo', effect: 2, pal: 6, bri: 64, speed: 100, auto: 0, power: 1, map: 1 };

// --- previews ------------------------------------------------------------------
const engines = {};
let E = null, stage = null, minis = [], palette = null, look = '';
function useLook(s) {
  const kind = s.kind === 'badge' ? 'badge' : 'tira';
  const mode = s.map && (kind === 'badge' || s.shape === 1) ? 'badge' : 'strip';
  const key = [kind, mode, s.shape, s.leds].join();
  if (key !== look) {
    look = key;
    E = engines[kind] || (engines[kind] = kind === 'badge' ? BadgeSim() : TiraSim());
    if (E.setLayout) E.setLayout(s.shape, s.leds);
    stage = new E.Sim(E.EFFECTS[s.effect].key, mode);
    minis = E.EFFECTS.map((e) => new E.Sim(e.key, mode));
    palette = E.PALETTES[s.pal].entries.map((c) => c.slice());
    buildTiles();
  }
  const effect = E.EFFECTS[s.effect].key;
  if (stage.key !== effect) stage.set(effect, mode);
}
let tiles = [], swatches = [];
function buildTiles() {
  $('effects').replaceChildren(...E.EFFECTS.map((e, i) => {
    const b = document.createElement('button'); b.className = 'eff';
    const c = document.createElement('canvas'); c.width = 150; c.height = 119;
    const t = document.createElement('span'); t.textContent = e.name;
    b.append(c, t); b.onclick = () => { ask('tick'); set('effect', i); };
    return b;
  }));
  tiles = [...$('effects').children];
  $('pals').replaceChildren(...E.PALETTES.map((p, i) => {
    const b = document.createElement('button'); b.className = 'pal'; b.setAttribute('aria-label', p.name);
    b.style.background = `linear-gradient(90deg,${p.entries.map((c, k) => `rgb(${c}) ${k / 15 * 100}%`).join()})`;
    b.onclick = () => { ask('tick'); set('pal', i); };
    return b;
  }));
  swatches = [...$('pals').children];
}
let ms = 0, last = 0, owed = 0, frame = 0;
function draw(now) {
  requestAnimationFrame(draw);
  const dt = Math.min(100, now - last); last = now;
  if (home || !S || S.type !== 'board' || !E) return;
  if (S.power) {
    owed += dt * S.speed / 100;
    for (let n = 0; owed >= 17 && n < 6; n++) {
      owed -= 17; ms += 17;
      E.blendTowardPalette(palette, E.PALETTES[S.pal].entries, 12);
      stage.step(ms, palette);
      minis.forEach((m) => m.step(ms, palette));
    }
    if (owed > 170) owed = 0;
  }
  const dark = S.power ? null : Array.from({ length: E.count() }, E.black);
  E.drawBadge($('main'), dark || stage.L, { bri: S.bri, bloom: true });
  // A third of the small ones per frame: twelve at once is too much for a phone.
  minis.forEach((m, i) => { if (i % 3 === frame % 3) E.drawBadge(tiles[i].firstChild, dark || m.L, { bri: Math.max(48, S.bri), simple: true }); });
  frame++;
}
requestAnimationFrame(draw);

// --- drawing the screens ----------------------------------------------------------
const check = (id, on) => $(id).setAttribute('aria-checked', String(!!on));
const slide = (id, v) => { if (dragging !== id) $(id).value = v; };
function render() {
  if ($('home').hidden === home) scrollTo(0, 0); // each screen starts at its top
  $('home').hidden = !home; $('ctl').hidden = home;
  if (home) return renderHome();
  $('name').textContent = S.name;
  $('sub').textContent = [demo ? 'Joya Badge' : KINDS[S.kind], S.power ? null : 'apagada', 'cambiar de Joya ›'].filter(Boolean).join(' · ');
  $('power').setAttribute('aria-pressed', String(!!S.power));
  $('ctl').classList.toggle('off', !S.power);
  $('board').hidden = S.type !== 'board'; $('show').hidden = S.type !== 'show';
  if (S.type === 'board') renderBoard(); else renderShow();
}
// The strips call it "join", the newer badges "sync", the older badges have neither.
const syncKey = () => ['join', 'sync'].find((k) => k in S);
function renderBoard() {
  useLook(S);
  $('lEff').textContent = (S.auto ? 'Auto · ' : '') + E.EFFECTS[S.effect].name;
  $('lPal').textContent = E.PALETTES[S.pal].name;
  tiles.forEach((t, i) => t.classList.toggle('on', i === S.effect));
  swatches.forEach((t, i) => t.classList.toggle('on', i === S.pal));
  slide('bri', S.bri); slide('speed', S.speed);
  $('lBri').textContent = Math.round($('bri').value / 255 * 100) + '%';
  $('lSpd').textContent = ($('speed').value / 100).toFixed(1).replace('.', ',') + '×';
  check('auto', S.auto); check('map', S.map);
  $('join').hidden = !syncKey(); if (syncKey()) check('join', S[syncKey()]);
  $('map').hidden = S.kind !== 'badge' && S.shape !== 1;
  $('tiraCfg').hidden = !('shape' in S);
  check('shape', S.shape === 1);
  if (!$('cfg').open) { $('nm').value = S.name; $('leds').value = S.leds; $('ma').value = S.ma; if (S.max) $('leds').max = S.max; }
}
const pretty = (p) => {
  const t = p.replace(/([a-z])([A-Z])/g, '$1 $2').split(/[\s_-]+/).filter(Boolean)
    .map((w) => (w === w.toUpperCase() ? w : w.toLowerCase())).join(' ');
  return t.charAt(0).toUpperCase() + t.slice(1);
};
let progKey = '';
function renderShow() {
  slide('sbri', Math.round(S.bri * 100));
  $('lSBri').textContent = $('sbri').value + '%';
  $('lProg').textContent = pretty(S.program);
  $('drop').hidden = !S.remote; $('favHint').hidden = !S.remote;
  $('even').hidden = !('even' in S); check('even', S.even);
  const order = [...S.programs].sort((a, b) => S.favorites.includes(b) - S.favorites.includes(a));
  const key = order.join() + '|' + S.favorites.join();
  if (key !== progKey) {
    progKey = key;
    $('progs').replaceChildren(...order.map((p) => {
      const b = document.createElement('button'); b.className = 'prog'; b.dataset.p = p;
      b.textContent = (S.favorites.includes(p) ? '★ ' : '') + pretty(p);
      hold(b, 500, () => { if (S.remote) { ask('tick'); ask('set', { key: 'favorite', value: p }); } }, () => { ask('tick'); set('program', p); });
      return b;
    }));
  }
  for (const b of $('progs').children) b.classList.toggle('on', b.dataset.p === S.program);
}
// A tap does one thing, holding does another.
function hold(b, time, onHold, onTap) {
  let timer, held = false;
  b.onpointerdown = () => { held = false; timer = setTimeout(() => { held = true; onHold(); }, time); };
  b.onpointerup = b.onpointerleave = b.onpointercancel = () => clearTimeout(timer);
  b.oncontextmenu = (e) => e.preventDefault();
  b.onclick = () => { if (!held) onTap(); };
}
let knownKey = '';
function renderHome() {
  $('homeTitle').textContent = { search: 'Buscando…', join: 'Conectando…', scan: 'Revisando la red…' }[busy] || (S ? 'Elegí una Joya' : 'No hay ninguna Joya conectada');
  $('homeHint').textContent = busy === 'join' ? 'Si Android te pregunta, elegí la Joya y tocá Conectar.'
    : 'Prendé la Joya y acercate. El celu se conecta al WiFi de una por vez.';
  $('back').hidden = !S; // Android's own window covers it while it asks. If that is gone, let people try again.
  $('near').disabled = busy === 'scan' || (busy === 'join' && Date.now() - waitFrom < 4000);
  $('scan').hidden = !wifi;
  $('knownBox').hidden = !known.length;
  const here = S && !demo ? S.name : '';
  const key = here + '|' + known.map((k) => k.name + k.kind).join();
  if (key === knownKey) return; // rebuilding under a finger would lose the tap
  knownKey = key;
  $('known').replaceChildren(...known.map((k) => {
    const b = document.createElement('button'); b.className = 'row';
    const t = document.createElement('span'); t.textContent = k.name;
    const d = document.createElement('small'); d.textContent = KINDS[k.kind] || 'Joya'; t.append(d); b.append(t);
    if (here === k.name) { const i = document.createElement('i'); i.className = 'dot'; b.append(i); }
    hold(b, 900, () => { ask('forget', { name: k.name }); toast(`Saqué ${k.name} de la lista.`); }, () => {
      if (here === k.name) { home = false; render(); return; }
      leaveDemo();
      if (k.kind === 'show') { wait('search'); ask('show', { name: k.name }); } else { wait('join'); ask('join', { name: k.name }); }
    });
    return b;
  }));
}
let waitTimer, waitFrom = 0;
function wait(what) {
  busy = what; waitFrom = Date.now(); render(); setTimeout(render, 4100); clearTimeout(waitTimer);
  waitTimer = setTimeout(() => { if (busy === what) { busy = ''; render(); } }, 120000);
}
function leaveDemo() { if (demo) { demo = false; S = null; } }

// --- touch -------------------------------------------------------------------------
$('who').onclick = () => { leaveDemo(); home = true; render(); };
$('back').onclick = () => { home = false; render(); };
$('near').onclick = () => { leaveDemo(); wait('join'); ask('join'); };
$('wifi').onclick = () => { leaveDemo(); render(); ask('wifi'); };
$('scan').onclick = () => { leaveDemo(); wait('scan'); ask('scan'); };
$('demo').onclick = () => { demo = true; S = Object.assign({}, DEMO); home = false; render(); };
$('power').onclick = () => { ask('tick'); set('power', S.power ? 0 : 1); };
$('auto').onclick = () => set('auto', S.auto ? 0 : 1);
$('join').onclick = () => set(syncKey(), S[syncKey()] ? 0 : 1);
$('map').onclick = () => set('map', S.map ? 0 : 1);
$('shape').onclick = () => set('shape', S.shape === 1 ? 0 : 1);
$('even').onclick = () => { S.even = !S.even; render(); ask('set', { key: 'even', value: S.even ? '1' : '0' }); };
$('full').onclick = () => ask('remote');
$('nmOk').onclick = () => { 
  const v = $('nm').value.trim();
  if (!v || v === S.name) return;
  // The boards take plain letters only, and turn the rest down without a word.
  if (!/^[ -~]{1,20}$/.test(v) || /["\\]/.test(v)) return toast('El nombre va sin acentos, ñ ni comillas, hasta 20 letras.');
  $('cfg').open = false; set('name', v);
};
$('cfgOk').onclick = () => {
  const n = Math.round($('leds').value), ma = Math.round($('ma').value), max = S.max || 300;
  if (!(n >= 1 && n <= max) || !(ma >= 100 && ma <= 10000)) return toast(`Revisá los números: LEDs de 1 a ${max}, corriente de 100 a 10000 mA.`);
  set('leds', n); set('ma', ma); $('cfg').open = false;
};
function slider(id, key, scale) {
  const el = $(id); let sent = 0, timer;
  const push = () => { sent = Date.now(); set(key, el.value / scale); };
  el.oninput = () => {
    dragging = id; clearTimeout(timer);
    const left = 150 - (Date.now() - sent);
    if (left <= 0) push(); else { timer = setTimeout(push, left); render(); }
  };
  el.onchange = () => { clearTimeout(timer); push(); dragging = null; };
}
slider('bri', 'bri', 1); slider('speed', 'speed', 1); slider('sbri', 'bri', 100);
let holdTimer, holding = false;
// Fires on touch down, to land on the beat; holding keeps them coming.
$('drop').onpointerdown = () => { ask('tick'); ask('set', { key: 'drop', value: '' }); holding = false; holdTimer = setTimeout(() => { holding = true; ask('set', { key: 'drop', value: 'hold' }); }, 350); };
$('drop').onpointerup = () => { clearTimeout(holdTimer); if (holding) ask('set', { key: 'drop', value: 'release' }); holding = false; };
$('drop').onpointercancel = () => { clearTimeout(holdTimer); if (holding) ask('set', { key: 'drop', value: 'release' }); holding = false; };
$('drop').oncontextmenu = (e) => e.preventDefault();

render();
