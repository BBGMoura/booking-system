package com.acs.bookingsystem.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class LateCancellationRuleTest {

  private static final Instant BOOKED_FROM = Instant.parse("2025-06-02T10:00:00Z");

  @Test
  void cancelFreeUntil_isTheStartMinusTheWindow() {
    assertThat(LateCancellationRule.cancelFreeUntil(BOOKED_FROM, 24))
        .isEqualTo(Instant.parse("2025-06-01T10:00:00Z"));
  }

  @Test
  void isLate_givenExactly24HoursBefore_isNotLate() {
    Instant cancelledAt = BOOKED_FROM.minus(Duration.ofHours(24));

    assertThat(LateCancellationRule.isLate(BOOKED_FROM, cancelledAt, 24)).isFalse();
  }

  @Test
  void isLate_given23Hours59MinutesBefore_isLate() {
    Instant cancelledAt = BOOKED_FROM.minus(Duration.ofHours(23).plusMinutes(59));

    assertThat(LateCancellationRule.isLate(BOOKED_FROM, cancelledAt, 24)).isTrue();
  }

  @Test
  void isLate_givenWellBeforeTheWindow_isNotLate() {
    assertThat(LateCancellationRule.isLate(BOOKED_FROM, BOOKED_FROM.minus(Duration.ofDays(7)), 24))
        .isFalse();
  }

  @Test
  void isLate_givenCancelledAtTheStart_isNotLate() {
    assertThat(LateCancellationRule.isLate(BOOKED_FROM, BOOKED_FROM, 24)).isFalse();
  }

  @Test
  void isLate_givenCancelledAfterTheStart_isNotLate() {
    assertThat(LateCancellationRule.isLate(BOOKED_FROM, BOOKED_FROM.plusSeconds(1), 24)).isFalse();
  }

  @Test
  void isLate_givenAWindowOfZero_nothingIsLate() {
    assertThat(LateCancellationRule.isLate(BOOKED_FROM, BOOKED_FROM.minusSeconds(1), 0)).isFalse();
    assertThat(LateCancellationRule.isLate(BOOKED_FROM, BOOKED_FROM, 0)).isFalse();
    assertThat(LateCancellationRule.cancelFreeUntil(BOOKED_FROM, 0)).isEqualTo(BOOKED_FROM);
  }

  @Test
  void isLate_givenAccountDisabledTwoHoursBefore_isLate() {
    assertThat(LateCancellationRule.isLate(BOOKED_FROM, BOOKED_FROM.minus(Duration.ofHours(2)), 24))
        .isTrue();
  }

  // UK clocks go forward at 01:00 on 30 March 2025, so the wall-clock gap between these two
  // moments is 24h but the real gap is 23h.
  @Test
  void isLate_acrossAClockChange_countsRealHours() {
    ZoneId london = ZoneId.of("Europe/London");
    Instant start = LocalDateTime.of(2025, Month.MARCH, 30, 12, 0).atZone(london).toInstant();
    Instant cancelledAt = LocalDateTime.of(2025, Month.MARCH, 29, 12, 0).atZone(london).toInstant();

    assertThat(Duration.between(cancelledAt, start)).isEqualTo(Duration.ofHours(23));
    assertThat(LateCancellationRule.isLate(start, cancelledAt, 24)).isTrue();
    assertThat(LateCancellationRule.cancelFreeUntil(start, 24))
        .isEqualTo(LocalDateTime.of(2025, Month.MARCH, 29, 11, 0).atZone(london).toInstant());
  }
}
