// The weather of a town, from Open-Meteo (https://open-meteo.com, CC BY 4.0). It needs no account.
// It is sent the town's name once, and after that the town's own coordinates. The phone's location is never asked for.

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

function whole(value, times) { return typeof value === 'number' && isFinite(value) ? String(Math.round(value * (times || 1))) : ''; }
function minutes(time) { var m = /T(\d\d):(\d\d)/.exec(time || ''); return m ? String(m[1] * 60 + +m[2]) : ''; }

// In the order of src/c/main.c. What is missing is left empty.
function list(forecast, air) {
  var now = forecast.current || {}, daily = forecast.daily || {};
  function day(name) { return (daily[name] || [])[0]; }
  // A little rain must not become none.
  var rain = day('precipitation_sum'), tenths = rain > 0 && rain < 0.1 ? '1' : whole(rain, 10);
  return [whole(now.temperature_2m), whole(now.weather_code), whole(day('uv_index_max')), whole(((air || {}).current || {}).us_aqi), tenths,
    whole(now.apparent_temperature), whole(now.relative_humidity_2m), whole(now.wind_speed_10m), whole(day('precipitation_probability_max')),
    whole(day('temperature_2m_max')), whole(day('temperature_2m_min')), minutes(day('sunrise')), minutes(day('sunset'))].join(',');
}

// done(error, place, list). The place is kept, so that the town is only looked up once.
function get(town, place, done) {
  if (!place) {
    find(town, function (error, found) { if (error) done(error); else get(town, found, done); });
    return;
  }
  var at = place.at.split(','), where = '?latitude=' + at[0] + '&longitude=' + at[1] + '&timezone=auto';
  load('https://api.open-meteo.com/v1/forecast' + where + '&forecast_days=1&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m' +
    '&daily=temperature_2m_max,temperature_2m_min,uv_index_max,precipitation_sum,precipitation_probability_max,sunrise,sunset', function (error, forecast) {
    if (error) { done(error, place); return; }
    // Air quality comes from another address. Without it, the rest is still worth showing.
    load('https://air-quality-api.open-meteo.com/v1/air-quality' + where + '&current=us_aqi', function (problem, air) { done(null, place, list(forecast, air)); });
  });
}

module.exports = { get: get, list: list, choose: choose };
