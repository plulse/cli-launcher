#include <pebble.h>
#include "lines.h"

// The keys and kinds of messages.md.
enum { KIND = 1, VERSION, ID, DONE, MINUTES, TIMER, COMMAND, LINES, SAID };
enum { SAY_HELLO = 1, SAY_TICK, SAY_TIMER, SAY_RUN, GOT_STATE = 10, GOT_SAID };
#define RULES 1

#define FG GColorMalachite
#define DIM GColorIslamicGreen
#define DARK GColorDarkGreen
#define HI GColorMintGreen
#define WARN GColorIcterine

enum { TASKS, CLOCK, RUN, SECTIONS };
static const int CHOICES[] = { 1, 3, 5, 10, 15, 20, 30, 45, 60 };

static Window *s_window, *s_choose, *s_read;
static ScrollLayer *s_scroll;
static TextLayer *s_words;
static MenuLayer *s_menu, *s_choices;
static StatusBarLayer *s_status;
static TextLayer *s_note;
static AppTimer *s_note_timer;
static GFont s_font, s_small, s_japanese;
static char s_text[MAX_LINES + 1], s_said[64], s_all[160];
static List s_list;
static time_t s_end;
static bool s_known, s_waiting, s_failed;

static GFont font_for(const char *text) {
  return lines_japanese(text) ? s_japanese : s_font;
}

// A line at the bottom, which goes away by itself.
static void hide_note(void *data) {
  s_note_timer = NULL;
  layer_set_hidden(text_layer_get_layer(s_note), true);
}

static void note(const char *text, GColor colour) {
  snprintf(s_said, sizeof s_said, "%s", text);
  text_layer_set_font(s_note, lines_japanese(s_said) ? s_japanese : s_small);
  text_layer_set_text_color(s_note, colour);
  text_layer_set_text(s_note, s_said);
  layer_set_hidden(text_layer_get_layer(s_note), false);
  if (s_note_timer) app_timer_cancel(s_note_timer);
  s_note_timer = app_timer_register(5000, hide_note, NULL);
}

// What to say to the phone. Only one thing at a time, so that a second press can't hit a list that is about to change.
static void send(int kind, int key, const char *text, int number) {
  if (s_waiting) return;
  DictionaryIterator *out;
  if (app_message_outbox_begin(&out) != APP_MSG_OK) { note("not sent, try again", WARN); return; }
  dict_write_uint8(out, KIND, kind);
  if (kind == SAY_HELLO) dict_write_uint8(out, VERSION, RULES);
  if (text) dict_write_cstring(out, key, text);
  if (kind == SAY_TICK) dict_write_uint8(out, DONE, number);
  if (kind == SAY_TIMER) dict_write_uint16(out, MINUTES, number);
  if (app_message_outbox_send() != APP_MSG_OK) { note("not sent, try again", WARN); return; }
  s_waiting = true;
  s_failed = false;
}

static void sent(DictionaryIterator *it, void *context) { s_waiting = false; }

static void not_sent(DictionaryIterator *it, AppMessageResult why, void *context) {
  s_waiting = false;
  s_failed = true;
  menu_layer_reload_data(s_menu);
  if (!connection_service_peek_pebble_app_connection()) note("phone not connected", WARN);
  else note("not sent. On the phone: options, watch", WARN);
}

static void each_second(struct tm *now, TimeUnits units);
static void set_timer(time_t end) {
  s_end = end;
  // Counting down wakes the watch every second, so only while there is something to count.
  if (end > time(NULL)) tick_timer_service_subscribe(SECOND_UNIT, each_second);
  else tick_timer_service_unsubscribe();
}

static void each_second(struct tm *now, TimeUnits units) {
  if (s_end <= time(NULL)) set_timer(s_end);
  layer_mark_dirty(menu_layer_get_layer(s_menu));
}

