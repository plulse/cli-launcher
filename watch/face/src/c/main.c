#include <pebble.h>
#include "text.h"

// Bright greens and thick letters, because on the real screen dark or thin ones fade into its glowing black.
#define FG GColorGreen
#define NAME GColorMintGreen
#define DARK GColorDarkGreen
#define WARN GColorYellow
#define HIGH GColorChromeYellow
#define ALARM GColorRed
#define WHITE 0xFFFFFF    // The watch's own light. Which colours it can have is in src/pkjs/page.js

#define CELLS 6
#define LINE 2
#define OLD (3 * 3600)     // Seconds after which weather is no longer shown
#define ASK_EACH 30        // Minutes
enum { KEPT_CELLS = 2, KEPT_METERS, KEPT_WEATHER, KEPT_LIGHT };  // On the watch. 1 was an earlier face's

// In the order of src/pkjs/weather.js. Rain is in tenths of a millimetre, and the sun in minutes since midnight.
enum { TEMPERATURE, SKY, UV, AIR, RAIN, FEELS, HUMIDITY, WIND, CHANCE, HIGHEST, LOWEST, RISE, SET, WEATHERS };
typedef struct { int is[WEATHERS]; time_t at; } Weather;

static Window *s_window;
static Layer *s_face;
static GFont s_big, s_font, s_small;
static char s_cells[CELLS + 1] = "tqupsm";
static bool s_meters;
static Weather s_weather;
static int32_t s_light = WHITE;  // Red, green and blue, or less than 0 for the colour set on the watch itself

static void fill(GContext *ctx, GColor colour, int x, int y, int wide, int high) {
  graphics_context_set_fill_color(ctx, colour);
  graphics_fill_rect(ctx, GRect(x, y, wide, high), 0, GCornerNone);
}

static void words(GContext *ctx, const char *text, GFont font, GColor colour, int x, int y, int wide, GTextAlignment side) {
  graphics_context_set_text_color(ctx, colour);
  graphics_draw_text(ctx, text, font, GRect(x, y, wide, 80), GTextOverflowModeFill, side, NULL);
}

static void frame(GContext *ctx, int y, int high) {
  graphics_context_set_stroke_color(ctx, FG);
  for (int i = 0; i < LINE; i++) graphics_draw_rect(ctx, GRect(i, y + i, PBL_DISPLAY_WIDTH - 2 * i, high - 2 * i));
}

// A name in the middle of a piece of a box's top line.
static void name(GContext *ctx, const char *text, GColor colour, int x, int y, int wide) {
  const int gap = strlen(text) * 8 + 6;
  fill(ctx, GColorBlack, x + (wide - gap) / 2, y, gap, LINE);
  words(ctx, text, s_small, colour, x - 4, y - 9, wide + 8, GTextAlignmentCenter);
}

// What the watch has counted today, or NONE when it can't say, such as when Pebble Health is off.
static int today(HealthMetric metric) {
  const time_t now = time(NULL), day = time_start_of_today();
  // In the first minute of a day there is nothing of it to ask about yet, so the minute before counts too.
  const bool can = health_service_metric_accessible(metric, now - day < 60 ? day - 60 : day, now) & HealthServiceAccessibilityMaskAvailable;
  return can ? (int)health_service_sum_today(metric) : NONE;
}

static int pulse(void) {
  const time_t now = time(NULL);
  const bool can = health_service_metric_accessible(HealthMetricHeartRateBPM, now, now) & HealthServiceAccessibilityMaskAvailable;
  const int beats = can ? (int)health_service_peek_current_value(HealthMetricHeartRateBPM) : 0;
  return beats > 0 ? beats : NONE;
}

static int weather(int which) {
  const time_t now = time(NULL);
  return s_weather.at && now - s_weather.at < OLD && s_weather.at - now < OLD ? s_weather.is[which] : NONE;
}

// The lowest pulse of the day.
static int lowest(void) {
  const time_t now = time(NULL), day = time_start_of_today();
  const bool can = health_service_metric_aggregate_averaged_accessible(HealthMetricHeartRateBPM, day, now, HealthAggregationMin, HealthServiceTimeScopeOnce) & HealthServiceAccessibilityMaskAvailable;
  const int beats = can ? (int)health_service_aggregate_averaged(HealthMetricHeartRateBPM, day, now, HealthAggregationMin, HealthServiceTimeScopeOnce) : 0;
  return beats > 0 ? beats : NONE;
}

