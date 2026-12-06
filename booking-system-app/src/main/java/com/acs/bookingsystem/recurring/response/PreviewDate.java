package com.acs.bookingsystem.recurring.response;

import com.acs.bookingsystem.common.exception.model.ErrorCode;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * @param price only for a FREE date.
 * @param message why a TAKEN date can't be booked.
 * @param code the reason's error code, for a TAKEN date.
 */
public record PreviewDate(
    LocalDate date, DateState state, BigDecimal price, String message, ErrorCode code) {}
