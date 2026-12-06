package com.acs.bookingsystem.recurring.response;

import java.math.BigDecimal;
import java.util.List;

/**
 * @param bookableCount how many dates are FREE.
 * @param total the sum of the FREE dates' prices, so no client adds up money itself.
 */
public record RecurringBookingPreview(
    List<PreviewDate> dates, int bookableCount, BigDecimal total) {}