static void received(DictionaryIterator *it, void *context) {
  Tuple *kind = dict_find(it, KIND);
  if (!kind) return;
  if (kind->value->uint8 == GOT_SAID) {
    Tuple *said = dict_find(it, SAID);
    if (said && said->type == TUPLE_CSTRING) note(said->value->cstring, HI);
    return;
  }
  Tuple *version = dict_find(it, VERSION), *timer = dict_find(it, TIMER), *lines = dict_find(it, LINES);
  if (kind->value->uint8 != GOT_STATE || !version || !timer || !lines || lines->type != TUPLE_CSTRING) return;
  if (version->value->uint8 != RULES) { note("update CLI Watch and CLI Launcher", WARN); return; }
  snprintf(s_text, sizeof s_text, "%s", lines->value->cstring);
  lines_read(&s_list, s_text);
  s_known = true;
  set_timer(timer->value->uint32);
  menu_layer_reload_data(s_menu);
}

static void dropped(AppMessageResult why, void *context) { note("the phone's answer was lost", WARN); }

// The menu.

static uint16_t sections(MenuLayer *menu, void *context) { return SECTIONS; }

static uint16_t rows(MenuLayer *menu, uint16_t section, void *context) {
  if (section == TASKS) return s_list.task_count ? s_list.task_count : 1;
  return section == CLOCK ? 1 : s_list.command_count;
}

static int16_t header_height(MenuLayer *menu, uint16_t section, void *context) {
  return section == RUN && !s_list.command_count ? 0 : 22;
}

#define EDGE 6
#define BOX 42
// Two lines of a task. Holding the middle button shows the rest.
static GSize words_size(const char *words) {
  return graphics_text_layout_get_content_size(words, font_for(words), GRect(0, 0, PBL_DISPLAY_WIDTH - BOX - EDGE, 46), GTextOverflowModeTrailingEllipsis, GTextAlignmentLeft);
}

static int16_t row_height(MenuLayer *menu, MenuIndex *at, void *context) {
  if (at->section != TASKS || !s_list.task_count) return 34;
  const Task *t = &s_list.tasks[at->row];
  return words_size(t->words).h + 12 + (*t->when ? 16 : 0);
}

static void draw_header(GContext *ctx, const Layer *cell, uint16_t section, void *context) {
  char name[32];
  if (section == TASKS && s_list.more) snprintf(name, sizeof name, "today  +%d on the phone", s_list.more);
  else snprintf(name, sizeof name, "%s", section == TASKS ? "today" : section == CLOCK ? "timer" : "run");
  GRect box = layer_get_bounds(cell);
  graphics_context_set_fill_color(ctx, GColorBlack);
  graphics_fill_rect(ctx, box, 0, GCornerNone);
  graphics_context_set_text_color(ctx, DIM);
  graphics_draw_text(ctx, name, s_small, GRect(EDGE, 2, box.size.w - EDGE, 18), GTextOverflowModeTrailingEllipsis, GTextAlignmentLeft, NULL);
  graphics_context_set_stroke_color(ctx, DARK);
  graphics_draw_line(ctx, GPoint(0, box.size.h - 1), GPoint(box.size.w, box.size.h - 1));
}

// A bright line around the chosen row, which should show in sunlight too.
static void border(GContext *ctx, const Layer *cell) {
  graphics_context_set_stroke_color(ctx, FG);
  graphics_draw_rect(ctx, layer_get_bounds(cell));
}

static void draw_line(GContext *ctx, const Layer *cell, const char *text, GColor colour, int left) {
  graphics_context_set_text_color(ctx, colour);
  graphics_draw_text(ctx, text, font_for(text), GRect(left, 5, layer_get_bounds(cell).size.w - left - EDGE, 24), GTextOverflowModeTrailingEllipsis, GTextAlignmentLeft, NULL);
}

