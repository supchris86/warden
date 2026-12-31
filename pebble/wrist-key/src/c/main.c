/*
 * Wrist Key - unlock and lock Bitwarden on your PC from a Pebble, through Home Assistant.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 *
 * The watch holds no secrets: it sends an action name (and, for unlocking, the short code you key in) to the
 * phone, which calls your Home Assistant webhook. Home Assistant checks the code and tells your PC what to do.
 */
#include <pebble.h>
#include "totp.h"

#define ACTION_UNLOCK "unlock"
#define ACTION_LOCK "lock"
#define ACTION_STATUS "status"
#define ACTION_BACKUP "backup"
#define ACTION_AUTOLOCK_ON "autolock_on"
#define ACTION_AUTOLOCK_OFF "autolock_off"

#define MAX_CODE 6
#define PERSIST_TOTP_KEY 10        // the two-step secret's bytes
#define MAX_TOTP_KEY 64
#define PERSIST_INSTALLED 11      // set at the first launch: a new install has none

static bool s_first_run;

// ----- state -----

static Window *s_menu_win;
static MenuLayer *s_menu;

static Window *s_code_win;
static Layer *s_code_layer;
static int s_code_len = 4;           // from the settings on the phone; 0 = no code
static int s_code[MAX_CODE];
static int s_code_pos;

static Window *s_result_win;
static Layer *s_lock_layer;
static TextLayer *s_title, *s_detail;
static bool s_busy, s_ok, s_open;    // waiting; the answer; draw the padlock open
static int s_anim;                   // 0..10, the shackle lifting
static AppTimer *s_timer;
static char s_title_buf[32], s_detail_buf[96];

static Window *s_status_win;
static TextLayer *s_status_text;
static char s_status_buf[160];

static int s_autolock = -1;          // -1 unknown, 0 off, 1 on
static char s_running[24] = "", s_version[24] = "", s_backup[32] = "", s_pc[24] = "";

static Window *s_totp_win;
static Layer *s_totp_layer;
static uint8_t s_totp_key[MAX_TOTP_KEY];
static int s_totp_len;               // 0 = not set up
static char s_totp_buf[16];

// ----- talking to the phone -----

static void send_action(const char *action, const char *code) {
  DictionaryIterator *it;
  if (app_message_outbox_begin(&it) != APP_MSG_OK) return;
  dict_write_cstring(it, MESSAGE_KEY_ACTION, action);
  if (code) dict_write_cstring(it, MESSAGE_KEY_CODE, code);
  app_message_outbox_send();
}

// ----- the padlock -----

static void draw_padlock(Layer *layer, GContext *ctx) {
  GRect b = layer_get_bounds(layer);
  int cx = b.size.w / 2, w = 46, h = 36;
  int top = b.size.h / 2 - 2;
  GColor ink = s_busy ? PBL_IF_COLOR_ELSE(GColorDarkGray, GColorBlack)
                      : (s_ok ? PBL_IF_COLOR_ELSE(GColorIslamicGreen, GColorBlack) : PBL_IF_COLOR_ELSE(GColorRed, GColorBlack));
  graphics_context_set_stroke_color(ctx, ink);
  graphics_context_set_fill_color(ctx, ink);
  graphics_context_set_stroke_width(ctx, 5);

  // The shackle: lifted and swung open by s_anim/10 when unlocked.
  int lift = s_open ? (s_anim * 7) / 10 : 0;
  int r = 14;
  GRect arc = GRect(cx - r, top - 2 * r - 6 - lift, 2 * r, 2 * r);
  graphics_draw_arc(ctx, arc, GOvalScaleModeFitCircle, DEG_TO_TRIGANGLE(-90), DEG_TO_TRIGANGLE(90));
  int leg_top = top - r - 6 - lift;
  graphics_draw_line(ctx, GPoint(cx - r, leg_top), GPoint(cx - r, top));
  graphics_draw_line(ctx, GPoint(cx + r, leg_top), GPoint(cx + r, s_open ? leg_top + 6 : top));

  // The body, with a keyhole.
  graphics_fill_rect(ctx, GRect(cx - w / 2, top, w, h), 6, GCornersAll);
  graphics_context_set_fill_color(ctx, GColorWhite);
  graphics_fill_circle(ctx, GPoint(cx, top + 14), 5);
  graphics_fill_rect(ctx, GRect(cx - 2, top + 16, 5, 11), 0, GCornerNone);

  // While waiting: three dots under the padlock, one lit at a time.
  if (s_busy) {
    graphics_context_set_stroke_width(ctx, 1);
    for (int i = 0; i < 3; i++) {
      GPoint p = GPoint(cx - 12 + i * 12, top + h + 10);
      if ((s_anim / 3) % 3 == i) { graphics_context_set_fill_color(ctx, GColorBlack); graphics_fill_circle(ctx, p, 3); }
      else { graphics_context_set_stroke_color(ctx, PBL_IF_COLOR_ELSE(GColorLightGray, GColorBlack)); graphics_draw_circle(ctx, p, 3); }
    }
  }
}

