// Runs in the Pebble app on the phone. It opens the settings page, remembers the choice, and tells the watch that and the weather.
// Without a town or "where I am", or without a weather panel, nothing goes online.
var page = require('./page'), weather = require('./weather');

function kept() { try { return page.checked(JSON.parse(localStorage.getItem('settings'))) || page.FIRST; } catch (e) { return page.FIRST; } }
function keep(settings) { localStorage.setItem('settings', JSON.stringify(settings)); }

function say(message) { Pebble.sendAppMessage(message, function () {}, function () { console.log('the watch did not hear ' + JSON.stringify(message)); }); }
function tell() {
  var s = kept();
  say({ CELLS: s.cells, METERS: s.meters ? 1 : 0, LIGHT: page.light(s), COLOURS: page.colours(s), HOURS: s.hours, PICTURE: picture(s) });
}

// The picture for the watch, as a letter for each dot, and a number that changes with it. 0 is none.
function dots() { return localStorage.getItem('dots') || ''; }
function picture(s) {
  var all = s.back === 'black' ? '' : dots(), n = 7;
  for (var i = 0; i < all.length; i++) n = (n * 31 + all.charCodeAt(i)) % 2147483647;
  return all ? n || 1 : 0;
}
var PART = 2048;
function send_part(at) {
  var s = kept(), is = picture(s);
  if (!is || !(at >= 0) || at >= page.DOTS) { tell(); return; }
  say({ PICTURE: is, AT: at, PART: dots().slice(at, at + PART).split('').map(function (c) { return 192 + page.LETTERS.indexOf(c); }) });
}

// Where the weather is for, or nothing.
function source(s) { return s.here ? 'here' : s.town && 'in ' + s.town; }

var busy = false;
function fetch_weather() {
  var s = kept();
  if (busy || !source(s) || !page.needsWeather(s.cells)) return;
  busy = true;
  weather.get(s, function (error, place, list) {
    busy = false;
    var now = kept();
    if (source(now) !== source(s)) { fetch_weather(); return; }  // Another place was chosen meanwhile.
    now.place = place || null;
    now.problem = error || '';
    keep(now);
    if (list) say({ WEATHER: list }); else console.log('no weather: ' + error);
  });
}

// Also when the face opens, in case the watch was out of reach when something was chosen.
Pebble.addEventListener('ready', function () { if (localStorage.getItem('settings')) tell(); fetch_weather(); });
Pebble.addEventListener('appmessage', function (e) {
  var said = e.payload || {};
  if (said.ASK) fetch_weather();
  if (said.WANT !== undefined) send_part(said.WANT);
});
Pebble.addEventListener('showConfiguration', function () { Pebble.openURL('data:text/html;charset=utf-8,' + encodeURIComponent(page.html(kept(), localStorage.getItem('photo')))); });
Pebble.addEventListener('webviewclosed', function (e) {
  var chosen = page.read(e && e.response), before = kept();
  if (!chosen) return;  // Closed without saving.
  if (chosen.town === before.town) chosen.place = before.place;
  if (source(chosen) === source(before)) chosen.problem = before.problem;
  // The picture as it was chosen stays on the phone, so that its colours and brightness can still be changed.
  if (chosen.photo) localStorage.setItem('photo', chosen.photo);
  if (chosen.dots) localStorage.setItem('dots', chosen.dots);
  delete chosen.photo; delete chosen.dots;
  keep(chosen);
  tell();
  // The old place's weather must not stay under the new one.
  if (source(chosen) !== source(before)) say({ WEATHER: '' });
  fetch_weather();
});
