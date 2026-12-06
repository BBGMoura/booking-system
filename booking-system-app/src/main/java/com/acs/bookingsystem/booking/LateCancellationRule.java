package com.acs.bookingsystem.booking;

import java.time.Duration;
import java.time.Instant;

/**
 * The one rule for what counts as a late cancellation. Invoicing, the cancel warning and the emails
 * all ask this class rather than doing their own arithmetic.
 *
 * <p>Works in {@link Instant}s so the window is real hours: a clock change doesn't move it.
 */
public final class LateCancellationRule {

  private LateCancellationRule() {}

  /** The moment the window opens: a cancellation up to and including this instant is free. */
  public static Instant cancelFreeUntil(Instant bookedFrom, int windowHours) {
    return bookedFrom.minus(Duration.ofHours(windowHours));
  }

  /**
   * Late means cancelled before the booking started, and strictly less than the window before it.
   * Cancelling after the start is not late, and a window of 0 makes nothing late.
   */
  public static boolean isLate(Instant bookedFrom, Instant cancelledAt, int windowHours) {
    return cancelledAt.isBefore(bookedFrom)
        && cancelledAt.isAfter(cancelFreeUntil(bookedFrom, windowHours));
  }
}