// Today's steps in percent of what is usual by this time.
static int usual(void) {
  const time_t now = time(NULL), day = time_start_of_today();
  const bool can = health_service_metric_averaged_accessible(HealthMetricStepCount, day, now, HealthServiceTimeScopeDailyWeekdayOrWeekend) & HealthServiceAccessibilityMaskAvailable;
  const int before = can ? (int)health_service_sum_averaged(HealthMetricStepCount, day, now, HealthServiceTimeScopeDailyWeekdayOrWeekend) : 0, steps = today(HealthMetricStepCount);
  return before < 1 || steps < 0 ? NONE : steps > before * 9 ? 999 : steps * 100 / before;
}

typedef struct {
  const char *name;
  Text text;
  int part, whole;  // For the meter. No whole, no meter
  GColor colour;
  bool filled;      // A block of the colour, for what needs a look
} Cell;

static int with_mark(Cell *c, int number, const char *mark) {
  if (number == NONE) snprintf(c->text, sizeof c->text, "--");
  else snprintf(c->text, sizeof c->text, "%d%s", number, mark);
  return number;
}

// The letters are the same in src/pkjs/page.js, where they are chosen.
static bool read_cell(char letter, int room, const struct tm *t, Cell *c) {
  int n = NONE;
  *c = (Cell) { .colour = FG };
  switch (letter) {
    case 't': c->name = room > 7 ? "weather" : "temp"; with_mark(c, weather(TEMPERATURE), "°"); break;
    case 'f': c->name = "feels"; with_mark(c, weather(FEELS), "°"); break;
    case 'h': c->name = "humid"; n = with_mark(c, weather(HUMIDITY), "%"); c->whole = 100; break;
    case 'j': c->name = "rain?"; n = with_mark(c, weather(CHANCE), "%"); c->whole = 100; break;
    case 'g': c->name = "km/h"; n = with_mark(c, weather(WIND), ""); c->whole = 60; break;
    case 'k': c->name = "hi/lo"; if (weather(HIGHEST) == NONE || weather(LOWEST) == NONE) with_mark(c, NONE, "");
      else snprintf(c->text, sizeof c->text, "%d/%d", weather(HIGHEST) % 1000, weather(LOWEST) % 1000);
      break;
    case 'x': { const int is = t->tm_hour * 60 + t->tm_min; const bool up = is >= weather(RISE) && is < weather(SET);
      c->name = up ? "set" : "rise"; text_sun(c->text, weather(up ? SET : RISE), clock_is_24h_style()); break;
    }
    case 'o': c->name = "moon"; text_moon(c->text, time(NULL)); break;
    case 'i': c->name = "low"; n = with_mark(c, lowest(), ""); c->whole = 200; break;
    case 'v': c->name = "usual"; n = with_mark(c, usual(), "%"); c->whole = 100; break;
    case 'q': c->name = "aqi"; n = weather(AIR); text_number(c->text, n, room); c->whole = 200;
      if (n > 50) c->colour = n > 150 ? ALARM : n > 100 ? HIGH : WARN;
      c->filled = n > 100; break;
    case 'u': c->name = "uv"; n = weather(UV); text_number(c->text, n, room); c->whole = 11;
      if (n > 2) c->colour = n > 7 ? ALARM : n > 5 ? HIGH : WARN;
      c->filled = n > 5; break;
    case 'm': c->name = "rain"; n = weather(RAIN); text_rain(c->text, n); c->whole = 100; break;
    case 's': c->name = "steps"; n = today(HealthMetricStepCount); text_number(c->text, n, room); c->whole = 10000; break;
    case 'p': c->name = "bpm"; n = pulse(); text_number(c->text, n, room); c->whole = 200; c->colour = ALARM; break;
    case 'd': c->name = "km"; n = today(HealthMetricWalkedDistanceMeters); text_kilometres(c->text, n); c->whole = 8000; break;
    case 'a': c->name = "act"; n = today(HealthMetricActiveSeconds); text_time(c->text, n, room); c->whole = 3600; break;
    case 'z': c->name = "sleep"; n = today(HealthMetricSleepSeconds); text_time(c->text, n, room); c->whole = 8 * 3600; break;
    case 'r': c->name = "deep"; n = today(HealthMetricSleepRestfulSeconds); text_time(c->text, n, room); c->whole = 2 * 3600; break;
    case 'c': c->name = "kcal"; {
      const int active = today(HealthMetricActiveKCalories), resting = today(HealthMetricRestingKCalories);
      n = active < 0 || resting < 0 ? NONE : active + resting;
      text_number(c->text, n, room); c->whole = 2500; break;
    }
    case 'b': { const BatteryChargeState power = battery_state_service_peek();
      c->name = "batt"; n = power.charge_percent; snprintf(c->text, sizeof c->text, "%d%%", n); c->whole = 100;
      c->filled = n <= 20 && !power.is_charging; c->colour = c->filled ? WARN : power.is_charging ? NAME : FG; break;
    }
    case 'w': c->name = "week"; snprintf(c->text, sizeof c->text, "%d", text_week(t->tm_year + 1900, t->tm_yday, t->tm_wday)); break;
    case 'y': c->name = "day"; n = t->tm_yday + 1; c->whole = text_days(t->tm_year + 1900);
      snprintf(c->text, sizeof c->text, room < 7 ? "%d" : "%d/%d", n, c->whole); break;
    default: return false;
  }
  c->part = n < 0 ? 0 : n;
  return true;
}

