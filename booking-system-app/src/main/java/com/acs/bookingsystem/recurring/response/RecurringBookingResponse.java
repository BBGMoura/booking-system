package com.acs.bookingsystem.recurring.response;

import com.acs.bookingsystem.common.exception.model.ErrorCode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record RecurringBookingResponse(
    RecurringBookingDTO series,
    List<BookedDate> booked,
    List<SkippedDate> skipped,
    List<LocalDate> excluded) {

  public record BookedDate(LocalDate date, UUID bookingUid) {}

  public record SkippedDate(LocalDate date, String message, ErrorCode code) {}
}
