// GCG Table Tracker phone page. Plain ES module, no dependencies, no network except this server.
const $ = (id) => document.getElementById(id);
const STORE = 'gcg-seat';
const DEFAULT_NAMES = { A: 'Player A', B: 'Player B', spectator: 'Spectator' };

let seat = null;      // { seat: 'A'|'B'|'spectator', name }
let view = null;      // latest GameView
let ws = null;
let retry = 0;
let retryTimer = 0;
let selected = null;  // trackId of card in edit panel
let panelKey = null;  // what the edit panel was last built from (rebuilt only when it changes)
let permanent = false; // buff-permanent toggle (local UI state)

// ---------- seat ----------
function loadSeat() {
  try {
    const s = JSON.parse(localStorage.getItem(STORE));
    if (s && DEFAULT_NAMES[s.seat] && typeof s.name === 'string') return s;
  } catch { /* ignore */ }
  return null;
}
function showPicker() {
  $('app').hidden = true;
  $('seat-picker').hidden = false;
  closePanel();
}
function chooseSeat(which) {
  const input = $('name-input');
  const name = input.value.trim() || DEFAULT_NAMES[which];
  seat = { seat: which, name };
  localStorage.setItem(STORE, JSON.stringify(seat));
  $('seat-picker').hidden = true;
  $('app').hidden = false;
  if (ws && ws.readyState === WebSocket.OPEN) sendHello();
  else connect();
  if (view) render();
}
document.querySelectorAll('.seat').forEach((b) => b.addEventListener('click', () => chooseSeat(b.dataset.seat)));
$('name-input').addEventListener('input', () => { $('name-input').dataset.touched = '1'; });
document.querySelectorAll('.seat').forEach((b) => b.addEventListener('pointerdown', () => {
  const input = $('name-input');
  if (!input.dataset.touched) input.value = DEFAULT_NAMES[b.dataset.seat];
}));
$('change-seat').addEventListener('click', () => {
  localStorage.removeItem(STORE);
  seat = null;
  $('name-input').value = DEFAULT_NAMES.A;
  delete $('name-input').dataset.touched;
  showPicker();
});

// ---------- connection ----------
function sendHello() { send({ type: 'hello', name: seat.name }); }
function send(msg) {
  if (ws && ws.readyState === WebSocket.OPEN) { ws.send(JSON.stringify(msg)); return true; }
  toast('Not connected');
  return false;
}
const cmd = (command) => send({ type: 'command', command });

function connect() {
  if (ws && ws.readyState <= WebSocket.OPEN) return;
  const proto = location.protocol === 'https:' ? 'wss:' : 'ws:';
  const sock = new WebSocket(`${proto}//${location.host}/ws`);
  ws = sock;
  sock.onopen = () => {
    retry = 0;
    $('reconnecting').hidden = true;
    sendHello();
  };
  sock.onmessage = (ev) => {
    let m;
    try { m = JSON.parse(ev.data); } catch { return; }
    if (m.type === 'state') { view = m.state; render(); }
    else if (m.type === 'error') toast(m.message);
  };
  sock.onclose = () => {
    if (ws !== sock) return;
    $('reconnecting').hidden = false;
    const delay = Math.min(1000 * 2 ** retry, 5000);
    retry++;
    clearTimeout(retryTimer);
    retryTimer = setTimeout(connect, delay);
  };
  sock.onerror = () => { try { sock.close(); } catch { /* ignore */ } };
}

// A phone that slept or lost Wi-Fi reconnects as soon as it is back, instead of waiting out the
// retry backoff. (Dead connections are otherwise found by the browser's close detection; the
// server's WebSocket pings keep live ones open.)
function reconnectNow() {
  if (!seat || document.visibilityState === 'hidden') return;
  if (ws && ws.readyState <= WebSocket.OPEN) return; // connecting or open
  clearTimeout(retryTimer);
  retry = 0;
  connect();
}
document.addEventListener('visibilitychange', reconnectNow);
window.addEventListener('online', reconnectNow);

let toastTimer = 0;
function toast(msg) {
  const t = $('toast');
  t.textContent = msg;
  t.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { t.hidden = true; }, 2600);
}

// ---------- helpers ----------
const el = (tag, cls, text) => {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (text !== undefined) e.textContent = text;
  return e;
};
const isBase = (cv) => cv.card.card && (cv.card.card.kind === 'BASE' || cv.card.card.kind === 'EX_BASE');
const isRested = (cv) => !isBase(cv) && (cv.card.restedOverride ?? cv.card.detectedRested);
const cardName = (cv) => cv.card.card ? cv.card.card.name : 'Unknown card';
const trend = (n) => (n > 0 ? 'up' : n < 0 ? 'down' : 'flat');
const signed = (n) => (n > 0 ? '+' + n : String(n));
const viewIsB = () => seat && seat.seat === 'B';

