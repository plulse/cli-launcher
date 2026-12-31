// Runs in the Pebble app on the phone. It opens the settings page, remembers the choice and tells the watch.
// The page is inside this program, so nothing goes online.
var page = require('./page');

function kept() { return page.checked(localStorage.getItem('panels')) || page.FIRST; }

function tell() {
  Pebble.sendAppMessage({ PANELS: kept() }, function () {}, function () { console.log('the watch did not hear which panels to show'); });
}

// Also when the face opens, in case the watch was out of reach when something was chosen.
Pebble.addEventListener('ready', function () { if (localStorage.getItem('panels')) tell(); });
Pebble.addEventListener('showConfiguration', function () { Pebble.openURL('data:text/html;charset=utf-8,' + encodeURIComponent(page.html(kept()))); });
Pebble.addEventListener('webviewclosed', function (e) {
  var panels = page.checked(e && e.response);
  if (!panels) return;  // Closed without saving.
  localStorage.setItem('panels', panels);
  tell();
});
