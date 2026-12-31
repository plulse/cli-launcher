#include <pebble.h>
#include "text.h"

// The watch has 64 colours, and these are the nearest to the launcher's and the desktop's. Lines are DIM and not their darker
// green, because the screen has no light of its own in the day.
#define FG GColorMalachite
#define DIM GColorIslamicGreen
#define HI GColorMintGreen
#define WARN GColorIcterine

#define LOW 20  // percent
#define PANELS 6
#define KEPT 1  // Where the chosen panels are kept on the watch

static Window *s_window;
static Layer *s_face;
static char s_panels[PANELS + 1] = "spdazc";
static GFont s_big, s_font, s_small;

static void words(GContext *ctx, const char *text, GFont font, GColor colour, GRect box, GTextAlignment side) {
  graphics_context_set_text_color(ctx, colour);
  graphics_draw_text(ctx, text, font, box, GTextOverflowModeFill, side, NULL);
}

// A box with its name in the top line, as in the launcher and the desktop app.
static void named(GContext *ctx, GRect box, const char *name) {
  graphics_context_set_stroke_color(ctx, DIM);
  graphics_draw_rect(ctx, box);
  const GRect gap = GRect(box.origin.x + 6, box.origin.y, strlen(name) * 8 + 8, 1);
  graphics_context_set_fill_color(ctx, GColorBlack);
  graphics_fill_rect(ctx, gap, 0, GCornerNone);
  words(ctx, name, s_small, DIM, GRect(gap.origin.x + 4, box.origin.y - 10, gap.size.w, 18), GTextAlignmentLeft);
}

// What the watch has counted today, or -1 when it can't say, such as when Pebble Health is off.
static int today(HealthMetric metric) {
  const time_t now = time(NULL), day = time_start_of_today();
  // In the first minute of a day there is nothing of it to ask about yet, so the minute before counts too.
  const bool can = health_service_metric_accessible(metric, now - day < 60 ? day - 60 : day, now) & HealthServiceAccessibilityMaskAvailable;
  return can ? (int)health_service_sum_today(metric) : -1;
}

static int pulse(void) {
  const time_t now = time(NULL);
  const bool can = health_service_metric_accessible(HealthMetricHeartRateBPM, now, now) & HealthServiceAccessibilityMaskAvailable;
  const int beats = can ? (int)health_service_peek_current_value(HealthMetricHeartRateBPM) : 0;
  return beats > 0 ? beats : -1;
}

static void battery(GContext *ctx, GRect box, char text[16]) {
  const BatteryChargeState power = battery_state_service_peek();
  const GColor colour = power.is_charging ? HI : power.charge_percent <= LOW ? WARN : DIM;
  snprintf(text, 16, "%d%%", power.charge_percent);
  words(ctx, text, s_font, gcolor_equal(colour, DIM) ? FG : colour, GRect(box.origin.x + 8, box.origin.y + 8, 48, 24), GTextAlignmentLeft);
  graphics_context_set_fill_color(ctx, colour);
  graphics_fill_rect(ctx, GRect(box.origin.x + 57, box.origin.y + 14, text_bar(power.charge_percent, box.size.w - 65), 10), 0, GCornerNone);
}

// The letters are the same in src/pkjs/index.js, where they are chosen.
static bool known(char panel) { return panel && strchr("spdazrcbwy", panel); }

static void draw_panel(GContext *ctx, char panel, GRect box, const struct tm *t) {
  char text[16] = "";
  const char *name = "";
  switch (panel) {
    case 's': name = "steps"; text_number(text, today(HealthMetricStepCount)); break;
    case 'p': name = "pulse"; text_number(text, pulse()); break;
    case 'd': name = "distance"; text_distance(text, today(HealthMetricWalkedDistanceMeters)); break;
    case 'a': name = "active"; text_time(text, today(HealthMetricActiveSeconds)); break;
    case 'z': name = "sleep"; text_time(text, today(HealthMetricSleepSeconds)); break;
    case 'r': name = "deep"; text_time(text, today(HealthMetricSleepRestfulSeconds)); break;
    case 'c': name = "kcal"; {
      const int active = today(HealthMetricActiveKCalories), resting = today(HealthMetricRestingKCalories);
      text_number(text, active < 0 || resting < 0 ? -1 : active + resting); break;
    }
    case 'b': name = "battery"; break;
    case 'w': name = "week"; snprintf(text, sizeof text, "%d", text_week(t->tm_year + 1900, t->tm_yday, t->tm_wday)); break;
    case 'y': name = "day"; snprintf(text, sizeof text, "%d/%d", t->tm_yday + 1, text_days(t->tm_year + 1900)); break;
  }
  named(ctx, box, name);
  if (panel == 'b') battery(ctx, box, text);
  else words(ctx, text, s_font, FG, GRect(box.origin.x + 8, box.origin.y + 8, box.size.w - 10, 24), GTextAlignmentLeft);
}

