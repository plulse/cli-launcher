// Tests the phone's side with a pretend Pebble app and a pretend weather service, and the real page in Chrome.
// node test/settings.js [folder for the pictures]. With WEATHER=real it asks the real service about a well-known city instead, and does nothing else.
const assert = require('assert'), fs = require('fs'), os = require('os'), path = require('path'), { execFileSync } = require('child_process');
const page = require('../src/pkjs/page'), weather = require('../src/pkjs/weather');

if (process.env.WEATHER === 'real') {
  global.XMLHttpRequest = class {
    open(_, url) { this.url = url; }
    send() { fetch(this.url).then(async r => { this.status = r.status; this.responseText = await r.text(); this.onload(); }, () => this.onerror()); }
  };
  weather.get({ town: 'Sydney, Australia' }, (error, place, list) => {
    assert.ifError(error); console.log(place, list);
    assert(place.name.includes('New South Wales')); const said = list.split(','); assert.strictEqual(said.length, 13); assert(said.every(n => /^-?\d+$/.test(n)), 'something is missing');
    console.log('weather: the real service answered');
  });
  return;
}

const on = {}, store = {}; let sent = [], opened = [], asked = [], answers = {};
global.Pebble = { addEventListener: (name, f) => { on[name] = f; }, sendAppMessage: m => sent.push(m), openURL: u => opened.push(u) };
global.localStorage = { getItem: k => k in store ? store[k] : null, setItem: (k, v) => { store[k] = String(v); } };
global.XMLHttpRequest = class {
  open(_, url) { this.url = new URL(url); }
  send() {
    asked.push(this.url); const answer = answers[this.url.hostname.split('.')[0]];
    if (!answer) this.onerror(); else { this.status = answer.status || 200; this.responseText = answer.text || JSON.stringify(answer); this.onload(); }
  }
};
const quiet = f => { const log = console.log; console.log = () => {}; try { f(); } finally { console.log = log; } };
const took = () => { const all = [sent, asked]; sent = []; asked = []; return all; };
const save = s => on.webviewclosed({ response: encodeURIComponent(JSON.stringify(s)) });
const TOWNS = { results: [
  { name: 'Sampleton', admin1: 'North', country: 'Exampleland', country_code: 'EX', latitude: 1.23456, longitude: -2.5 },
  { name: 'Sampleton', admin1: 'South', country: 'Exampleland', country_code: 'EX', latitude: 3, longitude: 4 }] };
// A place half an hour off the whole hours, on 4 March 2026 at 10:08. Its hours are 10, 11 and 12, and 11 is the coming one.
const OFFSET = 34200; let now = Date.UTC(2026, 2, 4, 10, 8) - OFFSET * 1000; Date.now = () => now;
const time = ['2026-03-04T10:00', '2026-03-04T11:00', '2026-03-04T12:00'];
const AIR = { utc_offset_seconds: OFFSET, hourly: { time, us_aqi: [1, 29, 3] } };
const FORECAST = { utc_offset_seconds: OFFSET, hourly: { time, temperature_2m: [1, 25.6, 3], apparent_temperature: [1, -0.4, 3], relative_humidity_2m: [1, 80, 3], weather_code: [1, 61, 3],
  wind_speed_10m: [1, 12.4, 3], uv_index: [1, 9.6, 3], precipitation: [1, 0.04, 3], precipitation_probability: [1, 90, 3] },
  daily: { temperature_2m_max: [31.2], temperature_2m_min: [21.8], sunrise: ['2026-03-04T05:41'], sunset: ['2026-03-04T18:12'] } };
const SAID = '26,61,10,29,1,0,80,12,90,31,22,341,1092';

