// Tests text.c on a computer.
#include "../src/c/text.h"
#include <stdio.h>
#include <string.h>
#include <time.h>

static int bad;
static Text out;
static void is(const char *want) { if (strcmp(out, want)) { printf("got %s, not %s\n", out, want); bad++; } }
#define SAY(want, call) (memset(out, '?', sizeof out), call, is(want))
#define SAME(a, b) ((a) == (b) ? 0 : (printf("line %d: %d, not %d\n", __LINE__, (int)(a), (int)(b)), bad++))

int main(void) {
  SAY("--", text_number(out, NONE, 8)); SAY("0", text_number(out, 0, 4)); SAY("999", text_number(out, 999, 4));
  SAY("6,214", text_number(out, 6214, 5)); SAY("6.2k", text_number(out, 6214, 4)); SAY("20,005", text_number(out, 20005, 8));
  SAY("20k", text_number(out, 20005, 5)); SAY("999k", text_number(out, 2000000, 5));
  SAY("--", text_time(out, NONE, 8)); SAY("0m", text_time(out, 0, 4)); SAY("42m", text_time(out, 2520, 4));
  SAY("7h 05m", text_time(out, 25500, 8)); SAY("7:05", text_time(out, 25500, 4));
  SAY("--", text_kilometres(out, NONE)); SAY("0.0", text_kilometres(out, 0)); SAY("4.2", text_kilometres(out, 4260)); SAY("120", text_kilometres(out, 120000));
  SAY("--", text_rain(out, NONE)); SAY("0mm", text_rain(out, 0)); SAY("<1mm", text_rain(out, 4)); SAY("12mm", text_rain(out, 129));
  SAY("--", text_sun(out, NONE, true)); SAY("04:50", text_sun(out, 290, true)); SAY("6:52", text_sun(out, 1132, false)); SAY("--", text_sun(out, 1440, true));
  SAY("wed 4 mar", text_date(out, 3, 4, 2)); SAY("sun 31 dec", text_date(out, 0, 31, 11));
  SAY("wed 2026-03-04", text_long_date(out, 3, 4, 2, 2026)); SAY("thu 2026-12-31", text_long_date(out, 4, 31, 11, 2026));
  // Full and new moons of 2026, in UTC: 3 March 11:38, 19 March 01:23 and 24 December 01:28.
  SAY("full", text_moon(out, 1772537880)); SAY("new", text_moon(out, 1773883380)); SAY("full", text_moon(out, 1798075680));
  text_moon(out, 1773883380 + 5 * 86400); SAME(out[0], '+'); text_moon(out, 1772537880 + 5 * 86400); SAME(out[0], '-');
  text_moon(out, 1773883380 + 637861); int half = 0; sscanf(out, "+%d%%", &half); SAME(half > 40 && half < 60, 1);
  int n[4]; SAME(text_list("26,,-3", n, 4), 3); SAME(n[0], 26); SAME(n[1], NONE); SAME(n[2], -3); SAME(n[3], NONE);
  text_list("", n, 4); SAME(n[0], NONE); text_list("1,x,2", n, 4); SAME(n[1], NONE); SAME(text_list("1,2,3,4,5,6", n, 4), 4); SAME(n[3], 4);
  for (int code = 0; code < 100; code++) if (strlen(text_sky(code)) > 5) { printf("%s is too long\n", text_sky(code)); bad++; }
  SAME(strcmp(text_sky(61), "rain") | strcmp(text_sky(0), "clear") | strcmp(text_sky(95), "storm") | strcmp(text_sky(4), ""), 0);
  SAME(text_hour(0, true), 0); SAME(text_hour(0, false), 12); SAME(text_hour(12, false), 12); SAME(text_hour(13, false), 1); SAME(text_hour(23, true), 23);
  // Every day for 60 years, against the computer's own answer.
  for (time_t at = 1577880000; at < 1577880000 + 60LL * 365 * 86400; at += 86400) {
    const struct tm *t = gmtime(&at); char week[4]; strftime(week, sizeof week, "%V", t);
    snprintf(out, sizeof out, "%02d", text_week(t->tm_year + 1900, t->tm_yday, t->tm_wday)); is(week);
  }
  if (!bad) puts("text: all passed");
  return bad != 0;
}
