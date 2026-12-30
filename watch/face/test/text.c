// Tests text.c on a computer.
#include "../src/c/text.h"
#include <stdio.h>
#include <string.h>

static int bad;
static void same(const char *got, const char *want) { if (strcmp(got, want)) { printf("got %s, not %s\n", got, want); bad++; } }
static void number(int n, const char *want) { char out[16]; text_number(out, n); same(out, want); }
static void bar(int n, const char *want) { char out[CELLS + 3]; text_bar(out, n); same(out, want); }
static void date(int weekday, int day, int month, const char *want) { char out[16]; text_date(out, weekday, day, month); same(out, want); }
static void hour(int h, int all_day, int want) { if (text_hour(h, all_day) != want) { printf("hour %d is wrong\n", h); bad++; } }

int main(void) {
  number(-1, "--"); number(0, "0"); number(999, "999"); number(1000, "1,000"); number(6214, "6,214"); number(20005, "20,005"); number(2000000, "999,999");
  bar(0, "[----------]"); bar(1, "[#---------]"); bar(50, "[#####-----]"); bar(62, "[######----]"); bar(99, "[#########-]"); bar(100, "[##########]");
  bar(-5, "[----------]"); bar(120, "[##########]");
  date(3, 4, 2, "wed 4 mar"); date(0, 31, 11, "sun 31 dec"); date(6, 1, 0, "sat 1 jan");
  hour(0, 1, 0); hour(0, 0, 12); hour(12, 0, 12); hour(13, 0, 1); hour(23, 0, 11); hour(23, 1, 23);
  if (!bad) puts("text: all passed");
  return bad != 0;
}
