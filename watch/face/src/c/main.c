#include <pebble.h>
#include "text.h"

// The watch has 64 colours, and these are the nearest to the launcher's and the desktop's. Lines are DIM and not their darker
// green, because the screen has no light of its own in the day.
#define FG GColorMalachite
#define DIM GColorIslamicGreen
#define HI GColorMintGreen
#define WARN GColorIcterine

#define LOW 20  // percent

static Window *s_window;
static Layer *s_face;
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
  // Something coming up on the timeline covers the bottom, where the battery and the prompt are.
  const bool all = layer_get_unobstructed_bounds(layer).size.h >= PBL_DISPLAY_HEIGHT;
  const time_t now = time(NULL);
  const struct tm *t = localtime(&now);
  const bool day = clock_is_24h_style();
  char text[16];

  named(ctx, GRect(4, 10, 192, 92), "clock");
  snprintf(text, sizeof text, day ? "%02d:%02d" : "%d:%02d", text_hour(t->tm_hour, day), t->tm_min);
  words(ctx, text, s_big, FG, GRect(10, 7, 184, 70), GTextAlignmentLeft);
  text_date(text, t->tm_wday, t->tm_mday, t->tm_mon);
  words(ctx, text, s_font, FG, GRect(60, 75, 128, 24), GTextAlignmentRight);
  if (!day) words(ctx, t->tm_hour < 12 ? "am" : "pm", s_font, DIM, GRect(12, 75, 40, 24), GTextAlignmentLeft);

  named(ctx, GRect(4, 114, 92, 36), "steps");
  text_number(text, steps());
  words(ctx, text, s_font, FG, GRect(12, 123, 82, 24), GTextAlignmentLeft);
  named(ctx, GRect(104, 114, 92, 36), "pulse");
  text_number(text, pulse());
  words(ctx, text, s_font, FG, GRect(112, 123, 82, 24), GTextAlignmentLeft);
  if (!all) return;

  named(ctx, GRect(4, 162, 192, 34), "battery");
  const BatteryChargeState power = battery_state_service_peek();
  const GColor colour = power.is_charging ? HI : power.charge_percent <= LOW ? WARN : DIM;
  graphics_context_set_fill_color(ctx, colour);
  graphics_fill_rect(ctx, GRect(12, 176, text_bar(power.charge_percent, 130), 10), 0, GCornerNone);
  snprintf(text, sizeof text, "%d%%", power.charge_percent);
  words(ctx, text, s_font, gcolor_equal(colour, DIM) ? FG : colour, GRect(142, 169, 48, 24), GTextAlignmentRight);

  const bool phone = connection_service_peek_pebble_app_connection();
  words(ctx, ">", s_font, FG, GRect(6, 201, 14, 24), GTextAlignmentLeft);
  if (!phone) { words(ctx, "no phone", s_font, WARN, GRect(26, 201, 160, 24), GTextAlignmentLeft); return; }
  graphics_context_set_fill_color(ctx, FG);
  graphics_fill_rect(ctx, GRect(26, 205, 2, 17), 0, GCornerNone);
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
  window_stack_push(s_window, false);
  app_event_loop();
  window_destroy(s_window);
}
