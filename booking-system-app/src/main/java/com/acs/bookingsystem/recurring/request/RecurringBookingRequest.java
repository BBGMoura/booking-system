package com.acs.bookingsystem.recurring.request;

import com.acs.bookingsystem.booking.enums.Room;
import com.acs.bookingsystem.danceclass.enums.ClassType;
import com.acs.bookingsystem.recurring.enums.Frequency;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * @param excludedDates optional; dates in the series that are never booked.
 */
public record RecurringBookingRequest(
    @NotBlank @Size(max = 100) String name,
    @NotNull Room room,
    @NotNull ClassType classType,
    boolean shareable,
    @NotNull Frequency frequency,
    @NotNull LocalDate startDate,
    @NotNull LocalDate endDate,
    @NotNull LocalTime startTime,
    @NotNull LocalTime endTime,
    List<@NotNull LocalDate> excludedDates) {

  // Trimmed here so the length limit and the stored name both ignore surrounding spaces.
  public RecurringBookingRequest {
    name = name == null ? null : name.strip();
  }
}
