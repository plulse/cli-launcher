// The words on the face. Nothing here needs a watch, so test/text.c tests it on a computer.
#pragma once

void text_number(char out[16], int number);    // 6214 is "6,214", and less than 0 is "--"
void text_date(char out[16], int weekday, int day, int month);  // "wed 4 mar". Sunday and January are 0
void text_time(char out[16], int seconds);     // "42 min" or "7h 05m"
void text_distance(char out[16], int metres);     // "4.2 km"
int text_bar(int percent, int wide);            // How much of a bar this wide to fill
int text_hour(int hour, int all_day);          // 0 is 12 on a 12 hour clock
int text_week(int year, int day, int weekday); // The week's number, from Monday, as on most calendars outside America. 1 January is day 0
int text_days(int year);                       // 365 or 366
