#include "text.h"
#include <stdio.h>

void text_number(char out[16], int number) {
  if (number < 0) snprintf(out, 16, "--");
  else if (number < 1000) snprintf(out, 16, "%d", number);
  else if (number < 1000000) snprintf(out, 16, "%d,%03d", number / 1000, number % 1000);
  else snprintf(out, 16, "999,999");
}

// Empty only at 0 and full only at 100, so that neither is said too early.
int text_bar(int percent, int wide) {
  if (percent <= 0) return 0;
  if (percent >= 100) return wide;
  const int full = percent * wide / 100;
  return full < 1 ? 1 : full;
}

void text_date(char out[16], int weekday, int day, int month) {
  static const char DAYS[] = "sunmontuewedthufrisat", MONTHS[] = "janfebmaraprmayjunjulaugsepoctnovdec";
  snprintf(out, 16, "%.3s %d %.3s", DAYS + weekday % 7 * 3, day % 100, MONTHS + month % 12 * 3);
}

int text_hour(int hour, int all_day) { return all_day ? hour : hour % 12 ? hour % 12 : 12; }