static void tick(void *data) {
  s_timer = NULL;
  if (s_busy) { s_anim = (s_anim + 1) % 90; layer_mark_dirty(s_lock_layer); s_timer = app_timer_register(120, tick, NULL); return; }
  if (s_open && s_anim < 10) { s_anim++; layer_mark_dirty(s_lock_layer); s_timer = app_timer_register(30, tick, NULL); }
}

static void show_result(bool busy, bool ok, bool open, const char *title, const char *detail) {
  s_busy = busy; s_ok = ok; s_open = open; s_anim = 0;
  snprintf(s_title_buf, sizeof s_title_buf, "%s", title);
  snprintf(s_detail_buf, sizeof s_detail_buf, "%s", detail ? detail : "");
  if (!window_stack_contains_window(s_result_win)) window_stack_push(s_result_win, true);
  text_layer_set_text(s_title, s_title_buf);
  text_layer_set_text(s_detail, s_detail_buf);
  if (s_timer) app_timer_cancel(s_timer);
  s_timer = app_timer_register(busy ? 120 : 200, tick, NULL);
  layer_mark_dirty(s_lock_layer);
}

static void result_load(Window *w) {
  Layer *root = window_get_root_layer(w);
  GRect b = layer_get_bounds(root);
  s_lock_layer = layer_create(GRect(0, PBL_IF_ROUND_ELSE(14, 2), b.size.w, 104));
  layer_set_update_proc(s_lock_layer, draw_padlock);
  layer_add_child(root, s_lock_layer);
  int inset = PBL_IF_ROUND_ELSE(28, 6);
  s_title = text_layer_create(GRect(inset, PBL_IF_ROUND_ELSE(116, 104), b.size.w - 2 * inset, 30));
  text_layer_set_font(s_title, fonts_get_system_font(FONT_KEY_GOTHIC_24_BOLD));
  text_layer_set_text_alignment(s_title, GTextAlignmentCenter);
  layer_add_child(root, text_layer_get_layer(s_title));
  s_detail = text_layer_create(GRect(inset, PBL_IF_ROUND_ELSE(144, 132), b.size.w - 2 * inset, b.size.h - 132));
  text_layer_set_font(s_detail, fonts_get_system_font(FONT_KEY_GOTHIC_18));
  text_layer_set_text_alignment(s_detail, GTextAlignmentCenter);
  layer_add_child(root, text_layer_get_layer(s_detail));
}

static void result_unload(Window *w) {
  if (s_timer) { app_timer_cancel(s_timer); s_timer = NULL; }
  layer_destroy(s_lock_layer); text_layer_destroy(s_title); text_layer_destroy(s_detail);
}

// ----- the code -----

static void code_draw(Layer *layer, GContext *ctx) {
  GRect b = layer_get_bounds(layer);
  graphics_context_set_text_color(ctx, GColorBlack);
  graphics_draw_text(ctx, "Unlock code", fonts_get_system_font(FONT_KEY_GOTHIC_24_BOLD), GRect(0, PBL_IF_ROUND_ELSE(24, 10), b.size.w, 30),
                     GTextOverflowModeFill, GTextAlignmentCenter, NULL);
  int box = 22, gap = 6, total = s_code_len * box + (s_code_len - 1) * gap;
  int x0 = (b.size.w - total) / 2, y = b.size.h / 2 - 18;
  for (int i = 0; i < s_code_len; i++) {
    GRect r = GRect(x0 + i * (box + gap), y, box, 32);
    graphics_context_set_stroke_color(ctx, GColorBlack);
    if (i == s_code_pos) {
      graphics_context_set_fill_color(ctx, PBL_IF_COLOR_ELSE(GColorTiffanyBlue, GColorBlack));
      graphics_fill_rect(ctx, r, 4, GCornersAll);
      graphics_context_set_text_color(ctx, GColorWhite);
      char d[2] = { (char)('0' + s_code[i]), 0 };
      graphics_draw_text(ctx, d, fonts_get_system_font(FONT_KEY_GOTHIC_24_BOLD), GRect(r.origin.x, y - 1, box, 30), GTextOverflowModeFill, GTextAlignmentCenter, NULL);
    } else {
      graphics_draw_round_rect(ctx, r, 4);
      graphics_context_set_text_color(ctx, GColorBlack);
      // Digits already entered show as dots.
      graphics_draw_text(ctx, i < s_code_pos ? "\xE2\x80\xA2" : "", fonts_get_system_font(FONT_KEY_GOTHIC_24_BOLD), GRect(r.origin.x, y - 1, box, 30), GTextOverflowModeFill, GTextAlignmentCenter, NULL);
    }
  }
  graphics_context_set_text_color(ctx, PBL_IF_COLOR_ELSE(GColorDarkGray, GColorBlack));
  graphics_draw_text(ctx, "Up/Down: digit  Select: next", fonts_get_system_font(FONT_KEY_GOTHIC_14), GRect(8, y + 44, b.size.w - 16, 40),
                     GTextOverflowModeWordWrap, GTextAlignmentCenter, NULL);
}