static void draw_row(GContext *ctx, const Layer *cell, MenuIndex *at, void *context) {
  const bool on = menu_cell_layer_is_highlighted(cell);
  if (on) border(ctx, cell);
  if (at->section == TASKS && s_list.task_count) {
    const Task *t = &s_list.tasks[at->row];
    const int high = words_size(t->words).h;
    draw_line(ctx, cell, t->done ? "[x]" : "[ ]", on ? HI : DIM, EDGE - 2);
    graphics_context_set_text_color(ctx, on ? HI : t->done ? DIM : FG);
    graphics_draw_text(ctx, t->words, font_for(t->words), GRect(BOX, 5, PBL_DISPLAY_WIDTH - BOX - EDGE, high + 4), GTextOverflowModeTrailingEllipsis, GTextAlignmentLeft, NULL);
    graphics_context_set_text_color(ctx, t->late && !t->done ? WARN : on ? HI : DIM);
    graphics_draw_text(ctx, t->when, s_small, GRect(BOX, high + 7, PBL_DISPLAY_WIDTH - BOX - EDGE, 18), GTextOverflowModeTrailingEllipsis, GTextAlignmentLeft, NULL);
  } else if (at->section == TASKS) {
    draw_line(ctx, cell, s_known ? "nothing due" : s_failed ? "ask again" : "asking the phone", on ? HI : DIM, EDGE);
  } else if (at->section == CLOCK) {
    char left[12];
    lines_time(left, s_end - time(NULL));
    if (!s_end) draw_line(ctx, cell, "start", on ? HI : FG, EDGE);
    else if (s_end <= time(NULL)) draw_line(ctx, cell, "done", WARN, EDGE);
    else draw_line(ctx, cell, left, on ? HI : FG, EDGE);
  } else {
    draw_line(ctx, cell, s_list.commands[at->row], on ? HI : FG, EDGE);
  }
}

static void pressed(MenuLayer *menu, MenuIndex *at, void *context) {
  if (at->section == TASKS && !s_known) send(SAY_HELLO, 0, NULL, 0);
  else if (at->section == TASKS && s_list.task_count) send(SAY_TICK, ID, s_list.tasks[at->row].id, !s_list.tasks[at->row].done);
  else if (at->section == RUN) send(SAY_RUN, COMMAND, s_list.commands[at->row], 0);
  else if (at->section == CLOCK && s_end) send(SAY_TIMER, 0, NULL, 0);
  else if (at->section == CLOCK) window_stack_push(s_choose, true);
}

// All the words of one task.

static void held(MenuLayer *menu, MenuIndex *at, void *context) {
  if (at->section != TASKS || !s_list.task_count) return;
  const Task *t = &s_list.tasks[at->row];
  // A copy, because the list can change while this is open.
  snprintf(s_all, sizeof s_all, "%s%s%s", t->words, *t->when ? "\n\n" : "", t->when);
  window_stack_push(s_read, true);
}

static void read_load(Window *window) {
  Layer *root = window_get_root_layer(window);
  const GRect all = layer_get_bounds(root);
  s_scroll = scroll_layer_create(all);
  s_words = text_layer_create(GRect(EDGE, 4, all.size.w - 2 * EDGE, 1000));
  text_layer_set_background_color(s_words, GColorBlack);
  text_layer_set_text_color(s_words, FG);
  text_layer_set_font(s_words, font_for(s_all));
  text_layer_set_text(s_words, s_all);
  scroll_layer_set_content_size(s_scroll, GSize(all.size.w, text_layer_get_content_size(s_words).h + 16));
  scroll_layer_add_child(s_scroll, text_layer_get_layer(s_words));
  scroll_layer_set_shadow_hidden(s_scroll, true);
  scroll_layer_set_click_config_onto_window(s_scroll, window);
  layer_add_child(root, scroll_layer_get_layer(s_scroll));
}

static void read_unload(Window *window) {
  text_layer_destroy(s_words);
  scroll_layer_destroy(s_scroll);
}

// How long the timer should be.

static uint16_t choice_rows(MenuLayer *menu, uint16_t section, void *context) { return ARRAY_LENGTH(CHOICES); }
static int16_t choice_height(MenuLayer *menu, MenuIndex *at, void *context) { return 34; }

static void draw_choice(GContext *ctx, const Layer *cell, MenuIndex *at, void *context) {
  char text[16];
  if (menu_cell_layer_is_highlighted(cell)) border(ctx, cell);
  snprintf(text, sizeof text, "%d min", CHOICES[at->row]);
  draw_line(ctx, cell, text, menu_cell_layer_is_highlighted(cell) ? HI : FG, EDGE);
}

