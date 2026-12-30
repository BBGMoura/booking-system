package com.acs.bookingsystem.invoice.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.acs.bookingsystem.settings.entity.StudioSettings;
import com.acs.bookingsystem.settings.service.StudioSettingsService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

@ExtendWith(MockitoExtension.class)
class InvoiceJobTest {

  @Mock private InvoiceBillingService billingService;
  @Mock private StudioSettingsService settingsService;

  private InvoiceJob jobAt(String instant, int billingDay) {
    StudioSettings settings = new StudioSettings();
    settings.setBillingDay(billingDay);
    when(settingsService.getSettings()).thenReturn(settings);
    return new InvoiceJob(
        billingService, settingsService, Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
  }

  @Test
  void runsOnTheBillingDay() {
    jobAt("2027-02-15T09:00:00Z", 15).run();

    verify(billingService).run(LocalDate.of(2027, 2, 15));
  }

  @Test
  void doesNothingOnOtherDays() {
    jobAt("2027-02-14T09:00:00Z", 15).run();

    verify(billingService, never()).run(org.mockito.ArgumentMatchers.any());
  }

  @Test
  void usesTheStudiosDateNotUtc() {
    // 23:30 UTC on 14 June is already 00:30 on the 15th in London.
    jobAt("2027-06-14T23:30:00Z", 15).run();

    verify(billingService).run(LocalDate.of(2027, 6, 15));
  }

  @ParameterizedTest
  @CsvSource({
    "2027-02-14T12:00:00Z, 2027-02-15T09:00:00Z",
    "2027-06-14T12:00:00Z, 2027-06-15T08:00:00Z"
  })
  void isScheduledForNineInTheMorningAtTheStudioAllYear(Instant after, Instant expected)
      throws NoSuchMethodException {
    Scheduled scheduled = InvoiceJob.class.getMethod("run").getAnnotation(Scheduled.class);

    Instant next =
        CronExpression.parse(scheduled.cron())
            .next(after.atZone(ZoneId.of(scheduled.zone())))
            .toInstant();

    assertThat(next).isEqualTo(expected);
  }
}