static void code_up(ClickRecognizerRef r, void *c) { s_code[s_code_pos] = (s_code[s_code_pos] + 1) % 10; layer_mark_dirty(s_code_layer); }
static void code_down(ClickRecognizerRef r, void *c) { s_code[s_code_pos] = (s_code[s_code_pos] + 9) % 10; layer_mark_dirty(s_code_layer); }
static void code_back(ClickRecognizerRef r, void *c) {
  if (s_code_pos == 0) { window_stack_remove(s_code_win, true); return; }
  s_code_pos--; layer_mark_dirty(s_code_layer);
}
static void code_select(ClickRecognizerRef r, void *c) {
  if (s_code_pos < s_code_len - 1) { s_code_pos++; s_code[s_code_pos] = 0; layer_mark_dirty(s_code_layer); return; }
  char code[MAX_CODE + 1];
  for (int i = 0; i < s_code_len; i++) code[i] = (char)('0' + s_code[i]);
  code[s_code_len] = 0;
  window_stack_remove(s_code_win, false);
  show_result(true, false, false, "Unlocking", "Asking Home Assistant");
  send_action(ACTION_UNLOCK, code);
  memset(code, 0, sizeof code);
  memset(s_code, 0, sizeof s_code);
}
static void code_clicks(void *c) {
  window_single_repeating_click_subscribe(BUTTON_ID_UP, 150, code_up);
  window_single_repeating_click_subscribe(BUTTON_ID_DOWN, 150, code_down);
  window_single_click_subscribe(BUTTON_ID_SELECT, code_select);
  window_single_click_subscribe(BUTTON_ID_BACK, code_back);
}
static void code_load(Window *w) {
  Layer *root = window_get_root_layer(w);
  s_code_layer = layer_create(layer_get_bounds(root));
  layer_set_update_proc(s_code_layer, code_draw);
  layer_add_child(root, s_code_layer);
}
static void code_unload(Window *w) { layer_destroy(s_code_layer); }

static void start_unlock(void) {
  if (s_code_len <= 0) { show_result(true, false, false, "Unlocking", "Asking Home Assistant"); send_action(ACTION_UNLOCK, NULL); return; }
  memset(s_code, 0, sizeof s_code); s_code_pos = 0;
  window_stack_push(s_code_win, true);
}

// ----- status -----

static void status_refresh_text(void) {
  snprintf(s_status_buf, sizeof s_status_buf, "Vaultwarden\n%s%s%s\n\nLast backup\n%s\n\nPC: %s",
           s_running[0] ? s_running : "Checking…", s_version[0] ? " · " : "", s_version, s_backup[0] ? s_backup : "–", s_pc[0] ? s_pc : "–");
  if (s_status_text) text_layer_set_text(s_status_text, s_status_buf);
}
static void status_load(Window *w) {
  Layer *root = window_get_root_layer(w);
  GRect b = layer_get_bounds(root);
  s_status_text = text_layer_create(GRect(PBL_IF_ROUND_ELSE(20, 6), PBL_IF_ROUND_ELSE(26, 6), b.size.w - PBL_IF_ROUND_ELSE(40, 12), b.size.h - 12));
  text_layer_set_font(s_status_text, fonts_get_system_font(FONT_KEY_GOTHIC_18_BOLD));
  text_layer_set_text_alignment(s_status_text, PBL_IF_ROUND_ELSE(GTextAlignmentCenter, GTextAlignmentLeft));
  layer_add_child(root, text_layer_get_layer(s_status_text));
  status_refresh_text();
}
static void status_unload(Window *w) { text_layer_destroy(s_status_text); s_status_text = NULL; }

// ----- menu -----

// ----- the sign-in code (Vaultwarden two-step) -----

