package com.acs.bookingsystem.booking.service;

import com.acs.bookingsystem.booking.BookingWithStatus;
import com.acs.bookingsystem.booking.LateCancellationRule;
import com.acs.bookingsystem.booking.entity.Booking;
import com.acs.bookingsystem.booking.enums.BookingStatusType;
import com.acs.bookingsystem.booking.enums.Room;
import com.acs.bookingsystem.booking.repository.AdvisoryLockRepository;
import com.acs.bookingsystem.booking.repository.BookingRepository;
import com.acs.bookingsystem.booking.repository.BookingSpecifications;
import com.acs.bookingsystem.booking.request.BookingRequest;
import com.acs.bookingsystem.booking.service.validation.BookingValidator;
import com.acs.bookingsystem.common.exception.AuthorizationException;
import com.acs.bookingsystem.common.exception.NotFoundException;
import com.acs.bookingsystem.common.exception.RequestException;
import com.acs.bookingsystem.common.exception.model.ErrorCode;
import com.acs.bookingsystem.danceclass.entity.DanceClass;
import com.acs.bookingsystem.danceclass.enums.ClassType;
import com.acs.bookingsystem.danceclass.service.DanceClassService;
import com.acs.bookingsystem.payment.PriceCalculator;
import com.acs.bookingsystem.recurring.entity.RecurringBooking;
import com.acs.bookingsystem.settings.service.StudioSettingsService;
import com.acs.bookingsystem.user.entity.User;
import com.acs.bookingsystem.user.enums.Role;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@AllArgsConstructor
@Slf4j
public class BookingService {

  private final BookingRepository bookingRepository;
  private final BookingStatusService bookingStatusService;
  private final BookingValidator bookingValidator;
  private final DanceClassService danceClassService;
  private final AdvisoryLockRepository advisoryLockRepository;
  private final StudioSettingsService settingsService;
  private final Clock clock;

  public BookingWithStatus getBookingByUid(UUID uid) {
    Booking booking = fetchBookingByUid(uid);
    return new BookingWithStatus(booking, bookingStatusService.resolveStatus(booking));
  }

  public BookingWithStatus getBookingByUidAndUser(UUID uid, Long userId) {
    Booking booking = fetchBookingByUidAndUser(uid, userId);
    return new BookingWithStatus(booking, bookingStatusService.resolveStatus(booking));
  }

  public Page<BookingWithStatus> getAllBookingsByUserId(Long userId, int page, int size) {
    return getAllBookingsByUserId(userId, page, size, null, null, null, null);
  }

  /**
   * @param dateFrom/dateTo each independently optional: bookings starting at/after dateFrom and/or
   *     before dateTo. Checked against bookedFrom alone — bookings can never span more than one day
   *     (BookingTimeValidator enforces same-day start/end), so no overlap logic is needed here.
   * @param order sort direction on bookedFrom; defaults to descending (today's existing behavior)
   *     when not given
   */
  public Page<BookingWithStatus> getAllBookingsByUserId(
      Long userId,
      int page,
      int size,
      BookingStatusType status,
      OffsetDateTime dateFrom,
      OffsetDateTime dateTo,
      Sort.Direction order) {
    return findFiltered(
        BookingSpecifications.forUser(userId), page, size, status, dateFrom, dateTo, order);
  }

  /** Same filters and sorting as {@link #getAllBookingsByUserId}, for the user with this uid. */
  public Page<BookingWithStatus> getAllBookingsByUserUid(
      UUID userUid,
      int page,
      int size,
      BookingStatusType status,
      OffsetDateTime dateFrom,
      OffsetDateTime dateTo,
      Sort.Direction order) {
    return findFiltered(
        BookingSpecifications.forUserUid(userUid), page, size, status, dateFrom, dateTo, order);
  }

  public List<BookingWithStatus> getBookingsByRoomAndDates(
      Room room, OffsetDateTime dateFrom, OffsetDateTime dateTo) {
    return bookingRepository
        .findActiveBookingsForRoomAndTimeRange(room, null, dateFrom, dateTo)
        .stream()
        .map(b -> new BookingWithStatus(b, bookingStatusService.resolveStatus(b)))
        .toList();
  }

