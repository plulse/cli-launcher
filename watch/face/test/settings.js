// Tests the phone's side: what index.js does with a pretend Pebble app, and the real page in Chrome. node test/settings.js [folder for the picture]
const assert = require('assert'), fs = require('fs'), os = require('os'), path = require('path'), { execFileSync } = require('child_process');
const page = require('../src/pkjs/page');

const on = {}, sent = [], opened = [], store = {};
global.Pebble = { addEventListener: (name, f) => { on[name] = f; }, sendAppMessage: m => sent.push(m), openURL: u => opened.push(u) };
global.localStorage = { getItem: k => k in store ? store[k] : null, setItem: (k, v) => { store[k] = String(v); } };
require('../src/pkjs/index');
on.ready(); assert.deepStrictEqual(sent, [], 'nothing was chosen yet');
for (const response of ['', 'CANCELLED', undefined, 'spdaz', 'spdazX', 'spdazcs']) on.webviewclosed({ response });
assert.deepStrictEqual([sent, store], [[], {}], 'closed without saving');
on.webviewclosed({ response: 'wb-ysp' }); on.ready();
assert.deepStrictEqual([sent, store.panels], [[{ PANELS: 'wb-ysp' }, { PANELS: 'wb-ysp' }], 'wb-ysp']);
on.showConfiguration(); assert(opened[0].startsWith('data:text/html'));

// The watch has to know every letter that can be chosen.
const main = fs.readFileSync(path.join(__dirname, '../src/c/main.c'), 'utf8'), letters = page.PANELS.map(p => p[0]).filter(l => l !== '-').sort().join('');
assert.strictEqual(main.match(/strchr\("(\w+)", panel/)[1].split('').sort().join(''), letters);
for (const [letter, name] of page.PANELS) if (letter !== '-') assert(main.includes(`case '${letter}': name = "${name}"`), name);
assert(main.includes(`s_panels[PANELS + 1] = "${page.FIRST}"`));

const chrome = [process.env.CHROME, '/opt/pw-browsers/chromium', '/usr/bin/google-chrome', '/usr/bin/chromium'].find(c => c && fs.existsSync(c));
assert(chrome, 'Chrome is needed for the settings page');
const folder = fs.mkdtempSync(path.join(os.tmpdir(), 'face-')), shots = process.argv[2] || path.join(__dirname, '../build/shots');
const run = (html, ...what) => {
  const file = path.join(folder, 'page.html'); fs.writeFileSync(file, html);
  return execFileSync(chrome, ['--headless', '--no-sandbox', '--disable-gpu', `--user-data-dir=${folder}/profile`, ...what, 'file://' + file], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'], timeout: 60000 });
};
const html = decodeURIComponent(opened[0].slice(opened[0].indexOf(',') + 1));
const dom = run(html.replace('</body>', `<script>const said = [answer()]; all[0].value = 'z'; all[0].onchange(); said.push(answer(), all[0].previousSibling.textContent);
  document.getElementById('first').click(); said.push(answer()); document.title = said.join(' ');</script></body>`), '--dump-dom');
assert.strictEqual(dom.match(/<title>(.*?)<\/title>/)[1], 'pebblejs://close#wb-ysp pebblejs://close#zb-ysp sleep pebblejs://close#spdazc');
fs.mkdirSync(shots, { recursive: true });
run(page.html(page.FIRST), `--screenshot=${path.resolve(shots)}/settings.png`, '--window-size=500,640', '--force-device-scale-factor=2');
fs.rmSync(folder, { recursive: true, force: true });
console.log('settings: all passed');
