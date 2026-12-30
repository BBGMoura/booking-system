package com.acs.bookingsystem.recurring.service;

import com.acs.bookingsystem.booking.request.BookingRequest;
import com.acs.bookingsystem.booking.service.BookingService;
import com.acs.bookingsystem.booking.service.validation.BookingValidator;
import com.acs.bookingsystem.booking.service.validation.ScheduleProperties;
import com.acs.bookingsystem.common.exception.RequestException;
import com.acs.bookingsystem.common.exception.model.ErrorCode;
import com.acs.bookingsystem.danceclass.entity.DanceClass;
import com.acs.bookingsystem.recurring.request.RecurringBookingRequest;
import com.acs.bookingsystem.recurring.service.RecurringDates.SeriesDate;
import com.acs.bookingsystem.settings.service.StudioSettingsService;
import com.acs.bookingsystem.user.entity.User;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/** Checks a recurring booking request against the rules and works out what it would book. */
@Component
class RecurringBookingPlanner {

  private static final DateTimeFormatter DAY_FORMAT =
      DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);
  private static final DateTimeFormatter DAY_AND_YEAR_FORMAT =
      DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.UK);

  private final BookingService bookingService;
  private final BookingValidator bookingValidator;
  private final StudioSettingsService settingsService;
  private final ScheduleProperties scheduleProperties;
  private final Clock clock;
  private final RecurringDates recurringDates;

  RecurringBookingPlanner(
      BookingService bookingService,
      BookingValidator bookingValidator,
      StudioSettingsService settingsService,
      ScheduleProperties scheduleProperties,
      Clock clock) {
    this.bookingService = bookingService;
    this.bookingValidator = bookingValidator;
    this.settingsService = settingsService;
    this.scheduleProperties = scheduleProperties;
    this.clock = clock;
    this.recurringDates = new RecurringDates(scheduleProperties);
  }

  /** Runs every rule that doesn't depend on what is already booked, before any date is checked. */
  public RecurringPlan plan(RecurringBookingRequest request, User user) {
    DanceClass floorFee =
        bookingService.resolveFloorFee(request.classType(), request.shareable(), user, user);

    LocalDate today = LocalDate.now(clock.withZone(scheduleProperties.getZone()));
    if (request.startDate().isBefore(today)) {
      throw invalid("The start date can't be in the past.");
    }
    if (!request.endDate().isAfter(request.startDate())) {
      throw invalid("The end date must be after the start date.");
    }

    boolean studioUse = request.classType().isStudioUse();
    LocalDate lastStudioDate = request.startDate().plusYears(1);
    if (studioUse && request.endDate().isAfter(lastStudioDate)) {
      throw invalid(
          "Closed can repeat for up to a year. The last date can be "
              + DAY_AND_YEAR_FORMAT.format(lastStudioDate)
              + ".");
    }

    // The limit in Settings stops one person taking too many slots. Closed is the studio's own, and
    // the year above is enough to stop a mistyped end date from making thousands of bookings.
    int maxDates =
        studioUse ? Integer.MAX_VALUE : settingsService.getSettings().getRecurringMaxDates();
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
        .validateTimes(bookingRequestOn(request, first))
        .ifPresent(
            failure -> {
              throw new RequestException(failure.message(), failure.code());
            });
    if (!excluded.contains(first) && firstStart.isBefore(OffsetDateTime.now(clock))) {
      throw invalid("The first date has already started.");
    }
    return new RecurringPlan(dates, excluded, floorFee, studioUse);
  }

  /** The single booking this request makes on one of its dates. */
  public BookingRequest bookingRequestOn(RecurringBookingRequest request, LocalDate date) {
    return new BookingRequest(
        request.room(),
        request.classType(),
        request.shareable(),
        recurringDates.at(date, request.startTime()),
        recurringDates.at(date, request.endTime()));
  }

  private static RequestException invalid(String message) {
    return new RequestException(message, ErrorCode.INVALID_RECURRING_BOOKING_REQUEST);
  }
}
