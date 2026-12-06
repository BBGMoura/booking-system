package com.acs.bookingsystem.recurring.controller;

import com.acs.bookingsystem.recurring.request.RecurringBookingRequest;
import com.acs.bookingsystem.recurring.response.RecurringBookingPreview;
import com.acs.bookingsystem.recurring.response.RecurringBookingResponse;
import com.acs.bookingsystem.recurring.response.RecurringLimits;
import com.acs.bookingsystem.recurring.service.RecurringBookingService;
import com.acs.bookingsystem.security.CurrentUser;
import com.acs.bookingsystem.user.entity.User;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@SuppressWarnings("java:S4684") // @CurrentUser resolves from security context, not request body
@RestController
@AllArgsConstructor
@RequestMapping("/api/v1/recurring-bookings")
@Validated
public class RecurringBookingController {

  private final RecurringBookingService recurringBookingService;

  @PostMapping("/preview")
  public ResponseEntity<RecurringBookingPreview> preview(
      @CurrentUser User user, @Valid @RequestBody RecurringBookingRequest request) {
    return ResponseEntity.ok(recurringBookingService.preview(request, user));
  }

  @GetMapping("/limits")
  public ResponseEntity<RecurringLimits> getLimits(@CurrentUser User user) {
    return ResponseEntity.ok(recurringBookingService.getLimits(user));
  }

  @PostMapping
  public ResponseEntity<RecurringBookingResponse> create(
      @CurrentUser User user, @Valid @RequestBody RecurringBookingRequest request) {
    return new ResponseEntity<>(recurringBookingService.create(request, user), HttpStatus.CREATED);
  }
}
