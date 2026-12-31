// Tests text.c on a computer.
#include "../src/c/text.h"
#include <stdio.h>
#include <string.h>
#include <time.h>

static int bad;
static void same(const char *got, const char *want) { if (strcmp(got, want)) { printf("got %s, not %s\n", got, want); bad++; } }
static void number(int n, const char *want) { char out[16]; text_number(out, n); same(out, want); }
static void bar(int percent, int want) { if (text_bar(percent, 130) != want) { printf("%d%% is wrong\n", percent); bad++; } }
static void date(int weekday, int day, int month, const char *want) { char out[16]; text_date(out, weekday, day, month); same(out, want); }
static void hour(int h, int all_day, int want) { if (text_hour(h, all_day) != want) { printf("hour %d is wrong\n", h); bad++; } }

static void length(int seconds, const char *want) { char out[16]; text_time(out, seconds); same(out, want); }
static void distance(int metres, const char *want) { char out[16]; text_distance(out, metres); same(out, want); }

int main(void) {
  length(-1, "--"); length(0, "0 min"); length(2520, "42 min"); length(3600, "1h 00m"); length(25500, "7h 05m");
  distance(-1, "--"); distance(0, "0.0 km"); distance(4260, "4.2 km"); distance(120000, "120 km");
  // Every day for 60 years, against the computer's own answer.
  for (time_t at = 1577880000; at < 1577880000 + 60LL * 365 * 86400; at += 86400) {
    const struct tm *t = gmtime(&at); char week[4]; strftime(week, sizeof week, "%V", t);
    char ours[16]; snprintf(ours, sizeof ours, "%02d", text_week(t->tm_year + 1900, t->tm_yday, t->tm_wday)); same(ours, week);
  }
  number(-1, "--"); number(0, "0"); number(999, "999"); number(1000, "1,000"); number(6214, "6,214"); number(20005, "20,005"); number(2000000, "999,999");
  bar(-5, 0); bar(0, 0); bar(1, 1); bar(50, 65); bar(99, 128); bar(100, 130); bar(120, 130);
  date(3, 4, 2, "wed 4 mar"); date(0, 31, 11, "sun 31 dec"); date(6, 1, 0, "sat 1 jan");
  hour(0, 1, 0); hour(0, 0, 12); hour(12, 0, 12); hour(13, 0, 1); hour(23, 0, 11); hour(23, 1, 23);
  if (!bad) puts("text: all passed");
  return bad != 0;
}
