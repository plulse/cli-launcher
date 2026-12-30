#include <pebble.h>
#include "text.h"

#define FG GColorMalachite
#define DIM GColorIslamicGreen
#define DARK GColorDarkGreen
#define HI GColorMintGreen
#define WARN GColorIcterine

#define EDGE 9
#define ROW 21
#define LOW 20  // percent

static Window *s_window;
static Layer *s_face;
static GFont s_big, s_font, s_small;

static void words(GContext *ctx, const char *text, GFont font, GColor colour, int x, int y, GTextAlignment side) {
  graphics_context_set_text_color(ctx, colour);
  graphics_draw_text(ctx, text, font, GRect(x, y, PBL_DISPLAY_WIDTH - EDGE - x, 80), GTextOverflowModeWordWrap, side, NULL);
}

static void row(GContext *ctx, int y, const char *name, const char *value, GColor colour) {
  words(ctx, name, s_small, DIM, EDGE, y, GTextAlignmentLeft);
  words(ctx, value, s_small, colour, EDGE + 48, y, GTextAlignmentLeft);
}

static void line(GContext *ctx, int y) {
  graphics_context_set_stroke_color(ctx, DARK);
  graphics_draw_line(ctx, GPoint(EDGE, y), GPoint(PBL_DISPLAY_WIDTH - EDGE - 1, y));
}

// What the watch has counted, or -1 when it can't say, such as when Pebble Health is off.
static int steps(void) {
  const time_t now = time(NULL), day = time_start_of_today();
  // In the first minute of a day there is nothing of it to ask about yet, so the minute before counts too.
  const bool can = health_service_metric_accessible(HealthMetricStepCount, now - day < 60 ? day - 60 : day, now) & HealthServiceAccessibilityMaskAvailable;
  return can ? (int)health_service_sum_today(HealthMetricStepCount) : -1;
}

static int pulse(void) {
  const time_t now = time(NULL);
  const bool can = health_service_metric_accessible(HealthMetricHeartRateBPM, now, now) & HealthServiceAccessibilityMaskAvailable;
  const int beats = can ? (int)health_service_peek_current_value(HealthMetricHeartRateBPM) : 0;
  return beats > 0 ? beats : -1;
}


static void draw(Layer *layer, GContext *ctx) {
  // Something coming up on the timeline covers the bottom. Then the first and last lines make room.
  const bool all = layer_get_unobstructed_bounds(layer).size.h >= PBL_DISPLAY_HEIGHT;
  const time_t now = time(NULL);
  const struct tm *t = localtime(&now);
  const BatteryChargeState power = battery_state_service_peek();
  const bool day = clock_is_24h_style();
  char clock[8], date[16], number[16], bar[CELLS + 3], text[32];
  snprintf(clock, sizeof clock, day ? "%02d:%02d" : "%d:%02d", text_hour(t->tm_hour, day), t->tm_min);
  text_date(date, t->tm_wday, t->tm_mday, t->tm_mon);
  int y = 8;

  if (all) { words(ctx, "~ $ date", s_small, DIM, EDGE, y, GTextAlignmentLeft); y += 15; } else y = -6;
  words(ctx, clock, s_big, FG, EDGE, y, GTextAlignmentLeft); y += 72;
  words(ctx, date, s_font, HI, EDGE, y, GTextAlignmentLeft);
  if (!day) words(ctx, t->tm_hour < 12 ? "am" : "pm", s_font, DIM, EDGE, y, GTextAlignmentRight);
  y += 28;
  line(ctx, y); y += 5;

  text_number(number, steps());
  row(ctx, y, "steps", number, FG); y += ROW;
  text_number(number, pulse());
  row(ctx, y, "pulse", number, FG); y += ROW;
  text_bar(bar, power.charge_percent);
  snprintf(text, sizeof text, "%s%3d%%", bar, power.charge_percent);
  row(ctx, y, "power", text, power.is_charging ? HI : power.charge_percent <= LOW ? WARN : FG); y += ROW;

  if (!all) return;
  y += 4;
  const bool phone = connection_service_peek_pebble_app_connection();
  words(ctx, phone ? "~ $" : "~ $ no phone", s_small, phone ? DIM : WARN, EDGE, y, GTextAlignmentLeft);
  graphics_context_set_fill_color(ctx, FG);
  if (phone) graphics_fill_rect(ctx, GRect(EDGE + 32, y + 3, 8, 14), 0, GCornerNone);
}

static void again(void) { layer_mark_dirty(s_face); }
static void each_minute(struct tm *now, TimeUnits units) { again(); }
static void power_changed(BatteryChargeState power) { again(); }
static void phone_changed(bool connected) { again(); }
static void covered(AnimationProgress progress, void *context) { again(); }
static void uncovered(void *context) { again(); }

static void load(Window *window) {
  Layer *root = window_get_root_layer(window);
  s_big = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_HACK_60));
  s_font = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_HACK_18));
  s_small = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_HACK_14));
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
  window_stack_push(s_window, false);
  app_event_loop();
  window_destroy(s_window);
}