static void totp_draw(Layer *layer, GContext *ctx) {
  GRect b = layer_get_bounds(layer);
  int inset = PBL_IF_ROUND_ELSE(24, 8);
  graphics_context_set_text_color(ctx, GColorBlack);
  graphics_draw_text(ctx, "Sign-in code", fonts_get_system_font(FONT_KEY_GOTHIC_24_BOLD),
                     GRect(inset, PBL_IF_ROUND_ELSE(22, 8), b.size.w - 2 * inset, 30), GTextOverflowModeWordWrap, GTextAlignmentCenter, NULL);
  if (!s_totp_len) {
    graphics_draw_text(ctx, "Add your Vaultwarden two-step secret in Wrist Key's settings on your phone.", fonts_get_system_font(FONT_KEY_GOTHIC_18),
                       GRect(inset, PBL_IF_ROUND_ELSE(58, 44), b.size.w - 2 * inset, 100), GTextOverflowModeWordWrap, GTextAlignmentCenter, NULL);
    return;
  }
  time_t now = time(NULL);
  int left = 30 - (int)(now % 30);
  uint32_t code = totp_code(s_totp_key, s_totp_len, (uint64_t)now / 30, 6);
  snprintf(s_totp_buf, sizeof s_totp_buf, "%03lu %03lu", (unsigned long)(code / 1000), (unsigned long)(code % 1000));
  int cy = b.size.h / 2 - 22;
  graphics_draw_text(ctx, s_totp_buf, fonts_get_system_font(FONT_KEY_LECO_32_BOLD_NUMBERS),
                     GRect(0, cy, b.size.w, 40), GTextOverflowModeFill, GTextAlignmentCenter, NULL);
  // Time left: a bar that empties, red for the last five seconds.
  int bw = b.size.w - 2 * PBL_IF_ROUND_ELSE(40, 20), bx = (b.size.w - bw) / 2, by = cy + 52;
  graphics_context_set_fill_color(ctx, PBL_IF_COLOR_ELSE(GColorLightGray, GColorBlack));
  graphics_fill_rect(ctx, GRect(bx, by, bw, 6), 3, GCornersAll);
  graphics_context_set_fill_color(ctx, PBL_IF_COLOR_ELSE(left <= 5 ? GColorRed : GColorTiffanyBlue, GColorBlack));
  graphics_fill_rect(ctx, GRect(bx, by, bw * left / 30, 6), 3, GCornersAll);
#ifndef PBL_COLOR
  graphics_context_set_fill_color(ctx, GColorWhite);
  graphics_fill_rect(ctx, GRect(bx + bw * left / 30, by + 1, bw - bw * left / 30, 4), 0, GCornerNone);
#endif
  char secs[24];
  snprintf(secs, sizeof secs, "New code in %ds", left);
  graphics_draw_text(ctx, secs, fonts_get_system_font(FONT_KEY_GOTHIC_18),
                     GRect(inset, by + 10, b.size.w - 2 * inset, 24), GTextOverflowModeFill, GTextAlignmentCenter, NULL);
}

// One second tick for the whole app while a two-step key is set: the home screen's card and the code screen count
// down, and the watch buzzes once when a new code starts (only while one of them is on screen).
static void totp_tick(struct tm *t, TimeUnits u) {
  if (s_totp_layer) layer_mark_dirty(s_totp_layer);
  Window *top = window_stack_get_top_window();
  if (s_menu && top == s_menu_win) layer_mark_dirty(menu_layer_get_layer(s_menu));
  if (s_totp_len && time(NULL) % 30 == 0 && (top == s_menu_win || top == s_totp_win)) vibes_short_pulse();
}
static void totp_ticking(void) {
  if (s_totp_len) tick_timer_service_subscribe(SECOND_UNIT, totp_tick);
  else tick_timer_service_unsubscribe();
}

static void totp_load(Window *w) {
  Layer *root = window_get_root_layer(w);
  s_totp_layer = layer_create(layer_get_bounds(root));
  layer_set_update_proc(s_totp_layer, totp_draw);
  layer_add_child(root, s_totp_layer);
  light_enable_interaction();
}
static void totp_unload(Window *w) {
  layer_destroy(s_totp_layer); s_totp_layer = NULL;
  memset(s_totp_buf, 0, sizeof s_totp_buf);
}

static void totp_load_key(void) {
  s_totp_len = persist_exists(PERSIST_TOTP_KEY) ? persist_read_data(PERSIST_TOTP_KEY, s_totp_key, MAX_TOTP_KEY) : 0;
  if (s_totp_len < 0) s_totp_len = 0;
}

enum { ROW_UNLOCK, ROW_CODE, ROW_LOCK, ROW_STATUS, ROW_BACKUP, ROW_AUTOLOCK, ROW_COUNT };

