// The settings page: the watch as it is laid out, with a list to choose from in each panel, and where the weather is for.

// The letters are the same in src/c/main.c.
var PANELS = [
  ['weather, next hour', [['t', 'weather'], ['f', 'feels like'], ['k', 'high and low today'], ['u', 'UV'], ['q', 'air quality'],
    ['m', 'rain'], ['j', 'chance of rain'], ['g', 'wind'], ['h', 'humidity'], ['x', 'sunrise, sunset']]],
  ['you, from Pebble Health', [['s', 'steps'], ['v', 'steps, % of usual'], ['p', 'pulse'], ['i', 'lowest pulse'], ['d', 'distance'], ['a', 'time moving'],
    ['c', 'energy burned'], ['z', 'sleep'], ['r', 'deep sleep']]],
  ['the rest', [['o', 'moon'], ['b', 'watch battery'], ['w', 'week number'], ['y', 'day of the year'], ['-', 'empty']]]
];
// The colour of the watch's light: red, green and blue, or -1 for the one set on the watch. The face is green, so a red or blue light would hide it.
var LIGHTS = [['white', 0xFFFFFF], ['soft green', 0x80FF80], ['cyan', 0x80FFFF], ['amber', 0xFFC060], ['pink', 0xFFA0FF], ['as set on the watch', -1]];
// Red, green and blue, from 0 to 3 each, as the watch has them. In src/c/main.c they are one number.
var COLOURS = [['green', 12], ['light green', 46], ['white', 63], ['grey', 42], ['yellow', 60], ['orange', 56], ['red', 48], ['pink', 55], ['purple', 39], ['light blue', 27], ['cyan', 15]];
var PARTS = ['borders', 'titles', 'text', 'clock'];
var BACKS = ['black', 'green', 'colour'];  // The same as in CLI Launcher
var DOTS = 200 * 228, LETTERS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_';
var FIRST = { cells: 'tqupsm', meters: false, light: 'white', colours: [12, 12, 63, 12], hours: 0, back: 'black', bright: 50, here: false, town: '', place: null, problem: '' };

function letters(groups) { return groups.map(function (g) { return g[1].map(function (p) { return p[0]; }).join(''); }).join(''); }
var ALL = letters(PANELS), WEATHER = letters(PANELS.slice(0, 1));

function light(s) { return LIGHTS.filter(function (l) { return l[0] === s.light; })[0][1]; }

function colours(s) { return s.colours.reduce(function (all, c, i) { return all + c * Math.pow(64, i); }, 0); }

function needsWeather(cells) { return cells.split('').some(function (c) { return WEATHER.indexOf(c) >= 0; }); }

// Settings that can be trusted, or null.
function checked(s) {
  if (!s || typeof s.cells !== 'string' || s.cells.length !== FIRST.cells.length || !s.cells.split('').every(function (c) { return ALL.indexOf(c) >= 0; })) return null;
  var place = s.place && /^-?\d+\.\d\d,-?\d+\.\d\d$/.test(s.place.at) ? { name: String(s.place.name), at: s.place.at } : null;
  var known = LIGHTS.some(function (l) { return l[0] === s.light; });
  return { cells: s.cells, meters: s.meters === true, light: known ? s.light : FIRST.light,
    colours: FIRST.colours.map(function (c, i) { var is = (s.colours || [])[i]; return COLOURS.some(function (k) { return k[1] === is; }) ? is : c; }),
    hours: s.hours === 24 || s.hours === 12 ? s.hours : 0, back: BACKS.indexOf(s.back) < 0 ? FIRST.back : s.back,
    bright: s.bright >= 10 && s.bright <= 100 ? Math.round(s.bright) : FIRST.bright, here: s.here === true, town: String(s.town || '').trim().slice(0, 80), place: place, problem: String(s.problem || '') };
}

// What the page said when it closed. Some versions of the Pebble app have already decoded it.
function read(answer) {
  var said = null;
  if (!answer) return null;
  try { said = JSON.parse(decodeURIComponent(answer)); } catch (e) { try { said = JSON.parse(answer); } catch (f) { return null; } }
  var s = said && checked(said);
  if (s && typeof said.dots === 'string' && said.dots.length === DOTS && /^[\w-]*$/.test(said.dots)) s.dots = said.dots;
  if (s && s.dots && photo(said.photo)) s.photo = said.photo;
  return s;
}

function photo(p) { return typeof p === 'string' && p.length < 200000 && /^data:image\/jpeg;base64,[A-Za-z0-9+\/=]+$/.test(p) ? p : ''; }

