package com.acs.bookingsystem.recurring.response;

import com.acs.bookingsystem.booking.enums.Room;
import com.acs.bookingsystem.danceclass.enums.ClassType;
import com.acs.bookingsystem.recurring.entity.RecurringBooking;
import com.acs.bookingsystem.recurring.enums.Frequency;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

public record RecurringBookingDTO(
    UUID uid,
    String name,
    Room room,
    ClassType classType,
    boolean shareable,
    Frequency frequency,
    LocalDate startDate,
    LocalDate endDate,
    LocalTime startTime,
    LocalTime endTime,
    List<LocalDate> excludedDates,
    boolean forStudio) {

  public static RecurringBookingDTO from(RecurringBooking series) {
    return new RecurringBookingDTO(
        series.getUid(),
        series.getName(),
        series.getRoom(),
        series.getBookingType(),
        series.isShareable(),
        series.getFrequency(),
        series.getStartDate(),
        series.getEndDate(),
        series.getStartTime(),
        series.getEndTime(),
        series.getExcludedDates(),
        series.isForStudio());
  }
}