// Once the two-step key is set, the authenticator is the home screen's first row (a card with the live code) and the
// other options follow it; before that, "Sign-in code" sits second and says to set it up.
static const int s_order_plain[] = { ROW_UNLOCK, ROW_CODE, ROW_LOCK, ROW_STATUS, ROW_BACKUP, ROW_AUTOLOCK };
static const int s_order_code[] = { ROW_CODE, ROW_UNLOCK, ROW_LOCK, ROW_STATUS, ROW_BACKUP, ROW_AUTOLOCK };
static int row_at(int i) { return (s_totp_len ? s_order_code : s_order_plain)[i]; }
#define CARD_H PBL_IF_ROUND_ELSE(92, 84)

static uint16_t menu_rows(MenuLayer *m, uint16_t s, void *c) { return ROW_COUNT; }
static int16_t menu_height(MenuLayer *m, MenuIndex *i, void *c) {
  if (s_totp_len && row_at(i->row) == ROW_CODE) return CARD_H;
  return PBL_IF_ROUND_ELSE(menu_layer_is_index_selected(m, i) ? MENU_CELL_ROUND_FOCUSED_SHORT_CELL_HEIGHT : MENU_CELL_ROUND_UNFOCUSED_TALL_CELL_HEIGHT, 44);
}

// The authenticator card: its name, the code in large digits and the time left as a bar (red for the last five seconds).
static void draw_code_card(GContext *ctx, const Layer *cell) {
  GRect b = layer_get_bounds(cell);
  bool hi = menu_cell_layer_is_highlighted(cell);
  GColor ink = hi ? GColorWhite : GColorBlack;
  int inset = PBL_IF_ROUND_ELSE(30, 8);
  time_t now = time(NULL);
  int left = 30 - (int)(now % 30);
  uint32_t code = totp_code(s_totp_key, s_totp_len, (uint64_t)now / 30, 6);
  char buf[16];
  snprintf(buf, sizeof buf, "%03lu %03lu", (unsigned long)(code / 1000), (unsigned long)(code % 1000));
  graphics_context_set_text_color(ctx, hi ? GColorWhite : PBL_IF_COLOR_ELSE(GColorDarkGray, GColorBlack));
  graphics_draw_text(ctx, "Authenticator", fonts_get_system_font(FONT_KEY_GOTHIC_14_BOLD), GRect(inset, 2, b.size.w - 2 * inset, 18),
                     GTextOverflowModeFill, PBL_IF_ROUND_ELSE(GTextAlignmentCenter, GTextAlignmentLeft), NULL);
  graphics_context_set_text_color(ctx, ink);
  graphics_draw_text(ctx, buf, fonts_get_system_font(FONT_KEY_LECO_32_BOLD_NUMBERS), GRect(0, 18, b.size.w, 40),
                     GTextOverflowModeFill, GTextAlignmentCenter, NULL);
  int bw = b.size.w - 2 * PBL_IF_ROUND_ELSE(44, 14), bx = (b.size.w - bw) / 2, by = 62;
  graphics_context_set_stroke_color(ctx, ink);
  graphics_context_set_fill_color(ctx, hi ? PBL_IF_COLOR_ELSE(GColorPictonBlue, GColorBlack) : PBL_IF_COLOR_ELSE(GColorLightGray, GColorWhite));
  graphics_fill_rect(ctx, GRect(bx, by, bw, 6), 3, GCornersAll);
#ifndef PBL_COLOR
  graphics_draw_round_rect(ctx, GRect(bx, by, bw, 6), 3);
#endif
  graphics_context_set_fill_color(ctx, PBL_IF_COLOR_ELSE(left <= 5 ? GColorRed : (hi ? GColorWhite : GColorTiffanyBlue), ink));
  graphics_fill_rect(ctx, GRect(bx, by, bw * left / 30, 6), 3, GCornersAll);
  char secs[8];
  snprintf(secs, sizeof secs, "%ds", left);
  graphics_context_set_text_color(ctx, hi ? GColorWhite : PBL_IF_COLOR_ELSE(GColorDarkGray, GColorBlack));
  graphics_draw_text(ctx, secs, fonts_get_system_font(FONT_KEY_GOTHIC_14), GRect(b.size.w - inset - 30, 2, 30, 18), GTextOverflowModeFill, GTextAlignmentRight, NULL);
}

