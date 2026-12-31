// Runs in the Pebble app on the phone. It opens the settings page, remembers the choice, and tells the watch that and the weather.
// Without a town or "where I am", or without a weather panel, nothing goes online.
var page = require('./page'), weather = require('./weather');

function kept() { try { return page.checked(JSON.parse(localStorage.getItem('settings'))) || page.FIRST; } catch (e) { return page.FIRST; } }
function keep(settings) { localStorage.setItem('settings', JSON.stringify(settings)); }

function say(message) { Pebble.sendAppMessage(message, function () {}, function () { console.log('the watch did not hear ' + JSON.stringify(message)); }); }
function tell() { var s = kept(); say({ CELLS: s.cells, METERS: s.meters ? 1 : 0, LIGHT: page.light(s) }); }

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
Pebble.addEventListener('appmessage', function (e) { if (e.payload && e.payload.ASK) fetch_weather(); });
Pebble.addEventListener('showConfiguration', function () { Pebble.openURL('data:text/html;charset=utf-8,' + encodeURIComponent(page.html(kept()))); });
Pebble.addEventListener('webviewclosed', function (e) {
  var chosen = page.read(e && e.response), before = kept();
  if (!chosen) return;  // Closed without saving.
  if (chosen.town === before.town) chosen.place = before.place;
  if (source(chosen) === source(before)) chosen.problem = before.problem;
  keep(chosen);
  tell();
  // The old place's weather must not stay under the new one.
  if (source(chosen) !== source(before)) say({ WEATHER: '' });
  fetch_weather();
});
