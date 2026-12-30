// The words on the face. Nothing here needs a watch, so test/text.c tests it on a computer.
#pragma once

#define CELLS 10

void text_number(char out[16], int number);    // 6214 is "6,214", and less than 0 is "--"
void text_bar(char out[CELLS + 3], int percent);  // 62 is "[######----]"
void text_date(char out[16], int weekday, int day, int month);  // "wed 4 mar". Sunday and January are 0
int text_hour(int hour, int all_day);          // 0 is 12 on a 12 hour clock
