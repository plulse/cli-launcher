#pragma once
#include <stdbool.h>

// Reads LINES, as messages.md has it. Nothing here needs a watch, so test/lines.c runs it on a computer.

#define MAX_TASKS 30
#define MAX_COMMANDS 8
#define MAX_CHOICES 4
#define MAX_LINES 4000
#define MAX_WORDS 500

typedef struct {
  const char *id, *when, *words;
  bool done, late;
} Task;

typedef struct {
  const char *id, *words;
} Choice;

typedef struct {
  Task tasks[MAX_TASKS];
  const char *commands[MAX_COMMANDS];
  Choice choices[MAX_CHOICES];
  int task_count, command_count, choice_count, more;
  bool listens;
} List;

// Cuts the text into pieces where it is, so it has to stay for as long as the list does.
void lines_read(List *list, char *text);

// Whether it has letters that the Hack font does not, such as Japanese ones.
bool lines_japanese(const char *text);

// 12:34, or 1:02:03. It needs 12 bytes.
void lines_time(char *out, int seconds);

// Copies as much as fits in size bytes, but never half a letter.
void lines_copy(char *out, const char *text, int size);
