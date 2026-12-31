// The words on the face. Nothing here needs a watch, so test/text.c tests it on a computer.
// Room is how many letters fit. What doesn't fit is said shorter. NONE is said as "--".
#pragma once
#include <stdbool.h>

#define NONE -1000
typedef char Text[20];

void text_number(Text out, int number, int room);     // "6,214", or "6.2k"
void text_time(Text out, int seconds, int room);      // "7h 05m", or "7:05", and "42m" below an hour
void text_kilometres(Text out, int metres);           // "4.2"
void text_rain(Text out, int tenths);                 // Tenths of a millimetre: "0mm", "<1mm" or "12mm"
void text_sun(Text out, int minutes, bool all_day);   // Minutes since midnight: "18:52", or "6:52"
void text_moon(Text out, long long now);              // Seconds since 1970: "new", "+86%" while it grows, "full", "-86%"
int text_list(const char *text, int *out, int size);  // "26,,-3" into numbers, with NONE where one is missing. How many there were
void text_date(Text out, int weekday, int day, int month);  // "wed 4 mar". Sunday and January are 0
void text_long_date(Text out, int weekday, int day, int month, int year);  // "wed 2026-03-04"
const char *text_sky(int code);                       // A weather code of the World Meteorological Organization as a word of at most 5 letters
int text_hour(int hour, bool all_day);                // 0 is 12 on a 12 hour clock
int text_week(int year, int day, int weekday);        // The week's number, from Monday, as on most calendars outside America. 1 January is day 0
int text_days(int year);                              // 365 or 366