function safe(text) { return text.replace(/[&<>"']/g, function (c) { return '&#' + c.charCodeAt(0) + ';'; }); }

function options(all, chosen) {
  return all.map(function (o) { return '<option value="' + o[1] + '"' + (o[1] === chosen ? ' selected' : '') + '>' + o[0] + '</option>'; }).join('');
}

// Runs in the page. Cuts the picture to the watch's shape, and gives each dot the nearest of the watch's 64 colours,
// with what is left over shared out among the dots beside it. Green and brightness work as in CLI Launcher.
function paint(picture, canvas, green, bright, letters) {
  var W = canvas.width, H = canvas.height, c = canvas.getContext('2d'), k = Math.max(W / picture.width, H / picture.height), said = '';
  c.fillStyle = '#000'; c.fillRect(0, 0, W, H);
  c.drawImage(picture, (W - picture.width * k) / 2, (H - picture.height * k) / 2, picture.width * k, picture.height * k);
  var all = c.getImageData(0, 0, W, H), d = all.data, v = new Float32Array(W * H * 3), i, j, x, y;
  for (i = 0; i < W * H; i++) {
    var r = d[i * 4], g = d[i * 4 + 1], b = d[i * 4 + 2], l = .299 * r + .587 * g + .114 * b;
    v[i * 3] = (green ? 0 : r) * bright / 100; v[i * 3 + 1] = (green ? l : g) * bright / 100; v[i * 3 + 2] = (green ? 0 : b) * bright / 100;
  }
  for (y = 0; y < H; y++) for (x = 0; x < W; x++) {
    i = y * W + x; var n = 0;
    for (j = 0; j < 3; j++) {
      var was = v[i * 3 + j], is = Math.max(0, Math.min(3, Math.round(was / 85))), left = (was - is * 85) / 16;
      n = n * 4 + is; d[i * 4 + j] = is * 85;
      if (x + 1 < W) v[i * 3 + 3 + j] += left * 7;
      if (y + 1 < H) { if (x) v[(i + W) * 3 - 3 + j] += left * 3; v[(i + W) * 3 + j] += left * 5; if (x + 1 < W) v[(i + W) * 3 + 3 + j] += left; }
    }
    said += letters[n];
  }
  c.putImageData(all, 0, 0);
  return said;
}

// Also runs in the page.
function work(FIRST, LETTERS, kept) {
  var $ = function (i) { return document.getElementById(i); }, all = [].slice.call(document.querySelectorAll('#watch select')), tints = [].slice.call(document.querySelectorAll('.tint'));
  var chosen = '', dots = '', picture = null, back = $('back'), bright = $('bright'), canvas = $('picture');
  function look() {
    var on = back.value !== 'black';
    dots = on && picture ? paint(picture, canvas, back.value === 'green', +bright.value, LETTERS) : '';
    canvas.hidden = !dots; $('pictured').hidden = !on; $('percent').textContent = bright.value + '%';
  }
  function open(url, done) { var p = new Image(); p.onload = function () { done(p); }; p.onerror = function () { $('said').textContent = 'That picture could not be read.'; }; p.src = url; }
  function use(url) { open(url, function (p) { picture = p; look(); }); }
  window.answer = function () {
    var s = { cells: all.map(function (c) { return c.value; }).join(''), meters: $('meters').checked, light: $('light').value, colours: tints.map(function (c) { return +c.value; }),
      hours: +$('hours').value, back: back.value, bright: +bright.value, here: $('here').checked, town: $('town').value };
    if (dots) { s.dots = dots; if (chosen) s.photo = chosen; }
    return 'pebblejs://close#' + encodeURIComponent(JSON.stringify(s));
  };
  $('file').onchange = function () {
    var file = $('file').files[0], r = new FileReader();
    if (!file) return;
    $('said').textContent = '';
    // A small copy of it is what stays on the phone.
    r.onload = function () { open(r.result, function (p) {
      var c = document.createElement('canvas'), k = Math.max(200 / p.width, 228 / p.height); c.width = 200; c.height = 228;
      c.getContext('2d').drawImage(p, (200 - p.width * k) / 2, (228 - p.height * k) / 2, p.width * k, p.height * k);
      chosen = c.toDataURL('image/jpeg', .9); use(chosen);
    }); };
    r.readAsDataURL(file);
  };
  back.onchange = bright.oninput = look;
  $('first').onclick = function () {
    all.forEach(function (c, i) { c.value = FIRST.cells[i]; }); tints.forEach(function (c, i) { c.value = FIRST.colours[i]; });
    $('meters').checked = false; $('light').value = FIRST.light; $('hours').value = FIRST.hours; back.value = FIRST.back; bright.value = FIRST.bright; look();
  };
  ($('here').onchange = function () { $('town').disabled = $('here').checked; })();
  $('save').onclick = function () {
    if (back.value !== 'black' && !dots) { $('said').textContent = 'Choose a picture first, or black.'; $('said').scrollIntoView({ block: 'center' }); return; }
    location.href = window.answer();
  };
  look(); if (kept) use(kept);
}

function html(s, kept) {
  var boxes = s.cells.split('').map(function (chosen, i) {
    return (i === 3 ? '<div id="clock"><b>10:08</b></div>' : '') + '<select aria-label="panel ' + (i + 1) + '">' + PANELS.map(function (g) {
      return '<optgroup label="' + g[0] + '">' + g[1].map(function (p) {
        return '<option value="' + p[0] + '"' + (p[0] === chosen ? ' selected' : '') + '>' + p[1] + '</option>';
      }).join('') + '</optgroup>';
    }).join('') + '</select>';
  }).join('');
  var found = !s.here && !s.town ? 'Without one of these there is no weather, and nothing goes online.' : s.problem ? 'Last time: ' + s.problem + '.' : s.here ? 'Using where you are.' : s.place ? 'Found: ' + s.place.name + '.' : 'Not looked up yet.';
  return '<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>CLI Face</title><style>' +
    ':root{--fg:#00EB46;--dim:#00962D;--dark:#005F1E;--hi:#C8FFD5;color-scheme:dark}' +
    '*{box-sizing:border-box}body{margin:0 auto;max-width:480px;padding:20px 16px;background:#000;color:var(--fg);font:16px/1.4 Hack,"DejaVu Sans Mono",monospace}' +
    '#watch{display:grid;grid-template-columns:repeat(6,minmax(0,1fr));gap:8px;margin-top:8px}' +
    'select,input[type=text],.file,#clock,button{width:100%;min-height:52px;padding:0 8px;border:1px solid var(--dark);border-radius:0;background:#000;color:var(--fg);font:inherit}' +
    '#watch select{grid-column:span 2;font-size:14px;text-overflow:ellipsis}#clock{grid-column:1/-1;display:grid;place-items:center;padding:12px;color:var(--dim)}#clock b{font-size:44px;line-height:1.1}' +
    'h2{margin:24px 0 8px;font-size:16px;font-weight:400;color:var(--dim)}p{color:var(--dim);margin:8px 0}' +
    'label.tick{display:flex;gap:10px;align-items:center;min-height:52px}input[type=checkbox]{width:22px;height:22px;accent-color:var(--fg)}' +
    'div.row{display:flex;gap:12px;margin-top:24px}#save{background:var(--dark);color:var(--hi)}:focus-visible{outline:1px solid var(--fg)}a{color:var(--fg)}input:disabled{opacity:.4}[hidden]{display:none!important}' +
    '.two{display:grid;grid-template-columns:1fr 1fr;gap:8px}.two label{color:var(--dim)}.file{display:grid;place-items:center;cursor:pointer}#file{position:absolute;opacity:0;width:1px;height:1px}#file:focus-visible+.file{outline:1px solid var(--fg)}' +
    'canvas{display:block;margin:12px auto 0;border:1px solid var(--dark);image-rendering:pixelated}input[type=range]{width:100%;min-height:52px;accent-color:var(--fg)}' +
    '</style></head><body><h2>panels</h2><div id="watch">' + boxes + '</div>' +
    '<label class="tick"><input type="checkbox" id="meters"' + (s.meters ? ' checked' : '') + '>a meter under each number</label>' +
    '<h2>colours</h2><div class="two">' + PARTS.map(function (p, i) { return '<label>' + p + '<select class="tint">' + options(COLOURS, s.colours[i]) + '</select></label>'; }).join('') + '</div>' +
    '<h2><label for="hours">hours</label></h2><select id="hours">' + options([['as the watch is set', 0], ['24 hour', 24], ['12 hour', 12]], s.hours) + '</select>' +
    '<h2><label for="back">background</label></h2><select id="back">' + options(BACKS.map(function (b) { return [b === 'black' ? b : 'a picture, in ' + b, b]; }), s.back) + '</select>' +
    '<div id="pictured"><canvas id="picture" width="200" height="228"></canvas><p><input type="file" id="file" accept="image/*"><label class="file" for="file">choose a picture</label></p>' +
    '<label>brightness <span id="percent"></span><input type="range" id="bright" min="10" max="100" step="5" value="' + s.bright + '"></label>' +
    '<p>The picture stays on your phone and watch. A new one takes a little while to reach the watch.</p></div><p id="said" role="status"></p>' +
    '<h2><label for="light">colour of the light</label></h2><select id="light">' + LIGHTS.map(function (l) { return '<option' + (l[0] === s.light ? ' selected' : '') + '>' + l[0] + '</option>'; }).join('') + '</select>' +
    '<h2>weather for</h2><label class="tick"><input type="checkbox" id="here"' + (s.here ? ' checked' : '') + '>where I am</label>' +
    '<p><label for="town">or a town</label></p><input type="text" id="town" maxlength="80" autocomplete="off" placeholder="town, or town, state" value="' + safe(s.town) + '">' +
    '<p>' + safe(found) + '</p>' +
    '<p>Weather by <a href="https://open-meteo.com/">Open-Meteo</a>. It is sent the town, or where you are to about 11 km, never the exact spot.</p>' +
    '<div class="row"><button id="first">as it came</button><button id="save">save</button></div><script>' +
    paint + work + 'work(' + JSON.stringify(FIRST) + ',"' + LETTERS + '","' + photo(kept) + '")' +
    '</script></body></html>';
}

module.exports = { ALL: ALL, FIRST: FIRST, checked: checked, read: read, needsWeather: needsWeather, light: light, colours: colours, DOTS: DOTS, LETTERS: LETTERS, html: html };