static void meter(GContext *ctx, const Cell *c, int x, int y, int wide) {
  const int ticks = (wide - 14) / 6, left = x + (wide - ticks * 6 + 2) / 2;
  for (int i = 0; i < ticks; i++) fill(ctx, c->part * ticks > i * c->whole ? c->colour : DARK, left + i * 6, y, 4, 5);
}

static void draw_cells(GContext *ctx, const char *letters, const int *lefts, int y, int high, const struct tm *t) {
  if (!strcmp(letters, "---")) return;
  frame(ctx, y, high);
  for (int i = 0; i < 3; i++) {
    const int x = lefts[i], wide = lefts[i + 1] - x, room = (wide - 6) / 11, top = y + (s_meters ? 7 : 8);
    if (i) fill(ctx, FG, x, y, LINE, high);
    Cell c;
    if (!read_cell(letters[i], room, t, &c)) continue;
    name(ctx, c.name, NAME, x + (i ? 1 : 0), y, wide);
    if (c.filled) fill(ctx, c.colour, x + 7, top + 2, wide - 12, 20);
    const GColor colour = c.filled ? GColorBlack : c.colour;
    const char *sky = letters[i] == 't' && room > 7 && weather(SKY) != NONE ? text_sky(weather(SKY)) : "";
    if (*sky) {
      words(ctx, sky, s_small, NAME, x + 7, top + 3, wide, GTextAlignmentLeft);
      words(ctx, c.text, s_font, colour, x, top, wide - 4, GTextAlignmentRight);
    } else {
      const bool long_one = (int)strlen(c.text) - (strstr(c.text, "°") ? 1 : 0) > room;  // That letter is two bytes
      words(ctx, c.text, long_one ? s_small : s_font, colour, x - 3, top + (long_one ? 3 : 0), wide + 8, GTextAlignmentCenter);
    }
    if (s_meters && c.whole) meter(ctx, &c, x + 1, y + high - 11, wide);
  }
}

static void draw(Layer *layer, GContext *ctx) {
  const time_t now = time(NULL);
  const struct tm at = *localtime(&now), *t = &at;
  const bool day = clock_is_24h_style(), all = layer_get_unobstructed_bounds(layer).size.h >= PBL_DISPLAY_HEIGHT;
  static const int TOP[] = { 0, 94, 146, 199 }, BOTTOM[] = { 0, 66, 132, 199 };
  // Four boxes. With meters, the cells are higher and the time and date give way.
  const int cells = s_meters ? 44 : 37, clock = 18 + cells, date = s_meters ? 142 : 146, last = 227 - cells;
  char letters[4] = "";
  Text text;

  strncpy(letters, s_cells, 3);
  draw_cells(ctx, letters, TOP, 8, cells, t);

  const int high = date - 10 - clock;
  frame(ctx, clock, high);
  // Something coming up on the timeline covers the date, so then it takes the place of the clock's name.
  text_date(text, t->tm_wday, t->tm_mday, t->tm_mon);
  const bool phone = connection_service_peek_pebble_app_connection();
  if (!phone) name(ctx, "no phone", WARN, 2, clock, 78);
  name(ctx, all ? "time" : text, NAME, !phone && !all ? 60 : 0, clock, 200);
  if (!day) name(ctx, t->tm_hour < 12 ? "am" : "pm", NAME, 166, clock, 28);
  snprintf(text, sizeof text, day ? "%02d:%02d" : "%d:%02d", text_hour(t->tm_hour, day), t->tm_min);
  words(ctx, text, s_big, FG, -4, clock + high / 2 - 39, 208, GTextAlignmentCenter);
  if (!all) return;

  frame(ctx, date, last - 10 - date);
  name(ctx, "date", NAME, 0, date, 200);
  text_long_date(text, t->tm_wday, t->tm_mday, t->tm_mon, t->tm_year + 1900);
  words(ctx, text, s_font, FG, 0, date + (last - 10 - date) / 2 - 10, 200, GTextAlignmentCenter);

  strncpy(letters, s_cells + 3, 3);
  draw_cells(ctx, letters, BOTTOM, last, cells, t);
}

