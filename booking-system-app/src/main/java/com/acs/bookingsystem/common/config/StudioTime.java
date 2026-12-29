package com.acs.bookingsystem.common.config;

import java.time.ZoneId;

/** Billing days and invoice periods are calendar days at the studio, not in UTC. */
public final class StudioTime {

  public static final ZoneId ZONE = ZoneId.of("Europe/London");

  private StudioTime() {}
}