static void draw(Layer *layer, GContext *ctx) {
  const int bottom = layer_get_unobstructed_bounds(layer).size.h;
  const time_t now = time(NULL);
  const struct tm at = *localtime(&now), *t = &at;
  const bool day = clock_is_24h_style();
  char text[16];

  named(ctx, GRect(4, 8, 192, 87), "clock");
  if (!connection_service_peek_pebble_app_connection()) {
    // In the line of the box, where the desktop app says how much is to do.
    graphics_context_set_fill_color(ctx, GColorBlack);
    graphics_fill_rect(ctx, GRect(116, 8, 73, 1), 0, GCornerNone);
    words(ctx, "no phone", s_small, WARN, GRect(120, -2, 70, 18), GTextAlignmentLeft);
  }
  snprintf(text, sizeof text, day ? "%02d:%02d" : "%d:%02d", text_hour(t->tm_hour, day), t->tm_min);
  words(ctx, text, s_big, FG, GRect(10, 5, 184, 70), GTextAlignmentLeft);
  text_date(text, t->tm_wday, t->tm_mday, t->tm_mon);
  words(ctx, text, s_font, FG, GRect(60, 71, 128, 24), GTextAlignmentRight);
  if (!day) words(ctx, t->tm_hour < 12 ? "am" : "pm", s_font, DIM, GRect(12, 71, 40, 24), GTextAlignmentLeft);

  // Two to a row. One that is alone gets the whole row, and an empty row leaves no gap.
  int y = 106;
  for (int i = 0; i < PANELS; i += 2) {
    const char left = s_panels[i], right = s_panels[i + 1];
    if (!known(left) && !known(right)) continue;
    // Something coming up on the timeline covers the bottom.
    if (y + 33 > bottom) return;
    if (known(left) && known(right)) {
      draw_panel(ctx, left, GRect(4, y, 92, 33), t);
      draw_panel(ctx, right, GRect(104, y, 92, 33), t);
    } else draw_panel(ctx, known(left) ? left : right, GRect(4, y, 192, 33), t);
    y += 42;
  }
  if (y > 190 || bottom < PBL_DISPLAY_HEIGHT) return;
  words(ctx, ">", s_font, FG, GRect(6, 201, 14, 24), GTextAlignmentLeft);
  graphics_context_set_fill_color(ctx, FG);
  graphics_fill_rect(ctx, GRect(26, 205, 2, 17), 0, GCornerNone);
}

static void again(void) { layer_mark_dirty(s_face); }
static void each_minute(struct tm *now, TimeUnits units) { again(); }
static void power_changed(BatteryChargeState power) { again(); }
static void phone_changed(bool connected) { again(); }
static void covered(AnimationProgress progress, void *context) { again(); }
static void uncovered(void *context) { again(); }

// The phone says which panels to show, after a change on its settings page and whenever the face opens.
static void chosen(DictionaryIterator *it, void *context) {
  const Tuple *panels = dict_find(it, MESSAGE_KEY_PANELS);
  if (!panels || panels->type != TUPLE_CSTRING || strlen(panels->value->cstring) != PANELS || !strcmp(s_panels, panels->value->cstring)) return;
  snprintf(s_panels, sizeof s_panels, "%s", panels->value->cstring);
  persist_write_string(KEPT, s_panels);
  again();
}

static void load(Window *window) {
  Layer *root = window_get_root_layer(window);
  s_big = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_HACK_60));
  s_font = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_REGULAR_18));
  s_small = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_REGULAR_14));
  s_face = layer_create(layer_get_bounds(root));
  layer_set_update_proc(s_face, draw);
  layer_add_child(root, s_face);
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
  s_window = window_create();
  window_set_background_color(s_window, GColorBlack);
  window_set_window_handlers(s_window, (WindowHandlers) { .load = load, .unload = unload });
  char kept[PANELS + 1];
  if (persist_read_string(KEPT, kept, sizeof kept) == PANELS + 1) strcpy(s_panels, kept);
  window_stack_push(s_window, false);
  app_message_register_inbox_received(chosen);
  app_message_open(64, 16);
  app_event_loop();
  window_destroy(s_window);
}
