#include "lines.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

// Ends the piece that starts at *at, and moves *at to the next one, or to NULL after the last.
static char *piece(char **at, char end) {
  char *start = *at;
  if (!start) return NULL;
  char *stop = strchr(start, end);
  if (stop) *stop = 0;
  *at = stop ? stop + 1 : NULL;
  return start;
}

void lines_read(List *list, char *text) {
  memset(list, 0, sizeof *list);
  while (text) {
    char *line = piece(&text, '\n');
    char *kind = piece(&line, '\t');
    if (!strcmp(kind, "T")) {
      char *id = piece(&line, '\t'), *marks = piece(&line, '\t'), *when = piece(&line, '\t'), *words = piece(&line, '\t');
      if (!words || !*id || list->task_count == MAX_TASKS) continue;
      list->tasks[list->task_count++] = (Task) {
        .id = id, .when = when, .words = words, .done = strchr(marks, 'd') != NULL, .late = strchr(marks, 'l') != NULL,
      };
    } else if (!strcmp(kind, "C")) {
      char *command = piece(&line, '\t');
      if (command && *command && list->command_count < MAX_COMMANDS) list->commands[list->command_count++] = command;
    } else if (!strcmp(kind, "S")) {
      list->listens = true;
    } else if (!strcmp(kind, "O")) {
      char *id = piece(&line, '\t'), *words = piece(&line, '\t');
      if (words && *id && list->choice_count < MAX_CHOICES) list->choices[list->choice_count++] = (Choice) { .id = id, .words = words };
    } else if (!strcmp(kind, "M")) {
      char *number = piece(&line, '\t');
      if (number) list->more = atoi(number);
    }
  }
}

bool lines_japanese(const char *text) {
  // Letters from U+2E80 on start with E2 BA or something higher.
  for (const unsigned char *c = (const unsigned char *) text; *c; c++) {
    if (*c > 0xE2 || (*c == 0xE2 && c[1] >= 0xBA)) return true;
  }
  return false;
}

void lines_time(char *out, int seconds) {
  if (seconds < 0) seconds = 0;
  if (seconds >= 3600) snprintf(out, 12, "%d:%02d:%02d", seconds / 3600 % 1000, seconds / 60 % 60, seconds % 60);
  else snprintf(out, 12, "%d:%02d", seconds / 60, seconds % 60);
}

void lines_copy(char *out, const char *text, int size) {
  int n = strlen(text);
  if (n >= size) {
    n = size - 1;
    // Bytes from 80 to BF belong to the letter before them.
    while (n > 0 && ((unsigned char) text[n] & 0xC0) == 0x80) n--;
  }
  memcpy(out, text, n);
  out[n] = 0;
}