function visibleCards() { return view.cards.filter((cv) => !cv.card.ignored); }

// ---------- render ----------
function render() {
  if (!view || !seat) return;
  const sides = viewIsB() ? { own: 'B', opp: 'A' } : { own: 'A', opp: 'B' };
  $('turn').textContent = `Turn ${view.turnNumber} · ${view.sideNames[view.turn]}`;
  $('undo').disabled = !view.canUndo;
  $('own-name').textContent = view.sideNames[sides.own] + (seat.seat === 'spectator' ? '' : ' (you)');
  $('opp-name').textContent = view.sideNames[sides.opp];
  const cards = visibleCards();
  fillSide($('side-own'), cards, sides.own);
  fillSide($('side-opp'), cards, sides.opp);
  renderPrompts(cards);
  renderLog();
  renderPanel();
}

// Cards in the order the phone shows them. Behind a player the seat decides the reading
// direction (x). At the end of the table each side is ordered along y as its owner sees it from
// their own seat: the left player (the side with the smaller mean x) ascending, the right player
// descending, whichever seat this phone has.
function orderSide(cards, side) {
  const list = cards.filter((cv) => cv.card.side === side);
  if (view.tableView !== 'TABLE_END') {
    return list.sort((a, b) => viewIsB() ? b.card.x - a.card.x : a.card.x - b.card.x);
  }
  const mean = (s) => {
    const xs = cards.filter((cv) => cv.card.side === s).map((cv) => cv.card.x);
    return xs.reduce((t, x) => t + x, 0) / xs.length;
  };
  const other = side === 'A' ? 'B' : 'A';
  const hasOther = cards.some((cv) => cv.card.side === other);
  // With no cards on the other side, fall back to which half of the table this side's cards are in.
  const isLeft = hasOther ? mean(side) < mean(other) : mean(side) < 0.5;
  return list.sort((a, b) => isLeft ? a.card.y - b.card.y : b.card.y - a.card.y);
}

function fillSide(host, cards, side) {
  const list = orderSide(cards, side);
  host.replaceChildren();
  if (!list.length) host.append(el('div', 'empty', 'No cards'));
  for (const cv of list) host.append(cardRow(cv));
}

function cardRow(cv) {
  const c = cv.card;
  const b = el('button', 'card');
  b.type = 'button';
  b.dataset.testid = `card-${c.trackId}`;
  b.setAttribute('data-testid', `card-${c.trackId}`);
  if (c.status === 'HIDDEN' || c.status === 'LOST') b.classList.add('dim');
  if (isRested(cv)) b.classList.add('rested');
  if (selected === c.trackId) b.classList.add('selected');
  b.append(el('div', c.card ? 'name' : 'name unknown', c.card ? c.card.name : 'Unknown card ?'));
  const nums = el('div', 'nums');
  if (cv.stats) {
    if (!isBase(cv)) {
      const ap = el('div', 'num', `AP ${cv.stats.ap}`);
      ap.dataset.trend = trend(cv.stats.apTrend);
      nums.append(ap);
    }
    const hp = el('div', 'num', `HP ${cv.stats.hp}`);
    const max = el('small', '', `/${cv.stats.maxHp}`);
    hp.append(max);
    hp.dataset.trend = trend(cv.stats.hpTrend);
    nums.append(hp);
  }
  const meta = el('div', 'meta');
  if (c.damage > 0) meta.append(el('span', 'badge dmg', `−${c.damage} dmg`));
  if (c.pilot) meta.append(el('span', 'badge', c.pilot.name));
  if (cv.stats && cv.stats.destroyed) meta.append(el('span', 'badge warn', 'Destroyed?'));
  if (c.status === 'HIDDEN') meta.append(el('span', 'badge', 'Hidden'));
  if (c.status === 'LOST') meta.append(el('span', 'badge', 'Lost'));
  b.append(meta, nums);
  b.addEventListener('click', () => openPanel(c.trackId));
  return b;
}

