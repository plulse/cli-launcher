#include "text.h"
#include <stdio.h>

void text_number(Text out, int number, int room) {
  if (number < 0) { snprintf(out, sizeof(Text), "--"); return; }
  if (number > 999999) number = 999999;
  const int letters = number < 1000 ? 3 : number < 10000 ? 5 : number < 100000 ? 6 : 7;
  if (number < 1000) snprintf(out, sizeof(Text), "%d", number);
  else if (letters <= room) snprintf(out, sizeof(Text), "%d,%03d", number / 1000, number % 1000);
  else if (number < 10000) snprintf(out, sizeof(Text), "%d.%dk", number / 1000, number / 100 % 10);
  else snprintf(out, sizeof(Text), "%dk", number / 1000);
}

void text_time(Text out, int seconds, int room) {
  const int minutes = seconds / 60 % 6000;
  if (seconds < 0) snprintf(out, sizeof(Text), "--");
  else if (minutes < 60) snprintf(out, sizeof(Text), "%dm", minutes);
  else snprintf(out, sizeof(Text), room < 6 ? "%d:%02d" : "%dh %02dm", minutes / 60, minutes % 60);
}

// In whole numbers, because the watch can't print a fraction.
void text_kilometres(Text out, int metres) {
  if (metres < 0) snprintf(out, sizeof(Text), "--");
  else if (metres < 100000) snprintf(out, sizeof(Text), "%d.%d", metres / 1000, metres / 100 % 10);
  else snprintf(out, sizeof(Text), "%d", metres / 1000 % 10000);
}

void text_rain(Text out, int tenths) {
  if (tenths < 0) snprintf(out, sizeof(Text), "--");
  else if (tenths > 0 && tenths < 10) snprintf(out, sizeof(Text), "<1mm");
  else snprintf(out, sizeof(Text), "%dmm", tenths / 10 % 1000);
}

void text_sun(Text out, int minutes, bool all_day) {
  if (minutes < 0 || minutes >= 1440) snprintf(out, sizeof(Text), "--");
  else snprintf(out, sizeof(Text), all_day ? "%02d:%02d" : "%d:%02d", text_hour(minutes / 60, all_day), minutes % 60);
}

// How much of the moon is lit, from the new moon of 6 January 2000. That is right to a few in a hundred, without the internet.
void text_moon(Text out, long long now) {
  const long long month = 2551443;
  const int part = (int)(((now - 947182440) % month + month) % month * 10000 / month);  // Of a month, in ten thousandths
  // The lit part is the square of a sine, here by an old and close sum in whole numbers.
  const long long k = (long long)part * (10000 - part), sine = 160000 * k / (500000000 - 4 * k) * 10;
  const int lit = (int)((sine * sine / 100000 + 500) / 1000);
  if (lit < 2) snprintf(out, sizeof(Text), "new");
  else if (lit > 98) snprintf(out, sizeof(Text), "full");
  else snprintf(out, sizeof(Text), "%c%d%%", part < 5000 ? '+' : '-', lit);
}

int text_list(const char *text, int *out, int size) {
  int count = 0;
  for (; count < size; count++) {
    const bool minus = *text == '-';
    if (minus) text++;
    int n = 0, digits = 0;
    for (; *text >= '0' && *text <= '9' && digits < 6; text++, digits++) n = n * 10 + *text - '0';
    out[count] = !digits ? NONE : minus ? -n : n;
    if (*text != ',') { count++; break; }
    text++;
  }
  for (int i = count; i < size; i++) out[i] = NONE;
  return count;
}

static const char DAYS[] = "sunmontuewedthufrisat", MONTHS[] = "janfebmaraprmayjunjulaugsepoctnovdec";

void text_date(Text out, int weekday, int day, int month) {
  snprintf(out, sizeof(Text), "%.3s %d %.3s", DAYS + weekday % 7 * 3, day % 100, MONTHS + month % 12 * 3);
}

void text_long_date(Text out, int weekday, int day, int month, int year) {
  snprintf(out, sizeof(Text), "%.3s %04d-%02d-%02d", DAYS + weekday % 7 * 3, year % 10000, (month + 1) % 100, day % 100);
}

const char *text_sky(int code) {
  switch (code) {
    case 0: case 1: return "clear";
    case 2: return "fair";
    case 3: return "cloud";
    case 45: case 48: return "fog";
    case 56: case 57: case 66: case 67: return "sleet";
    case 71: case 73: case 75: case 77: case 85: case 86: return "snow";
    case 95: case 96: case 99: return "storm";
  }
  return (code >= 51 && code <= 65) || (code >= 80 && code <= 82) ? "rain" : "";
}

int text_hour(int hour, bool all_day) { return all_day ? hour : hour % 12 ? hour % 12 : 12; }

int text_days(int year) { return (year % 4 == 0 && year % 100 != 0) || year % 400 == 0 ? 366 : 365; }

// A week belongs to the year that its Thursday is in.
int text_week(int year, int day, int weekday) {
  int thursday = day + 3 - (weekday + 6) % 7;
  if (thursday < 0) thursday += text_days(year - 1);
  else if (thursday >= text_days(year)) thursday -= text_days(year);
  return thursday / 7 + 1;
}