static void shine(void) { if (s_light < 0) light_set_system_color(); else light_set_color_rgb888(s_light); }

static void again(void) { layer_mark_dirty(s_face); }

// The phone fetches the weather when it is asked. It also does so by itself when the face opens.
static void ask(void) {
  DictionaryIterator *out;
  if (!connection_service_peek_pebble_app_connection() || app_message_outbox_begin(&out) != APP_MSG_OK) return;
  dict_write_uint8(out, MESSAGE_KEY_ASK, 1);
  app_message_outbox_send();
}

static void each_minute(struct tm *now, TimeUnits units) {
  if (now->tm_min % ASK_EACH == 0) ask();
  again();
}

static void power_changed(BatteryChargeState power) { again(); }
static void phone_changed(bool connected) { again(); }
static void covered(AnimationProgress progress, void *context) { again(); }
static void uncovered(void *context) { again(); }

// What to show, after a change on the settings page and whenever the face opens, or new weather.
static void received(DictionaryIterator *it, void *context) {
  const Tuple *cells = dict_find(it, MESSAGE_KEY_CELLS), *meter = dict_find(it, MESSAGE_KEY_METERS), *sky = dict_find(it, MESSAGE_KEY_WEATHER), *light = dict_find(it, MESSAGE_KEY_LIGHT);
  if (cells && cells->type == TUPLE_CSTRING && strlen(cells->value->cstring) == CELLS) {
    const bool meters = meter && meter->value->uint8 == 1;
    // Only what is new is written, because writing wears the memory.
    if (strcmp(s_cells, cells->value->cstring)) { strcpy(s_cells, cells->value->cstring); persist_write_string(KEPT_CELLS, s_cells); }
    if (s_meters != meters) { s_meters = meters; persist_write_bool(KEPT_METERS, meters); }
  }
  if (light && (light->type == TUPLE_INT || light->type == TUPLE_UINT) && light->length == 4 && light->value->int32 != s_light) { s_light = light->value->int32; persist_write_int(KEPT_LIGHT, s_light); shine(); }
  if (sky && sky->type == TUPLE_CSTRING) {
    text_list(sky->value->cstring, s_weather.is, WEATHERS);
    // Nothing at all means that there is no weather any more, such as when the town was taken away.
    s_weather.at = *sky->value->cstring ? time(NULL) : 0;
    persist_write_data(KEPT_WEATHER, &s_weather, sizeof s_weather);
  }
  again();
}

static void load(Window *window) {
  Layer *root = window_get_root_layer(window);
  s_big = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_HACK_62));
  s_font = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_HACK_18));
  s_small = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_HACK_14));
  s_face = layer_create(layer_get_bounds(root));
  layer_set_update_proc(s_face, draw);
  layer_add_child(root, s_face);
  shine();
  // Once a minute, because more often would use up the battery.
  tick_timer_service_subscribe(MINUTE_UNIT, each_minute);
  battery_state_service_subscribe(power_changed);
  connection_service_subscribe((ConnectionHandlers) { .pebble_app_connection_handler = phone_changed });
  unobstructed_area_service_subscribe((UnobstructedAreaHandlers) { .change = covered, .did_change = uncovered }, NULL);
}

static void unload(Window *window) {
  unobstructed_area_service_unsubscribe();
  connection_service_unsubscribe();
  battery_state_service_unsubscribe();
  tick_timer_service_unsubscribe();
  layer_destroy(s_face);
  fonts_unload_custom_font(s_big);
  fonts_unload_custom_font(s_font);
  fonts_unload_custom_font(s_small);
}

int main(void) {
  char kept[CELLS + 1];
  if (persist_read_string(KEPT_CELLS, kept, sizeof kept) == CELLS + 1) strcpy(s_cells, kept);
  s_meters = persist_read_bool(KEPT_METERS);
  if (persist_exists(KEPT_LIGHT)) s_light = persist_read_int(KEPT_LIGHT);
  if (persist_get_size(KEPT_WEATHER) == sizeof s_weather) persist_read_data(KEPT_WEATHER, &s_weather, sizeof s_weather);
  s_window = window_create();
  window_set_background_color(s_window, GColorBlack);
  window_set_window_handlers(s_window, (WindowHandlers) { .load = load, .unload = unload });
  window_stack_push(s_window, false);
  app_message_register_inbox_received(received);
  app_message_open(256, 32);
  app_event_loop();
  window_destroy(s_window);
}
