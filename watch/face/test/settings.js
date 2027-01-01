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
const told = (CELLS, METERS) => ({ CELLS, METERS, LIGHT: 0xFFFFFF, COLOURS: 12 + 12 * 64 + 63 * 4096 + 12 * 262144, HOURS: 0, PICTURE: 0 });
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
assert.deepStrictEqual(took(), [[told('spdaow', 1), { WEATHER: '' }], []], 'no weather panel, so nothing goes online');

// A town is looked up once.
answers = { 'geocoding-api': TOWNS, api: FORECAST, 'air-quality-api': AIR };
save({ cells: 'tqupsm', meters: false, town: ' Sampleton, south ' });
let [said, urls] = took();
assert.deepStrictEqual(said, [told('tqupsm', 0), { WEATHER: '' }, { WEATHER: SAID }]);
assert.deepStrictEqual(urls.map(u => u.hostname), ['geocoding-api.open-meteo.com', 'api.open-meteo.com', 'air-quality-api.open-meteo.com']);
assert.strictEqual(urls[0].searchParams.get('name'), 'Sampleton'); assert.strictEqual(urls[1].searchParams.get('latitude'), '3.00');
on.appmessage({ payload: { ASK: 1 } }); [said, urls] = took();
assert.deepStrictEqual([said, urls.length], [[{ WEATHER: SAID }], 2]);
on.webviewclosed({ response: JSON.stringify({ cells: 'tqupsm', meters: false, town: 'Sampleton, south' }) });  // Already decoded
assert.deepStrictEqual(took()[0], [told('tqupsm', 0), { WEATHER: SAID }], 'the same town keeps its weather');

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
assert.deepStrictEqual([said, urls.length], [[told('tqupsm', 0), { WEATHER: '' }, { WEATHER: SAID }], 2], 'back to the town, which is still known');

// The light's colour is a number for the watch. One that isn't known is white.
for (const [light, number] of [['soft green', 0x80FF80], ['as set on the watch', -1], ['plaid', 0xFFFFFF], [undefined, 0xFFFFFF]]) { save({ cells: 'spdaow', light }); assert.strictEqual(took()[0][0].LIGHT, number); }
// Colours and hours too: what isn't known is as it came.
save({ cells: 'spdaow', colours: [15, 5, '63', 48], hours: 24 }); let [first] = took()[0]; assert.deepStrictEqual([first.COLOURS, first.HOURS], [15 + 12 * 64 + 63 * 4096 + 48 * 262144, 24]);
save({ cells: 'spdaow', hours: 13, back: 'green' }); [first] = took()[0]; assert.deepStrictEqual([first.HOURS, first.PICTURE], [0, 0], 'no picture was chosen yet');
on.appmessage({ payload: { WANT: 0 } }); assert.strictEqual(took()[0][0].PICTURE, 0, 'without a picture there are no parts');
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
  return execFileSync(chrome, ['--headless', '--no-sandbox', '--virtual-time-budget=5000', '--disable-gpu', `--user-data-dir=${folder}/profile`, ...what, 'file://' + file], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'], timeout: 60000 });
};
const nasty = `"><script>x</script> & 'co' 100%`;
store.settings = JSON.stringify({ cells: 'wb-ysp', meters: true, light: 'amber', here: true, town: nasty }); on.showConfiguration(); assert(opened[0].startsWith('data:text/html'));
const shown = url => decodeURIComponent(url.slice(url.indexOf(',') + 1));
// Runs something in the page, and gives back every answer that it says.
const answers_of = (html, script) => run(html.replace('</body>', `<pre id="told"></pre><script>const all = [].slice.call(document.querySelectorAll('#watch select')), $ = i => document.getElementById(i),
  say = () => { $('told').textContent += answer().slice(17) + ' '; }; ${script}</script></body>`), '--dump-dom').match(/<pre id="told">(.*?) ?<\/pre>/)[1].split(' ').map(page.read);
let read = answers_of(shown(opened[0]), "say(); all[0].value = 'z'; $('hours').value = 24; document.querySelector('.tint').value = 15; say(); $('first').click(); say();");
assert.deepStrictEqual(read.map(s => [s.cells, s.meters, s.light, s.here, s.town, s.hours, s.colours[0]]),
  [['wb-ysp', true, 'amber', true, nasty, 0, 12], ['zb-ysp', true, 'amber', true, nasty, 24, 15], ['tqupsm', false, 'white', true, nasty, 0, 12]]);

