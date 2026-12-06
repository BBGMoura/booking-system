package com.acs.bookingsystem.booking.view;

import com.acs.bookingsystem.booking.LateCancellationRule;
import com.acs.bookingsystem.booking.entity.Booking;
import com.acs.bookingsystem.booking.enums.BookingStatusType;
import com.acs.bookingsystem.booking.view.dto.BookingDetail;
import com.acs.bookingsystem.booking.view.dto.BookingSummary;
import com.acs.bookingsystem.user.entity.User;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Component;

@Component
public class BookingMapper {

  /**
   * @param cancellationWindowHours the window in force now. Passed in rather than read here so a
   *     list of bookings reads the settings once, not once per booking.
   */
  public BookingDetail mapDetail(
      Booking booking, BookingStatusType status, int cancellationWindowHours) {
    User bookedFor = booking.getBookedFor();
    return new BookingDetail(
        booking.getUid(),
        bookedFor == null ? null : bookedFor.getUid(),
        bookedFor == null ? null : bookedFor.getFirstName(),
        bookedFor == null ? null : bookedFor.getLastName(),
        booking.getRoom(),
        status,
        booking.isShareable(),
        booking.getBookingType(),
        booking.getBookedFrom(),
        booking.getBookedTo(),
        booking.getTotalPrice(),
        booking.isForStudio(),
        recurringBookingName(booking),
        cancelFreeUntil(booking, cancellationWindowHours));
  }

  /** Null for studio bookings: they are never charged, so there is nothing to warn about. */
  private OffsetDateTime cancelFreeUntil(Booking booking, int windowHours) {
    if (booking.isForStudio()) {
      return null;
    }
    OffsetDateTime bookedFrom = booking.getBookedFrom();
    return LateCancellationRule.cancelFreeUntil(bookedFrom.toInstant(), windowHours)
        .atOffset(bookedFrom.getOffset());
  }

  public BookingSummary mapSummary(Booking booking, BookingStatusType status) {
    return new BookingSummary(
        booking.getUid(),
        booking.getRoom(),
        booking.getBookingType(),
        status,
        booking.isShareable(),
        booking.getBookedFrom(),
        booking.getBookedTo(),
        booking.isForStudio(),
        recurringBookingName(booking));
  }

  private static String recurringBookingName(Booking booking) {
    return booking.getRecurringBooking() == null ? null : booking.getRecurringBooking().getName();
  }
}
