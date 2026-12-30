package com.acs.bookingsystem.invoice.service;

import com.acs.bookingsystem.common.config.StudioTime;
import com.acs.bookingsystem.settings.service.StudioSettingsService;
import java.time.Clock;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class InvoiceJob {

  private final InvoiceBillingService billingService;
  private final StudioSettingsService settingsService;
  private final Clock clock;

  // Runs every day because the billing day is a setting that can change without a restart.
  // It's in the morning because each invoice is emailed as it's made.
  @Scheduled(cron = "0 0 9 * * *", zone = "Europe/London")
  public void run() {
    LocalDate today = LocalDate.now(clock.withZone(StudioTime.ZONE));
    if (today.getDayOfMonth() != settingsService.getSettings().getBillingDay()) {
      return;
    }
    billingService.run(today);
  }
}
