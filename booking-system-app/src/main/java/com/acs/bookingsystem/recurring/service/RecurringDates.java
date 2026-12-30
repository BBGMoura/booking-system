package com.acs.bookingsystem.recurring.service;

import com.acs.bookingsystem.booking.service.validation.ScheduleProperties;
import com.acs.bookingsystem.recurring.enums.Frequency;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import lombok.RequiredArgsConstructor;

/** Works out which dates a recurring booking covers. Plain Java: no Spring and no database. */
@RequiredArgsConstructor
public class RecurringDates {

  /**
   * @param closed the studio has no opening hours that day, so it is never booked.
   */
  public record SeriesDate(LocalDate date, boolean closed) {}

  private final ScheduleProperties schedule;

  /**
   * Every date from {@code start} to {@code end}, both inclusive.
   *
   * <p>Stops once there are {@code maxOpenDates + 1} dates that aren't closed days. That is enough
   * for the caller to see the limit was passed, and stops an end date far in the future from
   * building a huge list. A weekly series never has closed dates: a closed weekday simply fails the
   * opening hours check.
   */
  public List<SeriesDate> dates(
      Frequency frequency, LocalDate start, LocalDate end, int maxOpenDates) {
    if (frequency == Frequency.DAILY && studioNeverOpens()) {
      return List.of();
    }
    int step = frequency == Frequency.WEEKLY ? 7 : 1;
    List<SeriesDate> dates = new ArrayList<>();
    int openDates = 0;
    // Stepping a LocalDate keeps the calendar day. Adding 7 days to an OffsetDateTime would drift
    // by an hour across a clock change.
    for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(step)) {
      boolean closed = frequency == Frequency.DAILY && schedule.isClosedOn(date.getDayOfWeek());
      dates.add(new SeriesDate(date, closed));
      if (!closed && ++openDates > maxOpenDates) {
        break;
      }
    }
    return dates;
  }

  /** The instant this wall-clock time falls on that date in the studio's zone. */
  public OffsetDateTime at(LocalDate date, LocalTime time) {
    return ZonedDateTime.of(date, time, schedule.getZone()).toOffsetDateTime();
  }

  private boolean studioNeverOpens() {
    return Arrays.stream(DayOfWeek.values()).allMatch(schedule::isClosedOn);
  }
}
