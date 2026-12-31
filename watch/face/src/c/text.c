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

void text_time(char out[16], int seconds) {
  const int minutes = seconds / 60;
  if (seconds < 0) snprintf(out, 16, "--");
  else if (minutes < 60) snprintf(out, 16, "%d min", minutes);
  else snprintf(out, 16, "%dh %02dm", minutes / 60 % 100, minutes % 60);
}

void text_distance(char out[16], int metres) {
  if (metres < 0) { snprintf(out, 16, "--"); return; }
  // In whole numbers, because the watch can't print a fraction.
  const int tenths = metres / 100;
  if (tenths < 1000) snprintf(out, 16, "%d.%d km", tenths / 10, tenths % 10);
  else snprintf(out, 16, "%d km", tenths / 10 % 1000);
}

int text_days(int year) { return (year % 4 == 0 && year % 100 != 0) || year % 400 == 0 ? 366 : 365; }

// A week belongs to the year that its Thursday is in.
int text_week(int year, int day, int weekday) {
  int thursday = day + 3 - (weekday + 6) % 7;
  if (thursday < 0) thursday += text_days(year - 1);
  else if (thursday >= text_days(year)) thursday -= text_days(year);
  return thursday / 7 + 1;
}
