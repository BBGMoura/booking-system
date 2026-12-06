package com.acs.bookingsystem.booking.view.dto;

/**
 * @param charged whether the cancellation was late, worked out when it happened. Always false for
 *     studio bookings.
 */
public record CancelBookingResponse(boolean charged) {}