// Each option's icon, drawn (so it inverts with the highlight on every watch): 22 px, at (x, y) top-left.
static void draw_icon(GContext *ctx, int row, int x, int y, GColor ink) {
  graphics_context_set_stroke_color(ctx, ink);
  graphics_context_set_fill_color(ctx, ink);
  graphics_context_set_stroke_width(ctx, 2);
  switch (row) {
    case ROW_UNLOCK: case ROW_LOCK: { // a padlock, its shackle swung open for Unlock
      graphics_fill_rect(ctx, GRect(x + 3, y + 10, 16, 12), 2, GCornersAll);
      if (row == ROW_LOCK) {
        graphics_draw_arc(ctx, GRect(x + 6, y + 1, 10, 12), GOvalScaleModeFitCircle, DEG_TO_TRIGANGLE(-90), DEG_TO_TRIGANGLE(90));
        graphics_draw_line(ctx, GPoint(x + 6, y + 7), GPoint(x + 6, y + 10));
        graphics_draw_line(ctx, GPoint(x + 15, y + 7), GPoint(x + 15, y + 10));
      } else { // lifted and swung to the right: only one leg still in the body
        graphics_draw_arc(ctx, GRect(x + 11, y - 2, 10, 12), GOvalScaleModeFitCircle, DEG_TO_TRIGANGLE(-90), DEG_TO_TRIGANGLE(90));
        graphics_draw_line(ctx, GPoint(x + 11, y + 4), GPoint(x + 11, y + 10));
      }
      break;
    }
    case ROW_CODE: { // a key
      graphics_draw_circle(ctx, GPoint(x + 6, y + 15), 5);
      graphics_draw_line(ctx, GPoint(x + 10, y + 11), GPoint(x + 20, y + 1));
      graphics_draw_line(ctx, GPoint(x + 16, y + 5), GPoint(x + 19, y + 8));
      graphics_draw_line(ctx, GPoint(x + 13, y + 8), GPoint(x + 15, y + 10));
      break;
    }
    case ROW_STATUS: { // a server: two stacked units with lights
      graphics_draw_round_rect(ctx, GRect(x + 2, y + 2, 18, 8), 2);
      graphics_draw_round_rect(ctx, GRect(x + 2, y + 13, 18, 8), 2);
      graphics_fill_rect(ctx, GRect(x + 5, y + 5, 3, 2), 0, GCornerNone);
      graphics_fill_rect(ctx, GRect(x + 5, y + 16, 3, 2), 0, GCornerNone);
      break;
    }
    case ROW_BACKUP: { // an arrow up into a tray
      graphics_draw_line(ctx, GPoint(x + 11, y + 2), GPoint(x + 11, y + 14));
      graphics_draw_line(ctx, GPoint(x + 6, y + 7), GPoint(x + 11, y + 2));
      graphics_draw_line(ctx, GPoint(x + 16, y + 7), GPoint(x + 11, y + 2));
      graphics_draw_line(ctx, GPoint(x + 2, y + 13), GPoint(x + 2, y + 20));
      graphics_draw_line(ctx, GPoint(x + 2, y + 20), GPoint(x + 20, y + 20));
      graphics_draw_line(ctx, GPoint(x + 20, y + 20), GPoint(x + 20, y + 13));
      break;
    }
    case ROW_AUTOLOCK: { // a house
      graphics_draw_line(ctx, GPoint(x + 1, y + 11), GPoint(x + 11, y + 2));
      graphics_draw_line(ctx, GPoint(x + 11, y + 2), GPoint(x + 21, y + 11));
      graphics_draw_rect(ctx, GRect(x + 4, y + 10, 14, 11));
      graphics_fill_rect(ctx, GRect(x + 9, y + 14, 4, 7), 0, GCornerNone);
      break;
    }
  }
}

static void menu_draw(GContext *ctx, const Layer *cell, MenuIndex *i, void *c) {
  int row = row_at(i->row);
  if (s_totp_len && row == ROW_CODE) { draw_code_card(ctx, cell); return; }
  const char *title = "", *sub = "";
  switch (row) {
    case ROW_UNLOCK: title = "Unlock vault"; sub = "Bitwarden on your PC"; break;
    case ROW_CODE: title = "Sign-in code"; sub = "Set up on your phone"; break;
    case ROW_LOCK: title = "Lock PC + vault"; sub = "Lock screen and Bitwarden"; break;
    case ROW_STATUS: title = "Vaultwarden"; sub = s_running[0] ? s_running : "Status and last backup"; break;
    case ROW_BACKUP: title = "Back up now"; sub = "Vaultwarden add-on"; break;
    case ROW_AUTOLOCK: title = "Auto-lock"; sub = s_autolock < 0 ? "When you leave home" : (s_autolock ? "On: locks when you leave" : "Off"); break;
  }
#ifdef PBL_ROUND
  menu_cell_basic_draw(ctx, cell, title, sub, NULL); // round screens keep the centred rows
#else
  // The icon before the words, as menu_cell_basic_draw lays them out (title Gothic 24 bold, subtitle Gothic 18).
  GRect b = layer_get_bounds(cell);
  GColor ink = menu_cell_layer_is_highlighted(cell) ? GColorWhite : GColorBlack;
  draw_icon(ctx, row, 6, (b.size.h - 22) / 2, ink);
  graphics_context_set_text_color(ctx, ink);
  graphics_draw_text(ctx, title, fonts_get_system_font(FONT_KEY_GOTHIC_24_BOLD), GRect(36, -6, b.size.w - 40, 28), GTextOverflowModeTrailingEllipsis, GTextAlignmentLeft, NULL);
  graphics_draw_text(ctx, sub, fonts_get_system_font(FONT_KEY_GOTHIC_18), GRect(36, 18, b.size.w - 40, 22), GTextOverflowModeTrailingEllipsis, GTextAlignmentLeft, NULL);
#endif
}