  /**
   * Runs the same checks as {@link #createBooking} without saving. Unlike createBooking it takes no
   * room lock: nothing is written, so the answer is only a snapshot and a later create can still be
   * rejected if another booking lands first.
   */
  public void validateBooking(BookingRequest bookingRequest, User user) {
    resolveFloorFee(bookingRequest, user);
    validateOrThrow(bookingRequest);
  }

  /** A booking the signed-in user makes for themselves (or, for Closed, for the studio). */
  @Transactional
  public BookingWithStatus createBooking(BookingRequest bookingRequest, User user) {
    return create(bookingRequest, user, user);
  }

  /**
   * @param bookedFor who the booking is for. Ignored for studio use, which is never for a person.
   * @param createdBy who is making the booking; must be an admin to book Closed.
   */
  @Transactional
  public BookingWithStatus createBooking(
      BookingRequest bookingRequest, User bookedFor, User createdBy) {
    return create(bookingRequest, bookedFor, createdBy);
  }

  /**
   * Builds, prices and saves one booking with its BOOKED status. The caller has already taken the
   * room lock and validated the request.
   *
   * @param recurringBooking the series this booking belongs to, or null for a single booking.
   */
  public Booking saveBooking(
      BookingRequest bookingRequest,
      DanceClass floorFee,
      User bookedFor,
      User createdBy,
      RecurringBooking recurringBooking) {
    boolean studioUse = bookingRequest.classType().isStudioUse();
    BigDecimal totalCost =
        studioUse
            ? BigDecimal.ZERO
            : PriceCalculator.calculateTotalPrice(
                bookingRequest.dateFrom(), bookingRequest.dateTo(), floorFee);

    Booking booking =
        bookingRepository.save(
            Booking.builder()
                .bookingType(bookingRequest.classType())
                .bookedFor(studioUse ? null : bookedFor)
                .createdBy(createdBy)
                .room(bookingRequest.room())
                .danceClass(floorFee)
                .shareable(bookingRequest.isShareable())
                .recurringBooking(recurringBooking)
                .bookedFrom(bookingRequest.dateFrom())
                .bookedTo(bookingRequest.dateTo())
                .totalPrice(totalCost)
                .build());

    bookingStatusService.save(booking, createdBy, BookingStatusType.BOOKED);
    return booking;
  }

  /** Returns the floor fee that prices room hire of this type, or null for studio use. */
  public DanceClass resolveFloorFee(
      ClassType type, boolean shareable, User bookedFor, User createdBy) {
    if (type == ClassType.GROUP) {
      throw new RequestException(
          "Group classes are booked through timetables.", ErrorCode.INVALID_BOOKING_REQUEST);
    }
    if (type.isStudioUse()) {
      if (createdBy.getRole() != Role.ROLE_ADMIN) {
        throw new AuthorizationException(
            "Only admins can book the studio as Closed.", ErrorCode.INVALID_BOOKING_REQUEST);
      }
      if (shareable) {
        throw new RequestException("Closed can't be shared.", ErrorCode.INVALID_BOOKING_REQUEST);
      }
      return null;
    }
    return danceClassService.getActiveDanceClass(type, bookedFor.getRole());
  }

  /**
   * Refuses a booking that has started: cancelling after the start is never late, so it would wipe
   * the charge for a session that took place. Admins still can, to correct mistakes.
   *
   * @return whether the cancellation is charged, i.e. late under the current window
   */
  @Transactional
  public boolean cancelBookingByUserId(UUID bookingUid, Long userId) {
    Booking booking =
        bookingRepository
            .findByUidAndBookedForIdForUpdate(bookingUid, userId)
            .orElseThrow(() -> bookingNotFound(bookingUid));
    // Read once so a booking that starts during the request can't pass this check and then be
    // cancelled for free.
    Instant now = clock.instant();
    if (!booking.getBookedFrom().toInstant().isAfter(now)) {
      throw new RequestException(
          "This booking has already started, so it can't be cancelled.",
          ErrorCode.INVALID_BOOKING_REQUEST);
    }
    return cancel(booking, booking.getBookedFor(), now);
  }

  /** Returns whether the cancellation is charged, i.e. late under the current window. */
  @Transactional
  @PreAuthorize("hasRole('ROLE_ADMIN')")
  public boolean cancelBooking(UUID bookingUid, User admin) {
    Booking booking =
        bookingRepository
            .findByUidForUpdate(bookingUid)
            .orElseThrow(() -> bookingNotFound(bookingUid));
    return cancel(booking, admin, clock.instant());
  }

