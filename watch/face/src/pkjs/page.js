// The settings page: the watch as it is laid out, with a list to choose from in each panel.

// The letters are the same in src/c/main.c.
var PANELS = [
  ['s', 'steps', 'steps'], ['p', 'pulse', 'pulse'], ['d', 'distance', 'distance walked'], ['a', 'active', 'time spent moving'],
  ['z', 'sleep', 'sleep'], ['r', 'deep', 'deep sleep'], ['c', 'kcal', 'energy burned'], ['b', 'battery', 'watch battery'],
  ['w', 'week', 'week number'], ['y', 'day', 'day of the year'], ['-', 'empty', 'empty']
];
var FIRST = 'spdazc';

// The choice if it is one, or null. Six letters, each one of those above.
function checked(text) {
  if (typeof text !== 'string' || text.length !== FIRST.length) return null;
  for (var i = 0; i < text.length; i++) if (!PANELS.some(function (p) { return p[0] === text[i]; })) return null;
  return text;
}

function html(chosen) {
  var boxes = '';
  for (var i = 0; i < chosen.length; i++) {
    boxes += '<label><span></span><select>' + PANELS.map(function (p) {
      return '<option value="' + p[0] + '" title="' + p[1] + '"' + (p[0] === chosen[i] ? ' selected' : '') + '>' + p[2] + '</option>';
    }).join('') + '</select></label>';
  }
  return '<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>CLI Face</title><style>' +
    ':root{--fg:#00EB46;--dim:#00962D;--dark:#005F1E;--hi:#C8FFD5;color-scheme:dark}' +
    '*{box-sizing:border-box}body{margin:0 auto;max-width:480px;padding:24px 16px;background:#000;color:var(--fg);font:16px/1.4 Hack,"DejaVu Sans Mono",monospace}' +
    'main{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1fr);gap:22px 12px}' +
    'label,#clock{position:relative;display:block;border:1px solid var(--dark);min-height:58px}#clock{grid-column:1/3;padding:14px 12px}#clock b{font-size:44px;line-height:1}' +
    'span{position:absolute;top:-12px;left:10px;padding:0 6px;background:#000;color:var(--dim)}' +
    'select{width:100%;height:56px;padding:6px 10px 0;border:0;background:#000;color:var(--fg);font:inherit;text-overflow:ellipsis}' +
    'p{color:var(--dim);margin:20px 0}div.row{display:flex;gap:12px}' +
    'button{flex:1;height:52px;border:1px solid var(--dark);background:#000;color:var(--fg);font:inherit}#save{background:var(--dark);color:var(--hi)}' +
    ':focus-visible{outline:1px solid var(--fg)}' +
    '</style></head><body><main><div id="clock"><span>clock</span><b>10:08</b></div>' + boxes + '</main>' +
    '<p>A panel beside an empty one gets the whole row. Steps, sleep and the like need Pebble Health.</p>' +
    '<div class="row"><button id="first">as it came</button><button id="save">save</button></div><script>' +
    'var all=[].slice.call(document.querySelectorAll("select"));' +
    'function names(){all.forEach(function(s){s.previousSibling.textContent=s.options[s.selectedIndex].title})}' +
    'function answer(){return "pebblejs://close#"+all.map(function(s){return s.value}).join("")}' +
    'all.forEach(function(s){s.onchange=names});names();' +
    'document.getElementById("first").onclick=function(){all.forEach(function(s,i){s.value="' + FIRST + '"[i]});names()};' +
    'document.getElementById("save").onclick=function(){location.href=answer()};' +
    '</script></body></html>';
}

module.exports = { PANELS: PANELS, FIRST: FIRST, checked: checked, html: html };