static void chosen(MenuLayer *menu, MenuIndex *at, void *context) {
  send(SAY_TIMER, 0, NULL, CHOICES[at->row]);
  window_stack_pop(true);
}

static MenuLayer *menu_in(Window *window, GRect box, MenuLayerCallbacks calls) {
  MenuLayer *menu = menu_layer_create(box);
  menu_layer_set_callbacks(menu, NULL, calls);
  menu_layer_set_normal_colors(menu, GColorBlack, FG);
  menu_layer_set_highlight_colors(menu, DARK, HI);
  menu_layer_set_click_config_onto_window(menu, window);
  layer_add_child(window_get_root_layer(window), menu_layer_get_layer(menu));
  return menu;
}

static void choose_load(Window *window) {
  s_choices = menu_in(window, layer_get_bounds(window_get_root_layer(window)), (MenuLayerCallbacks) {
    .get_num_rows = choice_rows, .get_cell_height = choice_height, .draw_row = draw_choice, .select_click = chosen,
  });
  menu_layer_set_selected_index(s_choices, MenuIndex(0, 3), MenuRowAlignCenter, false);
}

static void choose_unload(Window *window) { menu_layer_destroy(s_choices); }

static void load(Window *window) {
  Layer *root = window_get_root_layer(window);
  const GRect all = layer_get_bounds(root);
  s_font = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_HACK_18));
  s_small = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_HACK_14));
  s_japanese = fonts_load_custom_font(resource_get_handle(RESOURCE_ID_JAPANESE_16));
  s_status = status_bar_layer_create();
  status_bar_layer_set_colors(s_status, GColorBlack, FG);
  layer_add_child(root, status_bar_layer_get_layer(s_status));
  s_menu = menu_in(window, GRect(0, STATUS_BAR_LAYER_HEIGHT, all.size.w, all.size.h - STATUS_BAR_LAYER_HEIGHT), (MenuLayerCallbacks) {
    .get_num_sections = sections, .get_num_rows = rows, .get_header_height = header_height, .get_cell_height = row_height,
    .draw_header = draw_header, .draw_row = draw_row, .select_click = pressed, .select_long_click = held,
  });
  s_note = text_layer_create(GRect(0, all.size.h - 38, all.size.w, 38));
  text_layer_set_background_color(s_note, GColorBlack);
  text_layer_set_text_alignment(s_note, GTextAlignmentCenter);
  layer_set_hidden(text_layer_get_layer(s_note), true);
  layer_add_child(root, text_layer_get_layer(s_note));
}

static void unload(Window *window) {
  text_layer_destroy(s_note);
  menu_layer_destroy(s_menu);
  status_bar_layer_destroy(s_status);
  fonts_unload_custom_font(s_font);
  fonts_unload_custom_font(s_small);
  fonts_unload_custom_font(s_japanese);
}

int main(void) {
  s_window = window_create();
  window_set_background_color(s_window, GColorBlack);
  window_set_window_handlers(s_window, (WindowHandlers) { .load = load, .unload = unload });
  s_choose = window_create();
  window_set_background_color(s_choose, GColorBlack);
  window_set_window_handlers(s_choose, (WindowHandlers) { .load = choose_load, .unload = choose_unload });
  s_read = window_create();
  window_set_background_color(s_read, GColorBlack);
  window_set_window_handlers(s_read, (WindowHandlers) { .load = read_load, .unload = read_unload });
  window_stack_push(s_window, true);

  app_touch_navigation_enable(true);
  app_message_register_inbox_received(received);
  app_message_register_inbox_dropped(dropped);
  app_message_register_outbox_sent(sent);
  app_message_register_outbox_failed(not_sent);
  if (app_message_open(MAX_LINES + 96, 128) == APP_MSG_OK) send(SAY_HELLO, 0, NULL, 0);
  else note("messages can't be opened", WARN);

  app_event_loop();
  app_message_deregister_callbacks();
  window_destroy(s_read);
  window_destroy(s_choose);
  window_destroy(s_window);
}