  @Transactional
  public void cancelAllBookingsByUserId(Long userId, User cancelledBy) {
    log.debug("Cancelling upcoming bookings for user {}", userId);
    List<Booking> upcomingBookings = bookingRepository.findUpcomingBookingsByUserId(userId);
    upcomingBookings.forEach(
        b -> bookingStatusService.save(b, cancelledBy, BookingStatusType.CANCELLED));
    log.debug("Cancelled {} bookings for user {}", upcomingBookings.size(), userId);
  }

  private Page<BookingWithStatus> findFiltered(
      Specification<Booking> userSpec,
      int page,
      int size,
      BookingStatusType status,
      OffsetDateTime dateFrom,
      OffsetDateTime dateTo,
      Sort.Direction order) {
    Sort.Direction direction = order != null ? order : Sort.Direction.DESC;
    Pageable pageable = PageRequest.of(page, size, Sort.by(direction, "bookedFrom"));

    Specification<Booking> spec =
        Specification.where(userSpec)
            .and(BookingSpecifications.hasLatestStatus(status))
            .and(BookingSpecifications.inRange(dateFrom, dateTo));

    return bookingRepository
        .findAll(spec, pageable)
        .map(b -> new BookingWithStatus(b, bookingStatusService.resolveStatus(b)));
  }

  // Both public overloads call this rather than each other: a call through `this` skips the
  // transactional proxy, so only the outer method's @Transactional would apply.
  private BookingWithStatus create(BookingRequest bookingRequest, User bookedFor, User createdBy) {
    log.info("Creating booking made by user with uid {}", createdBy.getUid());

    DanceClass floorFee = resolveFloorFee(bookingRequest, bookedFor, createdBy);

    advisoryLockRepository.acquireRoomLock(bookingRequest.room());

    validateOrThrow(bookingRequest);

    Booking booking = saveBooking(bookingRequest, floorFee, bookedFor, createdBy, null);
    log.info("Created booking {}", booking.getUid());
    return new BookingWithStatus(booking, BookingStatusType.BOOKED);
  }

  private DanceClass resolveFloorFee(BookingRequest request, User user) {
    return resolveFloorFee(request, user, user);
  }

  /** Returns the floor fee that prices a room hire booking, or null for studio use. */
  private DanceClass resolveFloorFee(BookingRequest request, User bookedFor, User createdBy) {
    return resolveFloorFee(request.classType(), request.isShareable(), bookedFor, createdBy);
  }

  // cancelledAt is passed in so the stored cancellation time and the charged answer can't disagree.
  private boolean cancel(Booking booking, User cancelledBy, Instant cancelledAt) {
    // A second CANCELLED row would give invoicing a later cancellation time to read, which could
    // turn a free cancellation into a late one. The caller has locked the booking's row, so a
    // concurrent cancel waits here and then sees CANCELLED.
    if (bookingStatusService.resolveStatus(booking) == BookingStatusType.CANCELLED) {
      throw new RequestException(
          "This booking is already cancelled.", ErrorCode.INVALID_BOOKING_REQUEST);
    }
    bookingStatusService.save(booking, cancelledBy, BookingStatusType.CANCELLED, cancelledAt);
    if (booking.isForStudio()) {
      return false;
    }
    return LateCancellationRule.isLate(
        booking.getBookedFrom().toInstant(),
        cancelledAt,
        settingsService.getSettings().getCancellationWindowHours());
  }

  private void validateOrThrow(BookingRequest bookingRequest) {
    bookingValidator
        .validate(bookingRequest)
        .ifPresent(
            f -> {
              throw new RequestException(f.message(), f.code());
            });
  }

  private Booking fetchBookingByUid(UUID uid) {
    return bookingRepository.findByUid(uid).orElseThrow(() -> bookingNotFound(uid));
  }

  private static NotFoundException bookingNotFound(UUID uid) {
    return new NotFoundException("Could not find booking " + uid, ErrorCode.INVALID_BOOKING_ID);
  }

  private Booking fetchBookingByUidAndUser(UUID uid, Long userId) {
    return bookingRepository
        .findByUidAndBookedForId(uid, userId)
        .orElseThrow(() -> bookingNotFound(uid));
  }
}
