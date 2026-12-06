package com.acs.bookingsystem.booking.controller;

import com.acs.bookingsystem.booking.BookingWithStatus;
import com.acs.bookingsystem.booking.enums.BookingStatusType;
import com.acs.bookingsystem.booking.request.BookingRequest;
import com.acs.bookingsystem.booking.service.BookingService;
import com.acs.bookingsystem.booking.view.BookingViewFactory;
import com.acs.bookingsystem.booking.view.ViewType;
import com.acs.bookingsystem.booking.view.dto.BookingView;
import com.acs.bookingsystem.booking.view.dto.CancelBookingResponse;
import com.acs.bookingsystem.security.CurrentUser;
import com.acs.bookingsystem.user.entity.User;
import com.acs.bookingsystem.user.service.UserService;
import jakarta.validation.Valid;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.AllArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@AllArgsConstructor
@RequestMapping("/api/v1/admin/bookings")
public class BookingAdminController {

  private final BookingService bookingService;
  private final BookingViewFactory viewFactory;
  private final UserService userService;

  @PostMapping
  public ResponseEntity<BookingView> createBooking(
      Authentication authentication,
      @RequestParam UUID userUid,
      @Valid @RequestBody BookingRequest bookingRequest) {
    User admin = (User) authentication.getPrincipal();
    User user = userService.getUserByUid(userUid);
    BookingWithStatus result = bookingService.createBooking(bookingRequest, user, admin);
    return new ResponseEntity<>(
        viewFactory.createView(result, ViewType.DETAIL), HttpStatus.CREATED);
  }

  @GetMapping("/{bookingUid}")
  public ResponseEntity<BookingView> getBookingByUid(
      @CurrentUser User user, @PathVariable UUID bookingUid) {
    BookingWithStatus result = bookingService.getBookingByUid(bookingUid);
    return ResponseEntity.ok(viewFactory.createView(result, user.getRole()));
  }

  @GetMapping("/user/{userUid}")
  public ResponseEntity<Page<BookingView>> getBookingsByUserUid(
      @PathVariable UUID userUid,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "10") int size,
      @RequestParam(required = false) BookingStatusType status,
      @RequestParam(required = false) OffsetDateTime dateFrom,
      @RequestParam(required = false) OffsetDateTime dateTo,
      @RequestParam(required = false) Sort.Direction order) {
    Page<BookingView> bookings =
        viewFactory.createViews(
            bookingService.getAllBookingsByUserUid(
                userUid, page, size, status, dateFrom, dateTo, order),
            ViewType.DETAIL);
    return ResponseEntity.ok(bookings);
  }

  @DeleteMapping("/{bookingUid}")
  public ResponseEntity<CancelBookingResponse> cancelBooking(
      @CurrentUser User admin, @PathVariable UUID bookingUid) {
    boolean charged = bookingService.cancelBooking(bookingUid, admin);
    return ResponseEntity.ok(new CancelBookingResponse(charged));
  }
}
