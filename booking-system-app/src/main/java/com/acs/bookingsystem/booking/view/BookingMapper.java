package com.acs.bookingsystem.booking.view;

import com.acs.bookingsystem.booking.LateCancellationRule;
import com.acs.bookingsystem.booking.entity.Booking;
import com.acs.bookingsystem.booking.enums.BookingStatusType;
import com.acs.bookingsystem.booking.view.dto.BookingDetail;
import com.acs.bookingsystem.booking.view.dto.BookingSummary;
import com.acs.bookingsystem.settings.service.StudioSettingsService;
import com.acs.bookingsystem.user.entity.User;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class BookingMapper {

  private final StudioSettingsService settingsService;

  public BookingDetail mapDetail(Booking booking, BookingStatusType status) {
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
        cancelFreeUntil(booking));
  }

  /** Null for studio bookings: they are never charged, so there is nothing to warn about. */
  private OffsetDateTime cancelFreeUntil(Booking booking) {
    if (booking.isForStudio()) {
      return null;
    }
    OffsetDateTime bookedFrom = booking.getBookedFrom();
    int windowHours = settingsService.getSettings().getCancellationWindowHours();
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
        booking.isForStudio());
  }
}
