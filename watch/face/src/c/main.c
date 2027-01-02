#include <pebble.h>
#include "text.h"

// Bright greens and thick letters, because on the real screen dark or thin ones fade into its glowing black.
#define DARK GColorDarkGray  // What a meter still lacks
#define WARN GColorYellow
#define HIGH GColorChromeYellow
#define ALARM GColorRed
#define WHITE 0xFFFFFF    // The watch's own light. Which colours it can have is in src/pkjs/page.js

#define CELLS 6
#define LINE 2
#define OLD (3 * 3600)     // Seconds after which weather is no longer shown
#define ASK_EACH 30        // Minutes
enum { KEPT_CELLS = 2, KEPT_METERS, KEPT_WEATHER, KEPT_LIGHT, KEPT_COLOURS, KEPT_HOURS, KEPT_PICTURE, KEPT_HAVE, KEPT_PARTS = 100 };  // On the watch. 1 was an earlier face's

// In the order of src/pkjs/weather.js. Rain is in tenths of a millimetre, and the sun in minutes since midnight.
enum { TEMPERATURE, SKY, UV, AIR, RAIN, FEELS, HUMIDITY, WIND, CHANCE, HIGHEST, LOWEST, RISE, SET, WEATHERS };
typedef struct { int is[WEATHERS]; time_t at; } Weather;

static Window *s_window;
static Layer *s_face;
static GFont s_big, s_font, s_small;
static char s_cells[CELLS + 1] = "tqupsm";
static bool s_meters;
static Weather s_weather;
// Each is red, green and blue in two bits each, as the watch has them. What needs a look keeps its own colour.
enum { BORDERS, TITLES, WORDS, TIME };
static int32_t s_colours = 12 | 12 << 6 | 63 << 12 | 12 << 18;
static int32_t s_hours;          // 24, 12, or 0 for as the watch is set
static int32_t s_light = WHITE;  // Red, green and blue, or less than 0 for the colour set on the watch itself

// The picture behind it all, a byte for each dot. The phone makes it and sends it in parts, which the watch asks for one by one.
#define HIGH_AND_WIDE (PBL_DISPLAY_WIDTH * PBL_DISPLAY_HEIGHT)
#define PIECE PERSIST_DATA_MAX_LENGTH
static GBitmap *s_picture;
static int32_t s_picture_is;     // Its number, or 0 for a black background
static int32_t s_have;           // How much of it is here

static GColor colour(int which) { return (GColor) { .argb = 0xC0 | (s_colours >> which * 6 & 63) }; }
static bool pictured(void) { return s_picture && s_have == HIGH_AND_WIDE; }
static bool all_day(void) { return s_hours ? s_hours == 24 : clock_is_24h_style(); }

static void fill(GContext *ctx, GColor colour, int x, int y, int wide, int high) {
  graphics_context_set_fill_color(ctx, colour);
  graphics_fill_rect(ctx, GRect(x, y, wide, high), 0, GCornerNone);
}

// In capitals. Over a picture, letters get a black edge so that they can be read on anything.
static void words(GContext *ctx, const char *given, GFont font, GColor colour, int x, int y, int wide, GTextAlignment side) {
  char text[24];
  size_t n = 0;
  for (; given[n] && n < sizeof text - 1; n++) text[n] = given[n] >= 'a' && given[n] <= 'z' ? given[n] - 32 : given[n];
  text[n] = 0;
  if (pictured() && !gcolor_equal(colour, GColorBlack)) {
    graphics_context_set_text_color(ctx, GColorBlack);
    const int edge = font == s_big ? 2 : 1;
    for (int i = 0; i < 9; i++) if (i != 4) graphics_draw_text(ctx, text, font, GRect(x + (i % 3 - 1) * edge, y + (i / 3 - 1) * edge, wide, 80), GTextOverflowModeFill, side, NULL);
  }
  graphics_context_set_text_color(ctx, colour);
  graphics_draw_text(ctx, text, font, GRect(x, y, wide, 80), GTextOverflowModeFill, side, NULL);
}

