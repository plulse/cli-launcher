// The weather of the coming hour, from Open-Meteo (https://open-meteo.com, CC BY 4.0). It needs no account.
// For a town it is sent the town's name once, and after that the town's own coordinates.
// For where the phone is, it is sent that to a tenth of a degree, which is about 11 km. Nothing keeps it.

function load(url, done) {
  var r = new XMLHttpRequest(), over = false;
  function end(error, data) { if (!over) { over = true; done(error, data); } }
  r.onload = function () {
    var data = null;
    try { data = JSON.parse(r.responseText); } catch (e) { /* Said below. */ }
    if (r.status === 200 && data) end(null, data); else end('the weather service answered ' + r.status);
  };
  r.onerror = r.ontimeout = function () { end('the weather service could not be reached'); };
  r.open('GET', url);
  r.timeout = 20000;
  r.send();
}

function has(text, part) { return String(text || '').toLowerCase().indexOf(part) === 0; }

// "Springfield" is the best known one, and "Springfield, Illinois" or "Springfield, Australia" the one there.
function choose(town, results) {
  var parts = town.toLowerCase().split(',').map(function (p) { return p.trim(); }).filter(Boolean).slice(1);
  return (results || []).filter(function (r) {
    return parts.every(function (p) { return has(r.admin1, p) || has(r.admin2, p) || has(r.country, p) || String(r.country_code).toLowerCase() === p; });
  })[0] || null;
}

function find(town, done) {
  load('https://geocoding-api.open-meteo.com/v1/search?count=50&language=en&format=json&name=' + encodeURIComponent(town.split(',')[0].trim()), function (error, data) {
    if (error) { done(error); return; }
    var r = choose(town, data.results);
    if (!r) { done('no town called ' + town); return; }
    done(null, { name: [r.name, r.admin1, r.country].filter(Boolean).join(', '), at: r.latitude.toFixed(2) + ',' + r.longitude.toFixed(2) });
  });
}

function here(done) {
  var asked = typeof navigator !== 'undefined' && navigator.geolocation;
  if (!asked) { done('the phone did not say where it is'); return; }
  asked.getCurrentPosition(function (p) { done(null, p.coords.latitude.toFixed(1) + ',' + p.coords.longitude.toFixed(1)); },
    function () { done('the phone did not say where it is'); }, { maximumAge: 600000, timeout: 15000 });
}

function whole(value, times) { return typeof value === 'number' && isFinite(value) ? String(Math.round(value * (times || 1))) : ''; }
function minutes(time) { var m = /T(\d\d):(\d\d)/.exec(time || ''); return m ? String(m[1] * 60 + +m[2]) : ''; }

// What is said of the coming hour. The service names an hour by its end: its rain is what fell in the hour before.
// So at 10:08 that is the one of 11:00, and from 10:30 the one of 12:00, by the clock of the place.
function coming(data, name, now) {
  var hourly = (data || {}).hourly || {}, HOUR = 3600000, there = now + (data || {}).utc_offset_seconds * 1000;
  if (!hourly.time || !isFinite(there)) return undefined;
  var i = hourly.time.indexOf(new Date((Math.floor(there / HOUR + 0.5) + 1) * HOUR).toISOString().slice(0, 16));
  return i < 0 ? undefined : (hourly[name] || [])[i];
}

// In the order of src/c/main.c. What is missing is left empty. The highest, the lowest and the sun are for today.
function list(forecast, air, now) {
  var daily = forecast.daily || {};
  function hour(name) { return coming(forecast, name, now); }
  function day(name) { return (daily[name] || [])[0]; }
  // A little rain must not become none.
  var rain = hour('precipitation'), tenths = rain > 0 && rain < 0.1 ? '1' : whole(rain, 10);
  return [whole(hour('temperature_2m')), whole(hour('weather_code')), whole(hour('uv_index')), whole(coming(air, 'us_aqi', now)), tenths,
    whole(hour('apparent_temperature')), whole(hour('relative_humidity_2m')), whole(hour('wind_speed_10m')), whole(hour('precipitation_probability')),
    whole(day('temperature_2m_max')), whole(day('temperature_2m_min')), minutes(day('sunrise')), minutes(day('sunset'))].join(',');
}

// done(error, place, list). A town's place is kept, so that it is only looked up once.
function get(s, done) {
  if (s.here) here(function (error, at) { if (error) done(error, s.place); else ask(at, s.place, done); });
  else if (s.place) ask(s.place.at, s.place, done);
  else find(s.town, function (error, found) { if (error) done(error); else ask(found.at, found, done); });
}

function ask(where_at, place, done) {
  var at = where_at.split(','), where = '?latitude=' + at[0] + '&longitude=' + at[1] + '&timezone=auto&forecast_hours=3';
  load('https://api.open-meteo.com/v1/forecast' + where + '&forecast_days=1&hourly=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,uv_index,precipitation,precipitation_probability' +
    '&daily=temperature_2m_max,temperature_2m_min,sunrise,sunset', function (error, forecast) {
    if (error) { done(error, place); return; }
    // Air quality comes from another address. Without it, the rest is still worth showing.
    load('https://air-quality-api.open-meteo.com/v1/air-quality' + where + '&hourly=us_aqi', function (problem, air) { done(null, place, list(forecast, air, Date.now())); });
  });
}

module.exports = { get: get, list: list, choose: choose };
