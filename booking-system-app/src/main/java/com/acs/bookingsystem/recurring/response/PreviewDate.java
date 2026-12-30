package com.acs.bookingsystem.recurring.response;

import com.acs.bookingsystem.booking.service.validation.ValidationFailure;
import com.acs.bookingsystem.common.exception.model.ErrorCode;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * @param price only for a FREE date.
 * @param message why a TAKEN date can't be booked.
 * @param code the reason's error code, for a TAKEN date.
 */
public record PreviewDate(
    LocalDate date, DateState state, BigDecimal price, String message, ErrorCode code) {

  public static PreviewDate free(LocalDate date, BigDecimal price) {
    return new PreviewDate(date, DateState.FREE, price, null, null);
  }

  public static PreviewDate taken(LocalDate date, ValidationFailure failure) {
    return new PreviewDate(date, DateState.TAKEN, null, failure.message(), failure.code());
  }

  public static PreviewDate excluded(LocalDate date) {
    return new PreviewDate(date, DateState.EXCLUDED, null, null, null);
  }

  public static PreviewDate closed(LocalDate date) {
    return new PreviewDate(date, DateState.CLOSED, null, null, null);
  }
}