require('../src/pkjs/index');
// Nothing chosen: nothing said, and nothing asked of the internet.
on.ready(); on.appmessage({ payload: { ASK: 1 } });
for (const response of ['', 'CANCELLED', undefined, '%', '{}', '{"cells":"spdaz"}', '{"cells":"spda<z"}', '{"cells":5}']) on.webviewclosed({ response });
assert.deepStrictEqual([took(), store], [[[], []], {}]);
save({ cells: 'spdaow', meters: true, town: 'Sampleton' });
assert.deepStrictEqual(took(), [[{ CELLS: 'spdaow', METERS: 1, LIGHT: 0xFFFFFF }, { WEATHER: '' }], []], 'no weather panel, so nothing goes online');

// A town is looked up once.
answers = { 'geocoding-api': TOWNS, api: FORECAST, 'air-quality-api': AIR };
save({ cells: 'tqupsm', meters: false, town: ' Sampleton, south ' });
let [said, urls] = took();
assert.deepStrictEqual(said, [{ CELLS: 'tqupsm', METERS: 0, LIGHT: 0xFFFFFF }, { WEATHER: '' }, { WEATHER: SAID }]);
assert.deepStrictEqual(urls.map(u => u.hostname), ['geocoding-api.open-meteo.com', 'api.open-meteo.com', 'air-quality-api.open-meteo.com']);
assert.strictEqual(urls[0].searchParams.get('name'), 'Sampleton'); assert.strictEqual(urls[1].searchParams.get('latitude'), '3.00');
on.appmessage({ payload: { ASK: 1 } }); [said, urls] = took();
assert.deepStrictEqual([said, urls.length], [[{ WEATHER: SAID }], 2]);
on.webviewclosed({ response: JSON.stringify({ cells: 'tqupsm', meters: false, town: 'Sampleton, south' }) });  // Already decoded
assert.deepStrictEqual(took()[0], [{ CELLS: 'tqupsm', METERS: 0, LIGHT: 0xFFFFFF }, { WEATHER: SAID }], 'the same town keeps its weather');

// From half past, the coming hour is mostly the next one.
now += 22 * 60000 - 1; on.ready(); assert.deepStrictEqual(took()[0][1], { WEATHER: SAID });
now += 1; on.ready(); assert.deepStrictEqual(took()[0][1], { WEATHER: '3,3,3,3,30,3,3,3,3,31,22,341,1092' });
now += 86400000; on.ready(); assert.deepStrictEqual(took()[0][1], { WEATHER: ',,,,,,,,,31,22,341,1092' }, 'hours of another day are not shown'); now -= 86400000 + 22 * 60000;

// Where the phone is: only asked for if it was ticked and a panel needs it, and never sent exactly.
let spots = 0, spot = { coords: { latitude: -1.23456, longitude: 2.98765 } };
Object.defineProperty(global, 'navigator', { configurable: true, value: { geolocation: { getCurrentPosition: (yes, no) => { spots++; if (spot) yes(spot); else no({ code: 1 }); } } } });
on.ready(); took(); assert.strictEqual(spots, 0);
save({ cells: 'spdaow', meters: false, here: true, town: 'Sampleton, south' }); took(); assert.strictEqual(spots, 0);
save({ cells: 'tqupsm', meters: false, here: true, town: 'Sampleton, south' }); [said, urls] = took();
assert.deepStrictEqual([said.at(-1), spots, urls.length], [{ WEATHER: SAID }, 1, 2]);
for (const u of urls) assert.deepStrictEqual([u.searchParams.get('latitude'), u.searchParams.get('longitude')], ['-1.2', '3.0']);
assert(!/1\.2|3\.0,|2\.9/.test(store.settings.replace('3.00,4.00', '')), 'where the phone is must not be kept');
spot = null; quiet(() => on.ready()); [said, urls] = took(); assert.deepStrictEqual([said.length, urls.length], [1, 0]);
assert(page.html(JSON.parse(store.settings)).includes('did not say where it is'));
save({ cells: 'tqupsm', meters: false, here: false, town: 'Sampleton, south' }); [said, urls] = took();
assert.deepStrictEqual([said, urls.length], [[{ CELLS: 'tqupsm', METERS: 0, LIGHT: 0xFFFFFF }, { WEATHER: '' }, { WEATHER: SAID }], 2], 'back to the town, which is still known');

