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
var FIRST = { cells: 'tqupsm', meters: false, light: 'white', here: false, town: '', place: null, problem: '' };

function letters(groups) { return groups.map(function (g) { return g[1].map(function (p) { return p[0]; }).join(''); }).join(''); }
var ALL = letters(PANELS), WEATHER = letters(PANELS.slice(0, 1));

function light(s) { return LIGHTS.filter(function (l) { return l[0] === s.light; })[0][1]; }

function needsWeather(cells) { return cells.split('').some(function (c) { return WEATHER.indexOf(c) >= 0; }); }

// Settings that can be trusted, or null.
function checked(s) {
  if (!s || typeof s.cells !== 'string' || s.cells.length !== FIRST.cells.length || !s.cells.split('').every(function (c) { return ALL.indexOf(c) >= 0; })) return null;
  var place = s.place && /^-?\d+\.\d\d,-?\d+\.\d\d$/.test(s.place.at) ? { name: String(s.place.name), at: s.place.at } : null;
  var known = LIGHTS.some(function (l) { return l[0] === s.light; });
  return { cells: s.cells, meters: s.meters === true, light: known ? s.light : FIRST.light, here: s.here === true, town: String(s.town || '').trim().slice(0, 80), place: place, problem: String(s.problem || '') };
}

// What the page said when it closed. Some versions of the Pebble app have already decoded it.
function read(answer) {
  if (!answer) return null;
  try { return checked(JSON.parse(decodeURIComponent(answer))); } catch (e) { /* Tried as it is. */ }
  try { return checked(JSON.parse(answer)); } catch (e) { return null; }
}

function safe(text) { return text.replace(/[&<>"']/g, function (c) { return '&#' + c.charCodeAt(0) + ';'; }); }

function html(s) {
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
    'select,input[type=text],#clock,button{width:100%;min-height:52px;padding:0 8px;border:1px solid var(--dark);border-radius:0;background:#000;color:var(--fg);font:inherit}' +
    '#watch select{grid-column:span 2;font-size:14px;text-overflow:ellipsis}#clock{grid-column:1/-1;display:grid;place-items:center;padding:12px;color:var(--dim)}#clock b{font-size:44px;line-height:1.1}' +
    'h2{margin:24px 0 8px;font-size:16px;font-weight:400;color:var(--dim)}p{color:var(--dim);margin:8px 0}' +
    'label.tick{display:flex;gap:10px;align-items:center;min-height:52px}input[type=checkbox]{width:22px;height:22px;accent-color:var(--fg)}' +
    'div.row{display:flex;gap:12px;margin-top:24px}#save{background:var(--dark);color:var(--hi)}:focus-visible{outline:1px solid var(--fg)}a{color:var(--fg)}input:disabled{opacity:.4}' +
    '</style></head><body><h2>panels</h2><div id="watch">' + boxes + '</div>' +
    '<label class="tick"><input type="checkbox" id="meters"' + (s.meters ? ' checked' : '') + '>a meter under each number</label>' +
    '<h2><label for="light">colour of the light</label></h2><select id="light">' + LIGHTS.map(function (l) { return '<option' + (l[0] === s.light ? ' selected' : '') + '>' + l[0] + '</option>'; }).join('') + '</select>' +
    '<h2>weather for</h2><label class="tick"><input type="checkbox" id="here"' + (s.here ? ' checked' : '') + '>where I am</label>' +
    '<p><label for="town">or a town</label></p><input type="text" id="town" maxlength="80" autocomplete="off" placeholder="town, or town, state" value="' + safe(s.town) + '">' +
    '<p>' + safe(found) + '</p>' +
    '<p>Weather by <a href="https://open-meteo.com/">Open-Meteo</a>. It is sent the town, or where you are to about 11 km, never the exact spot.</p>' +
    '<div class="row"><button id="first">as it came</button><button id="save">save</button></div><script>' +
    'var all=[].slice.call(document.querySelectorAll("#watch select")),$=function(i){return document.getElementById(i)};' +
    'function answer(){return "pebblejs://close#"+encodeURIComponent(JSON.stringify({cells:all.map(function(s){return s.value}).join(""),meters:$("meters").checked,light:$("light").value,here:$("here").checked,town:$("town").value}))}' +
    '$("first").onclick=function(){all.forEach(function(s,i){s.value="' + FIRST.cells + '"[i]});$("meters").checked=false;$("light").value="' + FIRST.light + '"};' +
    '$("here").onchange=function(){$("town").disabled=$("here").checked};$("here").onchange();' +
    '$("save").onclick=function(){location.href=answer()};' +
    '</script></body></html>';
}

module.exports = { ALL: ALL, FIRST: FIRST, checked: checked, read: read, needsWeather: needsWeather, light: light, html: html };