// The lines of a box, or of one panel's share of it, from x to right.
static void lines(GContext *ctx, int x, int y, int right, int high) {
  const GColor is = colour(BORDERS);
  fill(ctx, is, x, y, right - x, LINE);
  fill(ctx, is, x, y + high - LINE, right - x, LINE);
  fill(ctx, is, x, y, LINE, high);
  if (right == PBL_DISPLAY_WIDTH) fill(ctx, is, right - LINE, y, LINE, high);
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
  *c = (Cell) { .colour = colour(WORDS) };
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
      c->name = up ? "set" : "rise"; text_sun(c->text, weather(up ? SET : RISE), all_day()); break;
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
      c->filled = n <= 20 && !power.is_charging; if (c->filled) c->colour = WARN; break;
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

// The face is drawn in parts: six panels, the clock's names, its five letters and the date. The finished face is kept, and a part is only
// drawn again when something in it is different, as letters over a picture are slow to draw and that uses power.
enum { NAMES = CELLS, DATE, LETTERS, PARTS = LETTERS + 5 };
static GBitmap *s_finished;      // Nothing when there isn't enough memory. Then all of it is drawn each time
static uint32_t s_style;         // What changes all of them
static int s_wide;               // Of a letter of the clock

static uint32_t mix(uint32_t sum, const void *what, size_t size) {
  for (size_t i = 0; i < size; i++) sum = (sum ^ ((const uint8_t *)what)[i]) * 16777619u;
  return sum;
}
static uint32_t mix_text(uint32_t sum, const char *text) { return mix(sum, text, strlen(text) + 1); }

// Where everything is. With meters, the panels are higher and the time and date give way.
typedef struct { int cells, clock, date, last, high; } Places;
static Places places(void) {
  const int cells = s_meters ? 44 : 37, clock = 18 + cells, date = s_meters ? 142 : 146;
  return (Places) { cells, clock, date, 227 - cells, date - 10 - clock };
}

typedef struct {
  GRect where;
  uint32_t shows;
  Cell cell;
  char letter;
  const char *sky;
  Text text;
} Part;
static Part s_parts[PARTS];
static uint32_t s_drawn[PARTS];  // What each part showed when it was drawn

static void read_part(Part *p, int which, const Places *at, const struct tm *t, bool all) {
  static const int LEFT[] = { 0, 94, 146, PBL_DISPLAY_WIDTH, 0, 66, 132, PBL_DISPLAY_WIDTH };
  const bool day = all_day();
  *p = (Part) { .shows = 1, .sky = "" };
  if (which < CELLS) {
    const int *left = LEFT + which + which / 3, y = which < 3 ? 8 : at->last, wide = left[1] - left[0], room = (wide - (which % 3 == 2 ? 7 : 6)) / 11;
    // The panel reaches from half a name above its line to its lower line.
    p->where = GRect(left[0], y < 9 ? 0 : y - 9, wide, at->cells + (y < 9 ? y : 9));
    p->letter = s_cells[which];
    if (!strncmp(s_cells + which / 3 * 3, "---", 3)) { p->shows = 0; return; }
    if (read_cell(p->letter, room, t, &p->cell)) {
      const Cell *c = &p->cell;
      if (p->letter == 't' && room > 7 && weather(SKY) != NONE) p->sky = text_sky(weather(SKY));
      p->shows = mix_text(mix_text(mix_text(p->shows, c->name), c->text), p->sky);
      p->shows = mix(mix(mix(mix(p->shows, &c->colour, sizeof c->colour), &c->filled, sizeof c->filled), &c->whole, sizeof c->whole), &c->part, s_meters ? sizeof c->part : 0);
    } else p->letter = '-';
  } else if (which == NAMES) {
    p->where = GRect(0, at->clock - 9, PBL_DISPLAY_WIDTH, 18);
    // Something coming up on the timeline covers the date, so then it takes the place of the clock's name.
    if (all) strcpy(p->text, "time"); else text_date(p->text, t->tm_wday, t->tm_mday, t->tm_mon);
    const char more[] = { connection_service_peek_pebble_app_connection() ? 'p' : '-', day ? '-' : t->tm_hour < 12 ? 'a' : 'p', 0 };
    p->shows = mix_text(mix_text(p->shows, p->text), more);
  } else if (which == DATE) {
    p->where = GRect(0, at->date - 9, PBL_DISPLAY_WIDTH, at->last - 10 - at->date + 9);
    text_long_date(p->text, t->tm_wday, t->tm_mday, t->tm_mon, t->tm_year + 1900);
    p->shows = mix_text(p->shows, p->text);
  } else {
    Text clock;
    snprintf(clock, sizeof clock, day ? "%02d:%02d" : "%d:%02d", text_hour(t->tm_hour, day), t->tm_min);
    const int many = strlen(clock), i = which - LETTERS;
    p->where = GRect((PBL_DISPLAY_WIDTH - many * s_wide) / 2 + i * s_wide, at->clock + 9, s_wide, at->high - 9 - LINE);
    if (i < many) { p->text[0] = clock[i]; p->shows = mix_text(p->shows, p->text); }
    else p->where.size.w = 0;
  }
}

static void draw_cell(GContext *ctx, const Part *p, int which, const Places *at) {
  const Cell *c = &p->cell;
  const int x = p->where.origin.x, y = which < 3 ? 8 : at->last, right = x + p->where.size.w, last = which % 3 == 2;
  const int wide = p->where.size.w - last, room = (wide - 6) / 11, top = y + (s_meters ? 7 : 8);
  if (!p->shows) return;
  lines(ctx, x, y, right, at->cells);
  if (p->letter == '-') return;
  name(ctx, c->name, colour(TITLES), x + (which % 3 ? 1 : 0), y, wide);
  if (c->filled) fill(ctx, c->colour, x + 7, top + 2, wide - 12, 20);
  const GColor ink = c->filled ? GColorBlack : c->colour;
  if (*p->sky) {
    words(ctx, p->sky, s_small, colour(WORDS), x + 7, top + 3, wide, GTextAlignmentLeft);
    words(ctx, c->text, s_font, ink, x, top, wide - 4, GTextAlignmentRight);
  } else {
    const bool long_one = (int)strlen(c->text) - (strstr(c->text, "°") ? 1 : 0) > room;  // That letter is two bytes
    words(ctx, c->text, long_one ? s_small : s_font, ink, x - 3, top + (long_one ? 3 : 0), wide + 8, GTextAlignmentCenter);
  }
  if (s_meters && c->whole) meter(ctx, c, x + 1, y + at->cells - 11, wide);
}

static void draw_part(GContext *ctx, const Part *p, int which, const Places *at, const struct tm *t, bool all) {
  if (which < CELLS) draw_cell(ctx, p, which, at);
  else if (which == NAMES) {
    const bool phone = connection_service_peek_pebble_app_connection();
    fill(ctx, colour(BORDERS), 0, at->clock, PBL_DISPLAY_WIDTH, LINE);
    fill(ctx, colour(BORDERS), 0, at->clock, LINE, 9);
    fill(ctx, colour(BORDERS), PBL_DISPLAY_WIDTH - LINE, at->clock, LINE, 9);
    if (!phone) name(ctx, "no phone", WARN, 2, at->clock, 78);
    name(ctx, p->text, colour(TITLES), !phone && !all ? 60 : 0, at->clock, 200);
    if (!all_day()) name(ctx, t->tm_hour < 12 ? "am" : "pm", colour(TITLES), 166, at->clock, 28);
  } else if (which == DATE) {
    const int high = at->last - 10 - at->date;
    lines(ctx, 0, at->date, PBL_DISPLAY_WIDTH, high);
    name(ctx, "date", colour(TITLES), 0, at->date, 200);
    words(ctx, p->text, s_font, colour(WORDS), 0, at->date + high / 2 - 10, 200, GTextAlignmentCenter);
  } else if (p->where.size.w) words(ctx, p->text, s_big, colour(TIME), p->where.origin.x, at->clock + at->high / 2 - 39, s_wide + 8, GTextAlignmentLeft);
}

// Copies a part of one picture of the whole screen to another, or makes it black.
static void copy(GBitmap *to, GBitmap *from, GRect where) {
  for (int y = where.origin.y; y < where.origin.y + where.size.h; y++) {
    uint8_t *line = gbitmap_get_data(to) + y * gbitmap_get_bytes_per_row(to) + where.origin.x;
    if (from) memcpy(line, gbitmap_get_data(from) + y * gbitmap_get_bytes_per_row(from) + where.origin.x, where.size.w);
    else memset(line, GColorBlackARGB8, where.size.w);
  }
}

static void draw(Layer *layer, GContext *ctx) {
  const time_t now = time(NULL);
  const struct tm is = *localtime(&now), *t = &is;
  const GRect screen = GRect(0, 0, PBL_DISPLAY_WIDTH, PBL_DISPLAY_HEIGHT);
  const bool all = layer_get_unobstructed_bounds(layer).size.h >= PBL_DISPLAY_HEIGHT;
  const Places at = places();
  // The letters of the clock move when there is one more or less of them.
  const int32_t style[] = { s_colours, s_meters, pictured() ? s_picture_is : 0, !all_day() && text_hour(t->tm_hour, false) < 10 };
  const uint32_t looks = mix(1, style, sizeof style);
  GBitmap *behind = pictured() ? s_picture : NULL;
  // Under the timeline it is drawn whole, and what was kept waits until the timeline is gone.
  const bool keeping = all && s_finished;
  const bool whole = !keeping || s_style != looks;
  bool fresh[PARTS];

  for (int i = 0; i < PARTS; i++) {
    read_part(&s_parts[i], i, &at, t, all);
    fresh[i] = whole || s_drawn[i] != s_parts[i].shows;
    if (fresh[i] && !whole) copy(s_finished, behind, s_parts[i].where);
  }
  if (!whole) graphics_draw_bitmap_in_rect(ctx, s_finished, screen);
  else {
    if (behind) graphics_draw_bitmap_in_rect(ctx, behind, screen);
    lines(ctx, 0, at.clock, PBL_DISPLAY_WIDTH, at.high);
  }
  for (int i = 0; i < PARTS; i++) {
    const bool covered = !all && i >= CELLS / 2 && i <= DATE && i != NAMES;
    if (fresh[i] && !covered) draw_part(ctx, &s_parts[i], i, &at, t, all);
  }
  if (!keeping) return;

  GBitmap *shown = graphics_capture_frame_buffer(ctx);
  s_style = shown ? looks : 0;
  for (int i = 0; i < PARTS && shown; i++) {
    if (fresh[i] && !whole) copy(s_finished, shown, s_parts[i].where);
    s_drawn[i] = s_parts[i].shows;
  }
  if (shown && whole) copy(s_finished, shown, screen);
  if (shown) graphics_release_frame_buffer(ctx, shown);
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

// Asks for the next part of the picture. If nothing came for a minute, it is asked again.
static void want(void *context) {
  DictionaryIterator *out;
  if (!s_picture || s_have >= HIGH_AND_WIDE || !connection_service_peek_pebble_app_connection()) return;
  if (app_message_outbox_begin(&out) != APP_MSG_OK) { app_timer_register(1000, want, NULL); return; }
  dict_write_int32(out, MESSAGE_KEY_WANT, s_have);
  app_message_outbox_send();
}

static GBitmap *screenful(void) {
  GBitmap *b = gbitmap_create_blank(GSize(PBL_DISPLAY_WIDTH, PBL_DISPLAY_HEIGHT), GBitmapFormat8Bit);
  if (b && gbitmap_get_bytes_per_row(b) != PBL_DISPLAY_WIDTH) { gbitmap_destroy(b); b = NULL; }
  return b;
}

static void no_picture(void) {
  if (s_picture) gbitmap_destroy(s_picture);
  s_picture = NULL;
}

// Room for the picture, with what was kept of it. Without enough memory the background stays black.
static void open_picture(void) {
  no_picture();
  if (!s_picture_is) return;
  s_picture = screenful();
  if (!s_picture) return;
  uint8_t *dots = gbitmap_get_data(s_picture);
  for (int at = 0; at < s_have; at += PIECE) {
    const int size = s_have - at < PIECE ? s_have - at : PIECE;
    if (persist_read_data(KEPT_PARTS + at / PIECE, dots + at, size) != size) { s_have = at; break; }
  }
}

// Which picture there should be, or a part of it.
// A part that isn't the next one is left alone, because the next one was asked for already.
static void picture_received(int32_t is, const Tuple *at, const Tuple *part) {
  if (is != s_picture_is && !part) {
    s_picture_is = is; s_have = 0;
    persist_write_int(KEPT_HAVE, 0); persist_write_int(KEPT_PICTURE, is);
    open_picture();
  } else if (is == s_picture_is && s_picture && part && part->type == TUPLE_BYTE_ARRAY && at && at->value->int32 == s_have && s_have + part->length <= HIGH_AND_WIDE
      && (part->length % PIECE == 0 || s_have + part->length == HIGH_AND_WIDE)) {
    memcpy(gbitmap_get_data(s_picture) + s_have, part->value->data, part->length);
    for (int i = 0; i < part->length; i += PIECE) {
      const int size = part->length - i < PIECE ? part->length - i : PIECE;
      // What can't be kept is still shown, and asked for again the next time.
      if (persist_write_data(KEPT_PARTS + (s_have + i) / PIECE, part->value->data + i, size) != size) break;
    }
    s_have += part->length;
    persist_write_int(KEPT_HAVE, s_have);
  } else if (part) return;
  want(NULL);
}

// A number that is new is kept too, because writing each time wears the memory.
static bool number_received(const Tuple *t, int32_t *now, uint32_t key) {
  if (!t || (t->type != TUPLE_INT && t->type != TUPLE_UINT) || t->length != 4 || t->value->int32 == *now) return false;
  *now = t->value->int32;
  persist_write_int(key, *now);
  return true;
}

static void each_minute(struct tm *now, TimeUnits units) {
  if (now->tm_min % ASK_EACH == 0) ask();
  static int32_t before = -1;
  if (before == s_have) want(NULL);
  before = s_have;
  again();
}

static void power_changed(BatteryChargeState power) { again(); }
static void phone_changed(bool connected) { again(); }
static void covered(AnimationProgress progress, void *context) { again(); }
static void uncovered(void *context) { again(); }

// What to show, after a change on the settings page and whenever the face opens, or new weather.
static void received(DictionaryIterator *it, void *context) {
  const Tuple *cells = dict_find(it, MESSAGE_KEY_CELLS), *meter = dict_find(it, MESSAGE_KEY_METERS), *sky = dict_find(it, MESSAGE_KEY_WEATHER), *picture = dict_find(it, MESSAGE_KEY_PICTURE);
  if (cells && cells->type == TUPLE_CSTRING && strlen(cells->value->cstring) == CELLS) {
    const bool meters = meter && meter->value->uint8 == 1;
    // Only what is new is written, because writing wears the memory.
    if (strcmp(s_cells, cells->value->cstring)) { strcpy(s_cells, cells->value->cstring); persist_write_string(KEPT_CELLS, s_cells); }
    if (s_meters != meters) { s_meters = meters; persist_write_bool(KEPT_METERS, meters); }
  }
  if (number_received(dict_find(it, MESSAGE_KEY_LIGHT), &s_light, KEPT_LIGHT)) shine();
  number_received(dict_find(it, MESSAGE_KEY_COLOURS), &s_colours, KEPT_COLOURS);
  number_received(dict_find(it, MESSAGE_KEY_HOURS), &s_hours, KEPT_HOURS);
  if (picture && picture->length == 4) picture_received(picture->value->int32, dict_find(it, MESSAGE_KEY_AT), dict_find(it, MESSAGE_KEY_PART));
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
  s_wide = graphics_text_layout_get_content_size("00000", s_big, GRect(0, 0, 400, 80), GTextOverflowModeFill, GTextAlignmentLeft).w / 5;
  s_finished = screenful();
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
  if (s_finished) gbitmap_destroy(s_finished);
  no_picture();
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
  if (persist_exists(KEPT_COLOURS)) s_colours = persist_read_int(KEPT_COLOURS);
  s_hours = persist_read_int(KEPT_HOURS);
  s_picture_is = persist_read_int(KEPT_PICTURE);
  s_have = persist_read_int(KEPT_HAVE);
  open_picture();
  s_window = window_create();
  window_set_background_color(s_window, GColorBlack);
  window_set_window_handlers(s_window, (WindowHandlers) { .load = load, .unload = unload });
  window_stack_push(s_window, false);
  app_message_register_inbox_received(received);
  app_message_open(2200, 32);
  app_event_loop();
  window_destroy(s_window);
}
