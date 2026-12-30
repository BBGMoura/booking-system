package com.acs.bookingsystem.recurring.service;

import com.acs.bookingsystem.danceclass.entity.DanceClass;
import com.acs.bookingsystem.recurring.service.RecurringDates.SeriesDate;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** What is already known about a request once every rule that doesn't need a booking passed. */
record RecurringPlan(
    List<SeriesDate> dates, Set<LocalDate> excluded, DanceClass floorFee, boolean studioUse) {

  List<LocalDate> datesToBook() {
    return dates.stream()
        .filter(seriesDate -> !seriesDate.closed())
        .map(SeriesDate::date)
        .filter(date -> !excluded.contains(date))
        .toList();
  }
}
