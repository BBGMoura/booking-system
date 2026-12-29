package com.acs.bookingsystem.invoice.controller;

import com.acs.bookingsystem.common.config.StudioTime;
import com.acs.bookingsystem.common.exception.RequestException;
import com.acs.bookingsystem.common.exception.model.ErrorCode;
import com.acs.bookingsystem.invoice.response.RunInvoicesResponse;
import com.acs.bookingsystem.invoice.service.InvoiceBillingService;
import java.time.Clock;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/invoices")
public class InvoiceAdminController {

  private final InvoiceBillingService billingService;
  private final Clock clock;

  /** Makes the invoices for periods ending the day before {@code until}, as the job would. */
  @PostMapping("/run")
  public ResponseEntity<RunInvoicesResponse> run(
      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate until) {
    // A period that hasn't finished yet would bill bookings that haven't happened.
    if (until.isAfter(LocalDate.now(clock.withZone(StudioTime.ZONE)))) {
      throw new RequestException("The date can't be in the future.", ErrorCode.VALIDATION_ERROR);
    }
    return ResponseEntity.ok(new RunInvoicesResponse(billingService.run(until)));
  }
}
