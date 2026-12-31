// Runs on a computer: test/run.sh
#include "../src/c/lines.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>

static List list;
static char text[MAX_LINES + 1];
static void read_text(const char *s) { strcpy(text, s); lines_read(&list, text); }

int main(void) {
  read_text("C\ttorch\nC\ttimer 10\nT\ta1\tl\tyesterday\torder plate\nT\tb2\td\t\tsweep #shop\nT\tc3\t\t14:00\t鋼材を注文\nM\t4\n");
  assert(list.task_count == 3 && list.command_count == 2 && list.more == 4);
  assert(!strcmp(list.tasks[0].id, "a1") && list.tasks[0].late && !list.tasks[0].done && !strcmp(list.tasks[0].when, "yesterday"));
  assert(!strcmp(list.tasks[1].words, "sweep #shop") && list.tasks[1].done && !list.tasks[1].late && !*list.tasks[1].when);
  assert(!strcmp(list.tasks[2].words, "鋼材を注文") && !strcmp(list.commands[1], "timer 10"));

  assert(!list.listens && !list.choice_count);

  read_text("S\nO\ts1.0\tadd as a task\nO\t\tno id\nO\ts1.1\nO\ts1.2\t鋼材\n");
  assert(list.listens && list.choice_count == 2 && !strcmp(list.choices[0].id, "s1.0") && !strcmp(list.choices[1].words, "鋼材"));

  char some[8];
  lines_copy(some, "abc", 8); assert(!strcmp(some, "abc"));
  lines_copy(some, "abcdefgh", 8); assert(!strcmp(some, "abcdefg"));
  lines_copy(some, "鋼材を", 8); assert(!strcmp(some, "鋼材"));
  lines_copy(some, "鋼材", 7); assert(!strcmp(some, "鋼材"));

  read_text("");
  assert(!list.task_count && !list.command_count && !list.more);

  // A newer launcher may say more, and half a line is no reason to crash.
  read_text("X\twhat\nT\nT\ta\nT\ta\td\t14:00\nC\nC\t\nM\n\n\nT\t\t\t\tno id\nT\tz\t\t\tlast\tand more");
  assert(list.task_count == 1 && !strcmp(list.tasks[0].words, "last") && !list.command_count && !list.more);

  // No more than there is room for.
  text[0] = 0;
  for (int i = 0; i < MAX_TASKS + 5; i++) strcat(text, "T\ta\t\t\tw\n");
  for (int i = 0; i < MAX_COMMANDS + 5; i++) strcat(text, "C\ttorch\n");
  lines_read(&list, text);
  assert(list.task_count == MAX_TASKS && list.command_count == MAX_COMMANDS);

  assert(!lines_japanese("6mm ø plate – café €5") && lines_japanese("buy 鋼材") && lines_japanese("カナ") && lines_japanese("👍"));

  char t[12];
  lines_time(t, 754); assert(!strcmp(t, "12:34"));
  lines_time(t, 3723); assert(!strcmp(t, "1:02:03"));
  lines_time(t, 5); assert(!strcmp(t, "0:05"));
  lines_time(t, -3); assert(!strcmp(t, "0:00"));
  puts("lines: all passed");
}