function renderPrompts(cards) {
  const host = $('prompts');
  host.replaceChildren();
  for (const cv of cards.filter((x) => x.card.status === 'LOST')) {
    const id = cv.card.trackId;
    const p = el('div', 'prompt');
    p.setAttribute('data-testid', `prompt-${id}`);
    p.append(el('span', 'msg', `${cardName(cv)} removed?`));
    const yes = el('button', 'btn primary', 'Removed');
    yes.setAttribute('data-testid', 'removed');
    yes.onclick = () => cmd({ type: 'removed', trackId: id });
    const no = el('button', 'btn', 'Still here');
    no.setAttribute('data-testid', 'keep');
    no.onclick = () => cmd({ type: 'keep', trackId: id });
    p.append(yes, no);
    // A new, unidentified card was seen where this one was: offer to carry the stats over to it.
    // Only when exactly one such card exists; with several, the player picks one from its panel.
    const holders = cards.filter((x) => x.card.status === 'VISIBLE' && !x.card.card && x.card.suggestedLink === id);
    if (holders.length === 1) {
      const holder = holders[0];
      const link = el('button', 'btn', "It's this card");
      link.setAttribute('data-testid', `prompt-link-${id}`);
      link.onclick = () => cmd({ type: 'link', newTrackId: holder.card.trackId, lostTrackId: id });
      p.append(link);
    }
    host.append(p);
  }
}

function renderLog() {
  const host = $('log');
  host.replaceChildren();
  // e.text already starts with who made the edit ("Player A: …").
  for (const e of view.log.slice(0, 40)) host.append(el('li', '', e.text));
  if (!view.log.length) host.append(el('li', '', 'No edits yet'));
}

// ---------- edit panel ----------
const dtid = (e, id) => { e.setAttribute('data-testid', id); return e; };
function button(label, testid, onclick, cls = 'btn') {
  const b = el('button', cls, label);
  b.type = 'button';
  if (testid) dtid(b, testid);
  b.onclick = onclick;
  return b;
}
function selectedView() { return view && view.cards.find((cv) => cv.card.trackId === selected && !cv.card.ignored); }

function openPanel(id) {
  if (selected !== id) {
    selected = id;
    for (const i of ['card-search', 'pilot-search']) $(i).value = '';
    for (const r of resetSearch) r();
    $('card-results').replaceChildren();
    $('pilot-results').replaceChildren();
    $('custom-form').hidden = true;
    $('edit-panel').scrollTop = 0;
  }
  $('edit-panel').hidden = false;
  document.body.classList.add('sheet-open');
  render();
}
function closePanel() {
  selected = null;
  panelKey = null;
  $('edit-panel').hidden = true;
  document.body.classList.remove('sheet-open');
  if (view && seat) render();
}
$('ep-close').addEventListener('click', closePanel);

function renderPanel() {
  if (selected === null) return;
  const cv = selectedView();
  if (!cv) { closePanel(); return; }
  const c = cv.card;
  const id = c.trackId;
  // Rebuilding replaces the buttons, which can swallow a tap: only do it when something shown changed.
  const lostName = c.suggestedLink != null ? cardName(view.cards.find((x) => x.card.trackId === c.suggestedLink) || { card: {} }) : '';
  const key = JSON.stringify([cv, permanent, lostName]);
  if (key === panelKey) return;
  panelKey = key;
  $('ep-title').textContent = cv.card.card ? cardName(cv) : 'Unknown card';

  // link suggestion first for unidentified cards
  const link = $('ep-link');
  link.replaceChildren();
  if (!c.card && c.suggestedLink != null) {
    const lost = view.cards.find((x) => x.card.trackId === c.suggestedLink);
    const label = lost && lost.card.card ? `Same as lost ${lost.card.card.name}?` : 'Same as a lost card?';
    link.append(button(label, 'link-suggest', () => cmd({ type: 'link', newTrackId: id, lostTrackId: c.suggestedLink }), 'btn link-suggest'));
  }

  const stats = $('ep-stats');
  stats.replaceChildren();
  const identified = !!c.card;
  if (identified) {
    stats.append(stepper('Damage', c.damage, 'dmg-minus', 'dmg-plus', (d) => cmd({ type: 'damage', trackId: id, delta: d })));
    const buff = (ap, hp) => cmd({ type: 'buff', trackId: id, ap, hp, permanent });
    if (!isBase(cv)) stats.append(stepper(`AP buff (${signed(c.turnBuff.ap)} turn, ${signed(c.permBuff.ap)} perm)`, null, 'buff-ap-minus', 'buff-ap-plus', (d) => buff(d, 0)));
    stats.append(stepper(`HP buff (${signed(c.turnBuff.hp)} turn, ${signed(c.permBuff.hp)} perm)`, null, 'buff-hp-minus', 'buff-hp-plus', (d) => buff(0, d)));
    const perm = button('Permanent buff', 'buff-permanent', () => { permanent = !permanent; renderPanel(); }, 'btn toggle');
    perm.setAttribute('aria-pressed', String(permanent));
    stats.append(perm);
    stats.append(el('div', 'hint', permanent ? 'Buffs last all game.' : 'Buffs clear at end of turn.'));
    if (!isBase(cv)) {
      const g = el('div', 'group');
      g.append(el('h3', '', 'Rested'));
      const seg = el('div', 'seg');
      const cur = c.restedOverride;
      for (const [label, tid, val] of [['Auto', 'rested-auto', null], ['Rested', 'rested-on', true], ['Active', 'rested-off', false]]) {
        const b = button(label, tid, () => cmd({ type: 'rested', trackId: id, rested: val }));
        b.setAttribute('aria-pressed', String(cur === val));
        seg.append(b);
      }
      g.append(seg);
      stats.append(g);
    }
  }

  // pilot section
  $('ep-pilot').hidden = !identified || isBase(cv);
  const cur = $('ep-pilot-cur');
  cur.replaceChildren();
  if (c.pilot) {
    const b = el('b', '', c.pilot.name);
    cur.append(b, button('Remove', 'pilot-remove', () => cmd({ type: 'pilot', trackId: id, cardId: null })));
  } else {
    cur.append(el('span', '', 'No pilot paired'));
  }
  $('ep-search-title').textContent = identified ? 'Change card' : 'Identify card';
}