static void menu_select(MenuLayer *m, MenuIndex *i, void *c) {
  switch (row_at(i->row)) {
    case ROW_UNLOCK: start_unlock(); break;
    case ROW_CODE: window_stack_push(s_totp_win, true); break;
    case ROW_LOCK: show_result(true, false, false, "Locking", "Asking Home Assistant"); send_action(ACTION_LOCK, NULL); break;
    case ROW_STATUS: window_stack_push(s_status_win, true); send_action(ACTION_STATUS, NULL); break;
    case ROW_BACKUP: show_result(true, false, false, "Backing up", "This takes a minute"); send_action(ACTION_BACKUP, NULL); break;
    case ROW_AUTOLOCK:
      show_result(true, false, false, "Auto-lock", s_autolock == 1 ? "Turning off" : "Turning on");
      send_action(s_autolock == 1 ? ACTION_AUTOLOCK_OFF : ACTION_AUTOLOCK_ON, NULL);
      break;
  }
}

static void menu_load(Window *w) {
  Layer *root = window_get_root_layer(w);
  s_menu = menu_layer_create(layer_get_bounds(root));
  menu_layer_set_callbacks(s_menu, NULL, (MenuLayerCallbacks){ .get_num_rows = menu_rows, .get_cell_height = menu_height, .draw_row = menu_draw, .select_click = menu_select });
#ifdef PBL_COLOR
  menu_layer_set_highlight_colors(s_menu, GColorTiffanyBlue, GColorWhite);
#endif
  menu_layer_set_click_config_onto_window(s_menu, w);
  layer_add_child(root, menu_layer_get_layer(s_menu));
}
static void menu_unload(Window *w) { menu_layer_destroy(s_menu); }

// ----- answers from the phone -----

static void copy_str(DictionaryIterator *it, uint32_t key, char *buf, size_t size) {
  Tuple *t = dict_find(it, key);
  if (t && t->type == TUPLE_CSTRING) snprintf(buf, size, "%s", t->value->cstring);
}

static void inbox(DictionaryIterator *it, void *c) {
  Tuple *t;
  if ((t = dict_find(it, MESSAGE_KEY_CODE_LEN))) s_code_len = t->value->int32 > MAX_CODE ? MAX_CODE : (int)t->value->int32;
  if ((t = dict_find(it, MESSAGE_KEY_AUTOLOCK))) s_autolock = t->value->int32 ? 1 : 0;
  // The two-step secret, decoded on the phone. Kept in the watch's storage so codes work without the phone.
  // A new install: the phone may still have a key from before; it isn't taken, and the phone is told to forget it.
  bool fresh = s_first_run && dict_find(it, MESSAGE_KEY_READY);
  if (fresh) {
    s_first_run = false;
    DictionaryIterator *out;
    if (app_message_outbox_begin(&out) == APP_MSG_OK) { dict_write_uint8(out, MESSAGE_KEY_FIRST_RUN, 1); app_message_outbox_send(); }
  }
  if (!fresh && (t = dict_find(it, MESSAGE_KEY_TOTP_SECRET)) && t->type == TUPLE_BYTE_ARRAY && t->length > 0 && t->length <= MAX_TOTP_KEY) {
    memcpy(s_totp_key, t->value->data, t->length); s_totp_len = t->length;
    persist_write_data(PERSIST_TOTP_KEY, s_totp_key, s_totp_len);
    totp_ticking();
  }
  if ((t = dict_find(it, MESSAGE_KEY_TOTP_CLEAR)) && t->value->int32) {
    memset(s_totp_key, 0, sizeof s_totp_key); s_totp_len = 0; persist_delete(PERSIST_TOTP_KEY);
    totp_ticking();
  }
  if (s_totp_layer) layer_mark_dirty(s_totp_layer);
  copy_str(it, MESSAGE_KEY_RUNNING, s_running, sizeof s_running);
  copy_str(it, MESSAGE_KEY_VERSION, s_version, sizeof s_version);
  copy_str(it, MESSAGE_KEY_LAST_BACKUP, s_backup, sizeof s_backup);
  copy_str(it, MESSAGE_KEY_PC_STATE, s_pc, sizeof s_pc);
  status_refresh_text();
  if (s_menu) menu_layer_reload_data(s_menu);

  if ((t = dict_find(it, MESSAGE_KEY_RESULT_OK)) && window_stack_contains_window(s_result_win)) {
    bool ok = t->value->int32 != 0;
    Tuple *text = dict_find(it, MESSAGE_KEY_RESULT_TEXT);
    bool unlocked = ok && strcmp(s_title_buf, "Unlocking") == 0;
    const char *title = !ok ? "Didn't work" : (unlocked ? "Unlocked" : (strcmp(s_title_buf, "Locking") == 0 ? "Locked" : "Done"));
    show_result(false, ok, unlocked, title, text ? text->value->cstring : "");
    if (ok) vibes_double_pulse(); else vibes_long_pulse();
  }
}

