#pragma once
#include <stdbool.h>

// Reads LINES, as messages.md has it. Nothing here needs a watch, so test/lines.c runs it on a computer.

#define MAX_TASKS 30
#define MAX_COMMANDS 8
#define MAX_LINES 4000

typedef struct {
  const char *id, *when, *words;
  bool done, late;
} Task;

typedef struct {
  Task tasks[MAX_TASKS];
  const char *commands[MAX_COMMANDS];
  int task_count, command_count, more;
} List;

// Cuts the text into pieces where it is, so it has to stay for as long as the list does.
void lines_read(List *list, char *text);

// Whether it has letters that the Hack font does not, such as Japanese ones.
bool lines_japanese(const char *text);

// 12:34, or 1:02:03. It needs 12 bytes.
void lines_time(char *out, int seconds);