// The light's colour is a number for the watch. One that isn't known is white.
for (const [light, number] of [['soft green', 0x80FF80], ['as set on the watch', -1], ['plaid', 0xFFFFFF], [undefined, 0xFFFFFF]]) { save({ cells: 'spdaow', light }); assert.strictEqual(took()[0][0].LIGHT, number); }
save({ cells: 'tqupsm', town: 'Sampleton, south' }); took();

// What goes wrong is said on the page, and what is missing is left empty.
answers['air-quality-api'] = null; on.ready();
assert.deepStrictEqual(took()[0][1], { WEATHER: SAID.replace(',29,', ',,') });
answers.api = { status: 500, text: 'oops' }; quiet(() => on.ready()); assert.strictEqual(took()[0].length, 1); assert(JSON.parse(store.settings).place, 'the town is still known');
answers.api = null; quiet(() => on.ready()); took(); assert(page.html(JSON.parse(store.settings)).includes('could not be reached'));
quiet(() => save({ cells: 'tqupsm', meters: false, town: 'Sampleton, East' })); took(); assert(page.html(JSON.parse(store.settings)).includes('no town called Sampleton, East'));
assert.strictEqual(weather.list({}, null, now), ',,,,,,,,,,,,'); assert.strictEqual(weather.choose('Sampleton', []), null); assert.strictEqual(weather.choose('Sampleton, ex', TOWNS.results).admin1, 'North');

// The watch has to know every letter that can be chosen.
const main = fs.readFileSync(path.join(__dirname, '../src/c/main.c'), 'utf8');
assert.deepStrictEqual([...main.matchAll(/case '(\w)': (?:c->name|\{ const)/g)].map(m => m[1]).sort(), page.ALL.replace('-', '').split('').sort());
assert(main.includes(`s_cells[CELLS + 1] = "${page.FIRST.cells}"`));

const chrome = [process.env.CHROME, '/opt/pw-browsers/chromium', '/usr/bin/google-chrome', '/usr/bin/chromium'].find(c => c && fs.existsSync(c));
assert(chrome, 'Chrome is needed for the settings page');
const folder = fs.mkdtempSync(path.join(os.tmpdir(), 'face-')), shots = path.resolve(process.argv[2] || path.join(__dirname, '../build/shots'));
const run = (html, ...what) => {
  const file = path.join(folder, 'page.html'); fs.writeFileSync(file, html);
  return execFileSync(chrome, ['--headless', '--no-sandbox', '--disable-gpu', `--user-data-dir=${folder}/profile`, ...what, 'file://' + file], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'], timeout: 60000 });
};
const nasty = `"><script>x</script> & 'co' 100%`;
store.settings = JSON.stringify({ cells: 'wb-ysp', meters: true, light: 'amber', here: true, town: nasty }); on.showConfiguration(); assert(opened[0].startsWith('data:text/html'));
const dom = run(decodeURIComponent(opened[0].slice(opened[0].indexOf(',') + 1)).replace('</body>', `<script>const said = [answer()]; all[0].value = 'z'; said.push(answer());
  $('first').click(); said.push(answer()); document.title = said.map(s => s.slice(17)).join(' ');</script></body>`), '--dump-dom');
const read = dom.match(/<title>(.*?)<\/title>/)[1].split(' ').map(page.read);
assert.deepStrictEqual(read.map(s => [s.cells, s.meters, s.light, s.here, s.town]), [['wb-ysp', true, 'amber', true, nasty], ['zb-ysp', true, 'amber', true, nasty], ['tqupsm', false, 'white', true, nasty]]);
fs.mkdirSync(shots, { recursive: true });
run(page.html(page.checked({ cells: page.FIRST.cells, town: 'Sampleton', place: { name: 'Sampleton, South, Exampleland', at: '3.00,4.00' } })), `--screenshot=${shots}/settings.png`, '--window-size=500,1000', '--force-device-scale-factor=2');
fs.rmSync(folder, { recursive: true, force: true });
console.log('settings: all passed');