static void outbox_failed(DictionaryIterator *it, AppMessageResult reason, void *c) {
  if (window_stack_contains_window(s_result_win) && s_busy) {
    show_result(false, false, false, "No phone", "Open the Pebble app on your phone and try again");
    vibes_long_pulse();
  }
}

#ifdef WK_DEMO
// Screenshots: step through each screen with made-up answers.
static int s_demo;
static void demo_step(void *d) {
  switch (s_demo++) {
    case 0: break;
    case 1: start_unlock(); s_code[0] = 4; s_code[1] = 2; s_code_pos = 2; s_code[2] = 7; layer_mark_dirty(s_code_layer); break;
    case 2: window_stack_remove(s_code_win, false); show_result(true, false, false, "Unlocking", "Asking Home Assistant"); break;
    case 3: show_result(false, true, true, "Unlocked", "Bitwarden is open on DESKTOP-CHRIS"); break;
    case 4: show_result(false, false, false, "Didn't work", "Your PC is locked. Unlock Windows first."); break;
    case 5: window_stack_pop(false);
      snprintf(s_running, sizeof s_running, "Running"); snprintf(s_version, sizeof s_version, "1.35.2");
      snprintf(s_backup, sizeof s_backup, "Today 9:41 PM"); snprintf(s_pc, sizeof s_pc, "Unlocked");
      window_stack_push(s_status_win, true); break;
    case 6: window_stack_pop(false);
      // RFC 6238's test secret, so the screenshot shows a real-looking code.
      memcpy(s_totp_key, "12345678901234567890", 20); s_totp_len = 20; totp_ticking();
      menu_layer_reload_data(s_menu); menu_layer_set_selected_index(s_menu, MenuIndex(0, 1), MenuRowAlignNone, false); break; // the home screen with the authenticator on top
    case 7: window_stack_push(s_totp_win, true); break;
    default: return;
  }
  app_timer_register(8000, demo_step, NULL);
}
#endif

static void init(void) {
  s_menu_win = window_create();
  window_set_window_handlers(s_menu_win, (WindowHandlers){ .load = menu_load, .unload = menu_unload });
  s_code_win = window_create();
  window_set_click_config_provider(s_code_win, code_clicks);
  window_set_window_handlers(s_code_win, (WindowHandlers){ .load = code_load, .unload = code_unload });
  s_result_win = window_create();
  window_set_window_handlers(s_result_win, (WindowHandlers){ .load = result_load, .unload = result_unload });
  s_totp_win = window_create();
  window_set_window_handlers(s_totp_win, (WindowHandlers){ .load = totp_load, .unload = totp_unload });
  totp_load_key();
  totp_ticking();
  s_first_run = !persist_exists(PERSIST_INSTALLED);
  if (s_first_run) persist_write_int(PERSIST_INSTALLED, 1);
  s_status_win = window_create();
  window_set_window_handlers(s_status_win, (WindowHandlers){ .load = status_load, .unload = status_unload });

  app_message_register_inbox_received(inbox);
  app_message_register_outbox_failed(outbox_failed);
  app_message_open(256, 128);
  window_stack_push(s_menu_win, true);
#ifdef WK_DEMO
  s_autolock = 1;
  app_timer_register(1500, demo_step, NULL);
#endif
}

static void deinit(void) {
  window_destroy(s_totp_win); window_destroy(s_status_win); window_destroy(s_result_win); window_destroy(s_code_win); window_destroy(s_menu_win);
}

int main(void) { init(); app_event_loop(); deinit(); }
