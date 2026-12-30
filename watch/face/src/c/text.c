#include "text.h"
#include <stdio.h>

void text_number(char out[16], int number) {
  if (number < 0) snprintf(out, 16, "--");
  else if (number < 1000) snprintf(out, 16, "%d", number);
  else if (number < 1000000) snprintf(out, 16, "%d,%03d", number / 1000, number % 1000);
  else snprintf(out, 16, "999,999");
}

// Empty only at 0 and full only at 100, so that neither is said too early.
void text_bar(char out[CELLS + 3], int percent) {
  int full = (percent * CELLS + 50) / 100;
  if (percent > 0 && full < 1) full = 1;
  if (percent < 100 && full >= CELLS) full = CELLS - 1;
  if (percent <= 0) full = 0;
  if (full > CELLS) full = CELLS;
  out[0] = '[';
  for (int i = 0; i < CELLS; i++) out[i + 1] = i < full ? '#' : '-';
  out[CELLS + 1] = ']';
  out[CELLS + 2] = 0;
}

void text_date(char out[16], int weekday, int day, int month) {
  static const char DAYS[] = "sunmontuewedthufrisat", MONTHS[] = "janfebmaraprmayjunjulaugsepoctnovdec";
  snprintf(out, 16, "%.3s %d %.3s", DAYS + weekday % 7 * 3, day % 100, MONTHS + month % 12 * 3);
}

int text_hour(int hour, int all_day) { return all_day ? hour : hour % 12 ? hour % 12 : 12; }
