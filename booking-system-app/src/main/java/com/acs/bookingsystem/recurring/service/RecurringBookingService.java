package com.acs.bookingsystem.recurring.service;

import com.acs.bookingsystem.booking.entity.Booking;
import com.acs.bookingsystem.booking.repository.AdvisoryLockRepository;
import com.acs.bookingsystem.booking.request.BookingRequest;
import com.acs.bookingsystem.booking.service.BookingService;
import com.acs.bookingsystem.booking.service.validation.BookingValidator;
import com.acs.bookingsystem.booking.service.validation.ValidationFailure;
import com.acs.bookingsystem.common.exception.RequestException;
import com.acs.bookingsystem.common.exception.model.ErrorCode;
import com.acs.bookingsystem.payment.PriceCalculator;
import com.acs.bookingsystem.recurring.entity.RecurringBooking;
import com.acs.bookingsystem.recurring.repository.RecurringBookingRepository;
import com.acs.bookingsystem.recurring.request.RecurringBookingRequest;
import com.acs.bookingsystem.recurring.response.DateState;
import com.acs.bookingsystem.recurring.response.PreviewDate;
import com.acs.bookingsystem.recurring.response.RecurringBookingDTO;
import com.acs.bookingsystem.recurring.response.RecurringBookingPreview;
import com.acs.bookingsystem.recurring.response.RecurringBookingResponse;
import com.acs.bookingsystem.recurring.response.RecurringBookingResponse.BookedDate;
import com.acs.bookingsystem.recurring.response.RecurringBookingResponse.SkippedDate;
import com.acs.bookingsystem.recurring.response.RecurringLimits;
import com.acs.bookingsystem.recurring.service.RecurringDates.SeriesDate;
import com.acs.bookingsystem.settings.service.StudioSettingsService;
import com.acs.bookingsystem.user.entity.User;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Slf4j
@RequiredArgsConstructor
public class RecurringBookingService {

  private final RecurringBookingRepository recurringBookingRepository;
  private final RecurringBookingPlanner planner;
  private final BookingService bookingService;
  private final BookingValidator bookingValidator;
  private final AdvisoryLockRepository advisoryLockRepository;
  private final StudioSettingsService settingsService;
  private final Clock clock;

  public RecurringLimits getLimits(User user) {
    return new RecurringLimits(
        settingsService.getSettings().getRecurringMaxDates(),
        settingsService.getSettings().getRecurringMaxActive(),
        countActive(user));
  }

  /**
   * Shows what each date would become without saving anything. It takes no room lock, so it is only
   * a snapshot: a later create can still skip a date that another booking took first.
   */
  @Transactional(readOnly = true)
  public RecurringBookingPreview preview(RecurringBookingRequest request, User user) {
    RecurringPlan plan = planner.plan(request, user);
    if (!plan.studioUse()) {
      checkActiveLimit(user);
    }

    List<PreviewDate> dates =
        plan.dates().stream().map(seriesDate -> previewDate(request, plan, seriesDate)).toList();
    List<BigDecimal> prices =
        dates.stream()
            .filter(date -> date.state() == DateState.FREE)
            .map(PreviewDate::price)
            .toList();
    BigDecimal total = prices.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    return new RecurringBookingPreview(dates, prices.size(), total);
  }

  /**
   * Books every date that is free and skips the ones that clash. Throwing rolls everything back,
   * including the series, when no date at all could be booked.
   */
  @Transactional
  public RecurringBookingResponse create(RecurringBookingRequest request, User user) {
    log.info("Creating recurring booking made by user with uid {}", user.getUid());
    RecurringPlan plan = planner.plan(request, user);

    // The user lock comes before the room lock everywhere, so two requests can't wait on each
    // other.
    if (!plan.studioUse()) {
      advisoryLockRepository.acquireUserLock(user.getId());
    }
    advisoryLockRepository.acquireRoomLock(request.room());
    if (!plan.studioUse()) {
      checkActiveLimit(user);
    }

    User bookedFor = plan.studioUse() ? null : user;
    RecurringBooking series = saveSeries(request, plan, bookedFor, user);

    List<BookedDate> booked = new ArrayList<>();
    List<SkippedDate> skipped = new ArrayList<>();
    for (LocalDate date : plan.datesToBook()) {
      BookingRequest single = planner.bookingRequestOn(request, date);
      // Each date is checked after the earlier ones are saved, so the series can't clash with
      // itself.
      Optional<ValidationFailure> failure = bookingValidator.validate(single);
      if (failure.isPresent()) {
        skipped.add(new SkippedDate(date, failure.get().message(), failure.get().code()));
        continue;
      }
      Booking booking =
          bookingService.saveBooking(single, plan.floorFee(), bookedFor, user, series);
      booked.add(new BookedDate(date, booking.getUid()));
    }

    if (booked.isEmpty()) {
      throw new RequestException(
          "None of the dates can be booked.", ErrorCode.INVALID_RECURRING_BOOKING_REQUEST);
    }
    log.info("Created recurring booking {} with {} bookings", series.getUid(), booked.size());
    return new RecurringBookingResponse(
        RecurringBookingDTO.from(series), booked, skipped, new ArrayList<>(plan.excluded()));
  }

  private PreviewDate previewDate(
      RecurringBookingRequest request, RecurringPlan plan, SeriesDate seriesDate) {
    LocalDate date = seriesDate.date();
    if (seriesDate.closed()) {
      return PreviewDate.closed(date);
    }
    if (plan.excluded().contains(date)) {
      return PreviewDate.excluded(date);
    }
    BookingRequest single = planner.bookingRequestOn(request, date);
    return bookingValidator
        .validate(single)
        .map(failure -> PreviewDate.taken(date, failure))
        .orElseGet(() -> PreviewDate.free(date, price(single, plan)));
  }

  private RecurringBooking saveSeries(
      RecurringBookingRequest request, RecurringPlan plan, User bookedFor, User createdBy) {
    return recurringBookingRepository.save(
        RecurringBooking.builder()
            .name(request.name())
            .room(request.room())
            .bookingType(request.classType())
            .shareable(request.shareable())
            .frequency(request.frequency())
            .startTime(request.startTime())
            .endTime(request.endTime())
            .startDate(request.startDate())
            .endDate(request.endDate())
            .excludedDates(new ArrayList<>(plan.excluded()))
            .bookedFor(bookedFor)
            .createdBy(createdBy)
            .build());
  }

  private void checkActiveLimit(User user) {
    int maxActive = settingsService.getSettings().getRecurringMaxActive();
    if (countActive(user) >= maxActive) {
      String bookings = maxActive == 1 ? " recurring booking" : " recurring bookings";
      throw new RequestException(
          "You already have " + maxActive + bookings + ". Cancel one to make another.",
          ErrorCode.INVALID_RECURRING_BOOKING_REQUEST);
    }
  }

  private long countActive(User user) {
    return recurringBookingRepository.countActiveByBookedForId(
        user.getId(), OffsetDateTime.now(clock));
  }

  private BigDecimal price(BookingRequest single, RecurringPlan plan) {
    return plan.studioUse()
        ? BigDecimal.ZERO
        : PriceCalculator.calculateTotalPrice(single.dateFrom(), single.dateTo(), plan.floorFee());
  }
}