// A picture is chosen from a file, twice as wide as the watch: sky over land, with a sun in the middle. Its outer parts are cut away.
const CHOOSE = `const c = document.createElement('canvas'), g = c.getContext('2d'); c.width = 800; c.height = 456;
  const sky = g.createLinearGradient(0, 0, 0, 300); sky.addColorStop(0, '#103080'); sky.addColorStop(1, '#ffa040'); g.fillStyle = sky; g.fillRect(0, 0, 800, 456);
  g.fillStyle = '#fff080'; g.beginPath(); g.arc(400, 228, 70, 0, 7); g.fill(); g.fillStyle = '#184018'; g.fillRect(0, 320, 800, 136); g.fillStyle = '#ff0000'; g.fillRect(0, 0, 150, 456);
  c.toBlob(b => { const d = new DataTransfer(); d.items.add(new File([b], 'a.png')); $('file').files = d.files; $('file').onchange(); });`;
read = answers_of(page.html(page.FIRST), `$('back').value = 'colour'; $('back').onchange(); $('save').click(); say(); ${CHOOSE}
  setTimeout(() => { say(); $('bright').value = 100; $('bright').oninput(); say(); $('back').value = 'green'; $('back').onchange(); say(); $('back').value = 'black'; $('back').onchange(); say(); }, 2000);`);
const many = s => new Set(s.dots), bits = c => page.LETTERS.indexOf(c);
assert.deepStrictEqual(read.map(s => [s.back, s.bright, !!s.dots, !!s.photo]), [['colour', 50, false, false], ['colour', 50, true, true], ['colour', 100, true, true], ['green', 100, true, true], ['black', 100, false, false]]);
assert([...many(read[3])].every(c => (bits(c) & 0b110011) === 0), 'green is only green'); assert(many(read[2]).size > 8); assert([...many(read[1])].every(c => [bits(c) >> 4, bits(c) >> 2 & 3, bits(c) & 3].every(n => n < 3)), 'half as bright');
assert(!read[2].dots.slice(0, 200).includes(page.LETTERS[48]), 'the red edge should be cut away');
for (const bad of ['x'.repeat(page.DOTS - 1), '<'.repeat(page.DOTS), 5]) assert(!page.read(JSON.stringify({ cells: 'tqupsm', dots: bad })).dots);

// The watch asks for it part by part, and it arrives whole. It stays on the phone for the next time.
const made = read[1]; answers = {}; save({ ...made, here: false, town: '' }); [first] = took()[0]; assert(first.PICTURE > 0); let got = [];
while (got.length < page.DOTS) { on.appmessage({ payload: { WANT: got.length } }); const [part] = took()[0]; assert.deepStrictEqual([part.PICTURE, part.AT], [first.PICTURE, got.length]); got.push(...part.PART); }
assert.strictEqual(got.length, page.DOTS); assert(got.every((n, i) => n === 192 + bits(made.dots[i])));
on.appmessage({ payload: { WANT: page.DOTS } }); assert.strictEqual(took()[0][0].PICTURE, first.PICTURE);
assert(store.settings.length < 1000, 'the picture is kept apart from the settings'); opened = []; on.showConfiguration();
[read] = answers_of(shown(opened[0]), 'setTimeout(say, 1500);'); assert.strictEqual(read.dots, made.dots, 'opened again, it is the same picture'); assert(!read.photo);
save({ cells: 'tqupsm', back: 'black' }); assert.strictEqual(took()[0][0].PICTURE, 0);
fs.mkdirSync(shots, { recursive: true });
run(page.html(page.checked({ cells: page.FIRST.cells, town: 'Sampleton', place: { name: 'Sampleton, South, Exampleland', at: '3.00,4.00' } })), `--screenshot=${shots}/settings.png`, '--window-size=500,1750', '--force-device-scale-factor=2');
run(page.html(page.checked({ ...made, colours: [15, 63, 60, 46] }), store.photo), `--screenshot=${shots}/settings-picture.png`, '--window-size=500,2150', '--force-device-scale-factor=2');
fs.writeFileSync(path.join(shots, '../picture.bin'), Buffer.from(got));  // For test/emulator.py
fs.rmSync(folder, { recursive: true, force: true });
console.log('settings: all passed');
