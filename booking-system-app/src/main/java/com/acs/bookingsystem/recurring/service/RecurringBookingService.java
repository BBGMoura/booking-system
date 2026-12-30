package com.acs.bookingsystem.recurring.service;

import com.acs.bookingsystem.booking.entity.Booking;
import com.acs.bookingsystem.booking.repository.AdvisoryLockRepository;
import com.acs.bookingsystem.booking.request.BookingRequest;
import com.acs.bookingsystem.booking.service.BookingService;
import com.acs.bookingsystem.booking.service.validation.BookingValidator;
import com.acs.bookingsystem.booking.service.validation.ScheduleProperties;
import com.acs.bookingsystem.booking.service.validation.ValidationFailure;
import com.acs.bookingsystem.common.exception.RequestException;
import com.acs.bookingsystem.common.exception.model.ErrorCode;
import com.acs.bookingsystem.danceclass.entity.DanceClass;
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
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Slf4j
public class RecurringBookingService {

  private static final DateTimeFormatter DAY_FORMAT =
      DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);

  private final RecurringBookingRepository recurringBookingRepository;
  private final BookingService bookingService;
  private final BookingValidator bookingValidator;
  private final AdvisoryLockRepository advisoryLockRepository;
  private final StudioSettingsService settingsService;
  private final ScheduleProperties scheduleProperties;
  private final Clock clock;
  private final RecurringDates recurringDates;

  public RecurringBookingService(
      RecurringBookingRepository recurringBookingRepository,
      BookingService bookingService,
      BookingValidator bookingValidator,
      AdvisoryLockRepository advisoryLockRepository,
      StudioSettingsService settingsService,
      ScheduleProperties scheduleProperties,
      Clock clock) {
    this.recurringBookingRepository = recurringBookingRepository;
    this.bookingService = bookingService;
    this.bookingValidator = bookingValidator;
    this.advisoryLockRepository = advisoryLockRepository;
    this.settingsService = settingsService;
    this.scheduleProperties = scheduleProperties;
    this.clock = clock;
    this.recurringDates = new RecurringDates(scheduleProperties);
  }

  /** What is already known about a request once every rule that doesn't need a booking passed. */
  private record Plan(
      List<SeriesDate> dates, Set<LocalDate> excluded, DanceClass floorFee, boolean studioUse) {

    List<LocalDate> datesToBook() {
      return dates.stream()
          .filter(seriesDate -> !seriesDate.closed())
          .map(SeriesDate::date)
          .filter(date -> !excluded.contains(date))
          .toList();
    }
  }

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
    Plan plan = plan(request, user);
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
    Plan plan = plan(request, user);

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
      BookingRequest single = singleRequest(request, date);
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
      RecurringBookingRequest request, Plan plan, SeriesDate seriesDate) {
    LocalDate date = seriesDate.date();
    if (seriesDate.closed()) {
      return PreviewDate.closed(date);
    }
    if (plan.excluded().contains(date)) {
      return PreviewDate.excluded(date);
    }
    BookingRequest single = singleRequest(request, date);
    return bookingValidator
        .validate(single)
        .map(failure -> PreviewDate.taken(date, failure))
        .orElseGet(() -> PreviewDate.free(date, price(single, plan)));
  }

  private RecurringBooking saveSeries(
      RecurringBookingRequest request, Plan plan, User bookedFor, User createdBy) {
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

  /** Runs every rule that doesn't depend on what is already booked, before any date is checked. */
  private Plan plan(RecurringBookingRequest request, User user) {
    DanceClass floorFee =
        bookingService.resolveFloorFee(request.classType(), request.shareable(), user, user);

    LocalDate today = LocalDate.now(clock.withZone(scheduleProperties.getZone()));
    if (request.startDate().isBefore(today)) {
      throw invalid("The start date can't be in the past.");
    }
    if (!request.endDate().isAfter(request.startDate())) {
      throw invalid("The end date must be after the start date.");
    }

    int maxDates = settingsService.getSettings().getRecurringMaxDates();
    List<SeriesDate> dates =
        recurringDates.dates(request.frequency(), request.startDate(), request.endDate(), maxDates);
    List<LocalDate> openDates =
        dates.stream().filter(d -> !d.closed()).map(SeriesDate::date).toList();
    if (openDates.isEmpty()) {
      throw invalid("None of the dates can be booked because the studio is closed on all of them.");
    }
    if (openDates.size() > maxDates) {
      throw invalid(
          "A recurring booking can have up to "
              + maxDates
              + " dates. The last one can be "
              + DAY_FORMAT.format(openDates.get(maxDates - 1))
              + ".");
    }

    Set<LocalDate> excluded =
        request.excludedDates() == null ? Set.of() : new TreeSet<>(request.excludedDates());
    for (LocalDate date : excluded) {
      if (!openDates.contains(date)) {
        throw invalid(
            DAY_FORMAT.format(date) + " is not one of the dates in this recurring booking.");
      }
    }

    // The times are the same on every date, so one date stands in for all of them.
    LocalDate first = openDates.get(0);
    OffsetDateTime firstStart = recurringDates.at(first, request.startTime());
    bookingValidator
        .validateTimes(singleRequest(request, first))
        .ifPresent(
            failure -> {
              throw new RequestException(failure.message(), failure.code());
            });
    if (!excluded.contains(first) && firstStart.isBefore(OffsetDateTime.now(clock))) {
      throw invalid("The first date has already started.");
    }
    return new Plan(dates, excluded, floorFee, request.classType().isStudioUse());
  }

  private void checkActiveLimit(User user) {
    int maxActive = settingsService.getSettings().getRecurringMaxActive();
    if (countActive(user) >= maxActive) {
      throw invalid(
          "You already have " + maxActive + " recurring bookings. Cancel one to make another.");
    }
  }

  private long countActive(User user) {
    return recurringBookingRepository.countActiveByBookedForId(
        user.getId(), OffsetDateTime.now(clock));
  }

  private BookingRequest singleRequest(RecurringBookingRequest request, LocalDate date) {
    return new BookingRequest(
        request.room(),
        request.classType(),
        request.shareable(),
        recurringDates.at(date, request.startTime()),
        recurringDates.at(date, request.endTime()));
  }

  private BigDecimal price(BookingRequest single, Plan plan) {
    return plan.studioUse()
        ? BigDecimal.ZERO
        : PriceCalculator.calculateTotalPrice(single.dateFrom(), single.dateTo(), plan.floorFee());
  }

  private static RequestException invalid(String message) {
    return new RequestException(message, ErrorCode.INVALID_RECURRING_BOOKING_REQUEST);
  }
}