function stepper(label, value, minusId, plusId, onDelta) {
  const row = el('div', 'stepper');
  const lab = el('div', 'label', label);
  if (value !== null) lab.prepend(el('b', '', String(value)));
  row.append(button('−', minusId, () => onDelta(-1)), lab, button('+', plusId, () => onDelta(1)));
  return row;
}

// ---------- search ----------
const resetSearch = [];
function setupSearch(inputId, resultsId, kinds, onPick, prefix) {
  const input = $(inputId);
  const host = $(resultsId);
  let timer = 0;
  let seq = 0;
  resetSearch.push(() => { seq++; clearTimeout(timer); });
  input.addEventListener('input', () => {
    clearTimeout(timer);
    const q = input.value.trim();
    if (!q) { host.replaceChildren(); seq++; return; }
    timer = setTimeout(async () => {
      const mine = ++seq;
      try {
        const url = `/api/cards?q=${encodeURIComponent(q)}` + (kinds ? `&kinds=${kinds}` : '');
        const res = await fetch(url);
        if (!res.ok) throw new Error('search failed');
        const list = await res.json();
        if (mine !== seq) return;
        host.replaceChildren();
        if (!list.length) host.append(el('div', 'hint', 'No matches'));
        for (const d of list) {
          const b = el('button', 'result');
          b.type = 'button';
          b.setAttribute('data-testid', `${prefix}-${d.id}`);
          b.append(el('span', '', d.name), el('span', '', `AP ${d.ap} · HP ${d.hp}`));
          b.onclick = () => { onPick(d); input.value = ''; host.replaceChildren(); };
          host.append(b);
        }
      } catch { if (mine === seq) toast('Search failed'); }
    }, 200);
  });
}
setupSearch('card-search', 'card-results', null, (d) => cmd({ type: 'identify', trackId: selected, cardId: d.id }), 'result');
setupSearch('pilot-search', 'pilot-results', 'PILOT,COMMAND_PILOT', (d) => cmd({ type: 'pilot', trackId: selected, cardId: d.id }), 'pilot-result');

// ---------- custom / ignore / header ----------
$('custom-toggle').addEventListener('click', () => {
  const f = $('custom-form');
  f.hidden = !f.hidden;
  if (!f.hidden) { $('cf-name').focus(); f.scrollIntoView({ block: 'nearest' }); }
});
$('custom-form').addEventListener('submit', (e) => {
  e.preventDefault();
  const name = $('cf-name').value.trim();
  if (!name) return;
  cmd({
    type: 'custom', trackId: selected, name,
    ap: parseInt($('cf-ap').value, 10) || 0, hp: parseInt($('cf-hp').value, 10) || 0,
    isBase: $('cf-base').checked,
  });
  $('custom-form').hidden = true;
  $('cf-name').value = '';
});
$('ignore').addEventListener('click', () => {
  const id = selected;
  closePanel();
  cmd({ type: 'ignore', trackId: id });
});
// expectedTurn: the turn this screen shows, so a second tap (or both players tapping) cannot skip a turn.
$('end-turn').addEventListener('click', () => cmd({ type: 'endTurn', expectedTurn: view ? view.turn : null }));
$('undo').addEventListener('click', () => cmd({ type: 'undo' }));

// ---------- boot ----------
fetch('/api/state').then((r) => r.json()).then((st) => {
  for (const k of ['A', 'B']) {
    const b = document.querySelector(`.seat[data-seat="${k}"]`);
    if (b && st.sideNames && st.sideNames[k]) { b.textContent = st.sideNames[k]; DEFAULT_NAMES[k] = st.sideNames[k]; }
  }
  if (!$('name-input').dataset.touched) $('name-input').value = DEFAULT_NAMES.A;
}).catch(() => {});
seat = loadSeat();
if (seat) { $('app').hidden = false; connect(); } else showPicker();
