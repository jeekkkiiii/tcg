import { createRequire } from 'node:module';
import { spawn, execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const PORT = 8099;
const URL_ = `http://localhost:${PORT}/`;
const VIEWPORT = { width: 390, height: 844 };

let server = null;
process.on('exit', () => { try { server?.kill('SIGKILL'); } catch { /* gone */ } });
async function startServer(extraEnv = {}) {
  const busy = await fetch(URL_ + 'api/state').then(() => true, () => false);
  if (busy) throw new Error(`port ${PORT} already in use`);
  server = spawn(path.join(ROOT, 'server/build/install/server/bin/server'), [], {
    env: { ...process.env, PORT: String(PORT), ...extraEnv }, stdio: 'ignore', cwd: ROOT,
  });
  for (let i = 0; i < 100; i++) {
    try { if ((await fetch(URL_ + 'api/state')).ok) return; } catch { /* not up yet */ }
    await new Promise((r) => setTimeout(r, 200));
  }
  throw new Error('server did not start');
}
async function stopServer() {
  if (!server) return;
  const s = server; server = null;
  const exited = new Promise((r) => s.once('exit', r));
  s.kill('SIGKILL');
  await exited;
}

function assert(cond, msg) { if (!cond) throw new Error('assertion failed: ' + msg); }
async function waitFor(fn, msg, ms = 8000) {
  const t0 = Date.now();
  while (Date.now() - t0 < ms) { if (await fn()) return; await new Promise((r) => setTimeout(r, 100)); }
  throw new Error('timeout waiting for ' + msg);
}

let browser;
const pageErrors = [];
async function phone(seat, { beforeLoad } = {}) {
  const ctx = await browser.newContext({ viewport: VIEWPORT });
  const page = await ctx.newPage();
  page.on('pageerror', (e) => pageErrors.push(e.message));
  if (beforeLoad) await beforeLoad(page);
  await page.goto(URL_);
  await page.getByTestId('seat-' + seat).click();
  await page.getByTestId('turn').waitFor();
  return page;
}
const text = async (page, id) => (await page.getByTestId(id).innerText()).replace(/\s+/g, ' ');
const hpOf = async (page, id) => {
  const m = (await text(page, id)).match(/HP (\d+)\/(\d+)/);
  assert(m, `HP text on ${id}`);
  return Number(m[1]);
};
const apOf = async (page, id) => {
  const m = (await text(page, id)).match(/AP (\d+)/);
  assert(m, `AP text on ${id}`);
  return Number(m[1]);
};

const tests = [];
const test = (name, fn) => tests.push({ name, fn });

test('picks seat and shows own side at bottom', async () => {
  const a = await phone('A');
  const own = await text(a, 'side-own');
  const opp = await text(a, 'side-opp');
  assert(/Gundam/.test(own), 'own has Gundam: ' + own);
  assert(/Zaku/.test(opp), 'opp has Zaku: ' + opp);
  const ownBox = await a.getByTestId('side-own').boundingBox();
  const oppBox = await a.getByTestId('side-opp').boundingBox();
  assert(ownBox.y > oppBox.y, 'own below opponent');
  assert(/Turn 1 · /.test(await text(a, 'turn')), 'turn indicator: ' + await text(a, 'turn'));
  // bases show HP only, no AP / pilot / rested / AP-buff controls
  const base = await text(a, 'card-2');
  assert(/HP \d+\/\d+/.test(base) && !/AP/.test(base), 'EX Base row has HP only: ' + base);
  await a.getByTestId('card-2').click();
  await a.getByTestId('edit-panel').waitFor();
  assert(await a.getByTestId('dmg-plus').count() === 1 && await a.getByTestId('buff-hp-plus').count() === 1, 'base has damage and HP buff');
  for (const id of ['buff-ap-plus', 'buff-ap-minus', 'rested-auto']) assert(await a.getByTestId(id).count() === 0, id + ' absent for base');
  assert(await a.getByTestId('pilot-search').evaluate((e) => e.closest('[hidden]') !== null), 'pilot section hidden for base');
  // seat is remembered across reloads
  await a.reload();
  await a.getByTestId('turn').waitFor();
});

test('damage from one phone shows on the other', async () => {
  const a = await phone('A');
  const b = await phone('B');
  const before = await hpOf(b, 'card-1');
  await a.getByTestId('card-1').click();
  await a.getByTestId('dmg-plus').click();
  await waitFor(async () => (await hpOf(b, 'card-1')) === before - 1, 'B sees HP drop');
  // Newest first; the entry's text already names who made the edit, so it must appear once.
  const newest = async () => (await b.getByTestId('log').locator('li').first().innerText()).trim();
  await waitFor(async () => (await newest()) === 'Player A: Gundam −1 HP', 'log entry');
  assert((await newest()) === 'Player A: Gundam −1 HP', 'exact log line: ' + await newest());
});

test('identify unknown card via search', async () => {
  const a = await phone('A');
  assert(/Unknown card/.test(await text(a, 'card-3')), 'card-3 unknown');
  await a.getByTestId('card-3').click();
  await a.getByTestId('search').fill('zaku');
  const result = a.locator('[data-testid^="result-"]').first();
  await result.waitFor();
  await result.click();
  await waitFor(async () => !/Unknown card/.test(await text(a, 'card-3')), 'card identified');
  const t = await text(a, 'card-3');
  assert(/Zaku/.test(t) && /AP \d+/.test(t) && /HP \d+\/\d+/.test(t), 'card shows name and stats: ' + t);
});

test('end turn clears this-turn buff', async () => {
  const a = await phone('A');
  const base = await apOf(a, 'card-5');
  assert(await a.getByTestId('card-5').locator('[data-trend="up"]').count() > 0, 'AP shown as buffed (green)');
  const turnBefore = await text(a, 'turn');
  const sent = [];
  a.on('websocket', (w) => w.on('framesent', (f) => sent.push(String(f.payload))));
  await a.reload(); // so the listener sees the new socket
  await a.getByTestId('card-5').waitFor();
  await a.getByTestId('end-turn').click();
  await waitFor(async () => (await apOf(a, 'card-5')) === base - 1, 'buff cleared');
  assert(await a.getByTestId('card-5').locator('[data-trend="up"]').count() === 0, 'no green after end turn');
  assert((await text(a, 'turn')) !== turnBefore, 'turn indicator flipped');
  // It says which turn it meant to end, so a second tap on a stale screen cannot skip a turn.
  const endTurn = sent.map((p) => JSON.parse(p)).find((m) => m.command && m.command.type === 'endTurn');
  assert(endTurn && endTurn.command.expectedTurn === 'A', 'endTurn carries expectedTurn A: ' + JSON.stringify(endTurn));
});

test('open edit panel is not rebuilt by unrelated updates', async () => {
  const a = await phone('A');
  const b = await phone('B');
  await a.getByTestId('card-1').click();
  await a.getByTestId('dmg-plus').evaluate((e) => { e.dataset.marker = 'same'; });
  const before = await hpOf(a, 'card-5');
  await b.getByTestId('card-5').click();
  await b.getByTestId('dmg-plus').click();
  await waitFor(async () => (await hpOf(a, 'card-5')) === before - 1, 'A sees card-5 change');
  assert(await a.getByTestId('dmg-plus').evaluate((e) => e.dataset.marker === 'same'), 'dmg-plus button kept');
  // A change to the open card itself does refresh the panel.
  await b.locator('#ep-close').click();
  await b.getByTestId('card-1').click();
  await b.getByTestId('dmg-plus').click();
  await waitFor(async () => (await a.getByTestId('dmg-plus').evaluate((e) => e.dataset.marker)) !== 'same', 'panel refreshed');
});

test('lost prompt removed', async () => {
  const a = await phone('A');
  assert(/removed\?/.test(await text(a, 'prompt-7')), 'prompt text');
  await a.getByTestId('prompt-7').getByTestId('removed').click();
  await waitFor(async () => (await a.getByTestId('prompt-7').count()) === 0 && (await a.getByTestId('card-7').count()) === 0, 'prompt and card gone');
  await a.getByTestId('undo').click();
  await a.getByTestId('card-7').waitFor();
  assert(await a.getByTestId('card-7').evaluate((e) => e.classList.contains('dim')), 'card-7 greyed');
});

test('lost prompt links the card seen in its place', async () => {
  const a = await phone('A');
  assert(/Unknown card/.test(await text(a, 'card-8')), 'card-8 unknown');
  const link = a.getByTestId('prompt-7').getByTestId('prompt-link-7');
  assert((await link.innerText()).trim() === "It's this card", 'button label: ' + await link.innerText());
  await link.click();
  await waitFor(async () => (await a.getByTestId('prompt-7').count()) === 0 && (await a.getByTestId('card-7').count()) === 0, 'prompt and lost card gone');
  await waitFor(async () => /Zaku/.test(await text(a, 'card-8')), 'card-8 has the Zaku');
  // Undo brings the lost card back still lost, so its prompt returns.
  await a.getByTestId('undo').click();
  await a.getByTestId('prompt-7').waitFor();
  assert(/Unknown card/.test(await text(a, 'card-8')), 'card-8 unknown again');
});

test('link button only when exactly one card was seen in the lost card\'s place', async () => {
  const a = await phone('A');
  await a.getByTestId('prompt-7').waitFor();
  await a.getByTestId('prompt-9').waitFor();
  assert(await a.getByTestId('prompt-7').getByTestId('prompt-link-7').count() === 1, 'one holder: button shown');
  assert(await a.getByTestId('prompt-9').getByTestId('prompt-link-9').count() === 0, 'two holders: no button');
});

test('reconnects at once when the phone comes back online or to the foreground', async () => {
  // Timers are frozen, so the backoff retry never fires: only the events can reconnect.
  const a = await phone('A', { beforeLoad: (p) => p.clock.install() });
  await a.getByTestId('card-1').waitFor();
  await a.clock.pauseAt(Date.now() + 1000);
  for (const ev of ['online', 'visibilitychange']) {
    await stopServer();
    await a.getByTestId('reconnecting').waitFor({ state: 'visible', timeout: 8000 });
    await startServer();
    await a.evaluate((name) => (name === 'online' ? window : document).dispatchEvent(new Event(name)), ev);
    await a.getByTestId('reconnecting').waitFor({ state: 'hidden', timeout: 5000 });
  }
});

test('reconnects after server restart', async () => {
  const a = await phone('A');
  await a.getByTestId('card-1').waitFor();
  await stopServer();
  await a.getByTestId('reconnecting').waitFor({ state: 'visible', timeout: 8000 });
  await startServer();
  await a.getByTestId('reconnecting').waitFor({ state: 'hidden', timeout: 15000 });
  await a.getByTestId('card-1').waitFor({ timeout: 5000 });
});

test('end view orders each side from its owner\'s seat', async () => {
  await stopServer();
  await startServer({ GCG_VIEW: 'TABLE_END' });
  // Side A is the left side (x 0.2): its owner sees y ascending. Side B is the right side: y descending.
  const orderOf = async (page, id) => (await page.getByTestId(id).locator('[data-testid^="card-"]').evaluateAll(
    (els) => els.map((e) => e.getAttribute('data-testid'))));
  const expectA = ['card-1', 'card-2', 'card-3'];
  const expectB = ['card-6', 'card-5', 'card-4'];
  const a = await phone('A');
  assert(JSON.stringify(await orderOf(a, 'side-own')) === JSON.stringify(expectA), 'seat A own: ' + await orderOf(a, 'side-own'));
  assert(JSON.stringify(await orderOf(a, 'side-opp')) === JSON.stringify(expectB), 'seat A opp: ' + await orderOf(a, 'side-opp'));
  const b = await phone('B');
  assert(JSON.stringify(await orderOf(b, 'side-own')) === JSON.stringify(expectB), 'seat B own: ' + await orderOf(b, 'side-own'));
  assert(JSON.stringify(await orderOf(b, 'side-opp')) === JSON.stringify(expectA), 'seat B opp: ' + await orderOf(b, 'side-opp'));
  const s = await phone('spectator');
  assert(JSON.stringify(await orderOf(s, 'side-own')) === JSON.stringify(expectA), 'spectator own: ' + await orderOf(s, 'side-own'));
});

if (!process.env.SKIP_BUILD) {
  execFileSync('./gradlew', [':server:installDist', '-q'], { cwd: ROOT, stdio: 'inherit' });
}
browser = await chromium.launch();
let failed = 0;
const only = process.argv[2];
for (const { name, fn } of tests) {
  if (only && !name.includes(only)) continue;
  try {
    pageErrors.length = 0;
    await startServer();
    await fn();
    assert(!pageErrors.length, 'page errors: ' + pageErrors.join('; '));
    console.log('PASS ' + name);
  } catch (e) {
    failed++;
    console.log('FAIL ' + name + '\n  ' + (e.message || e).split('\n')[0]);
  } finally {
    await stopServer();
  }
}
await browser.close();
console.log(failed ? `${failed} failed` : 'all passed');
process.exit(failed ? 1 : 0);
