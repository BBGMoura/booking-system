package com.acs.bookingsystem.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.acs.bookingsystem.booking.BookingWithStatus;
import com.acs.bookingsystem.booking.entity.Booking;
import com.acs.bookingsystem.booking.enums.BookingStatusType;
import com.acs.bookingsystem.booking.enums.Room;
import com.acs.bookingsystem.booking.repository.AdvisoryLockRepository;
import com.acs.bookingsystem.booking.repository.BookingRepository;
import com.acs.bookingsystem.booking.request.BookingRequest;
import com.acs.bookingsystem.booking.service.validation.BookingValidator;
import com.acs.bookingsystem.booking.service.validation.ValidationFailure;
import com.acs.bookingsystem.common.exception.AuthorizationException;
import com.acs.bookingsystem.common.exception.LockTimeoutException;
import com.acs.bookingsystem.common.exception.NotFoundException;
import com.acs.bookingsystem.common.exception.RequestException;
import com.acs.bookingsystem.common.exception.model.ErrorCode;
import com.acs.bookingsystem.danceclass.entity.DanceClass;
import com.acs.bookingsystem.danceclass.enums.ClassType;
import com.acs.bookingsystem.danceclass.service.DanceClassService;
import com.acs.bookingsystem.settings.entity.StudioSettings;
import com.acs.bookingsystem.settings.service.StudioSettingsService;
import com.acs.bookingsystem.user.entity.User;
import com.acs.bookingsystem.user.enums.Role;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

@ExtendWith(MockitoExtension.class)
class BookingServiceTest {

  @Mock private BookingRepository bookingRepository;
  @Mock private BookingStatusService bookingStatusService;
  @Mock private BookingValidator bookingValidator;
  @Mock private DanceClassService danceClassService;
  @Mock private AdvisoryLockRepository advisoryLockRepository;

  @Mock private StudioSettingsService settingsService;

  @Spy
  private final Clock clock = Clock.fixed(Instant.parse("2025-06-01T10:00:00Z"), ZoneOffset.UTC);

  @InjectMocks private BookingService bookingService;

  private static final UUID BOOKING_UID = UUID.randomUUID();
  private static final Long USER_ID = 1L;

  private final User user =
      User.builder()
          .id(USER_ID)
          .uid(UUID.randomUUID())
          .email("test@example.com")
          .role(Role.ROLE_USER)
          .build();

  private final User admin =
      User.builder()
          .id(99L)
          .uid(UUID.randomUUID())
          .email("admin@example.com")
          .role(Role.ROLE_ADMIN)
          .build();

  private final DanceClass danceClass =
      new DanceClass(1L, ClassType.PRIVATE, true, BigDecimal.TEN, Role.ROLE_USER);

  private final BookingRequest request =
      new BookingRequest(
          Room.ASTAIRE,
          ClassType.PRIVATE,
          false,
          OffsetDateTime.of(2025, 6, 2, 10, 0, 0, 0, ZoneOffset.UTC),
          OffsetDateTime.of(2025, 6, 2, 11, 0, 0, 0, ZoneOffset.UTC));

  private final Booking booking =
      Booking.builder()
          .uid(BOOKING_UID)
          .bookedFor(user)
          .bookedFrom(OffsetDateTime.parse("2025-06-02T10:00:00Z"))
          .build();

  // --- createBooking ---

  @Test
  void givenValidRequest_whenCreateBooking_thenSavesAndReturnsBookingWithBookedStatus() {
    when(danceClassService.getActiveDanceClass(ClassType.PRIVATE, Role.ROLE_USER))
        .thenReturn(danceClass);
    when(bookingValidator.validate(request)).thenReturn(Optional.empty());
    when(bookingRepository.save(any())).thenReturn(booking);

    var result = bookingService.createBooking(request, user);

    assertThat(result.booking()).isEqualTo(booking);
    assertThat(result.status()).isEqualTo(BookingStatusType.BOOKED);
    verify(bookingRepository).save(any(Booking.class));
  }

  @Test
  void givenValidRequest_whenCreateBooking_thenInsertsBookedStatus() {
    when(danceClassService.getActiveDanceClass(ClassType.PRIVATE, Role.ROLE_USER))
        .thenReturn(danceClass);
    when(bookingValidator.validate(request)).thenReturn(Optional.empty());
    when(bookingRepository.save(any())).thenReturn(booking);

    bookingService.createBooking(request, user);

    verify(bookingStatusService).save(booking, user, BookingStatusType.BOOKED);
  }

  @Test
  void givenValidRequest_whenCreateBooking_thenAcquiresLockForCorrectRoom() {
    when(danceClassService.getActiveDanceClass(ClassType.PRIVATE, Role.ROLE_USER))
        .thenReturn(danceClass);
    when(bookingValidator.validate(request)).thenReturn(Optional.empty());
    when(bookingRepository.save(any())).thenReturn(booking);

    bookingService.createBooking(request, user);

    verify(advisoryLockRepository).acquireRoomLock(Room.ASTAIRE);
  }

  @Test
  void givenLockTimeout_whenCreateBooking_thenThrowsLockTimeoutExceptionAndDoesNotSave() {
    when(danceClassService.getActiveDanceClass(ClassType.PRIVATE, Role.ROLE_USER))
        .thenReturn(danceClass);
    doThrow(
            new LockTimeoutException(
                ErrorCode.BOOKING_LOCK_TIMEOUT.getDescription(),
                new RuntimeException(),
                ErrorCode.BOOKING_LOCK_TIMEOUT))
        .when(advisoryLockRepository)
        .acquireRoomLock(Room.ASTAIRE);

    assertThatThrownBy(() -> bookingService.createBooking(request, user))
        .isInstanceOf(LockTimeoutException.class);

    verify(bookingRepository, never()).save(any());
    verify(bookingStatusService, never()).save(any(), any(), any());
  }

  @Test
  void givenValidationFailure_whenCreateBooking_thenThrowsRequestExceptionAndDoesNotSave() {
    when(danceClassService.getActiveDanceClass(ClassType.PRIVATE, Role.ROLE_USER))
        .thenReturn(danceClass);
    when(bookingValidator.validate(request))
        .thenReturn(
            Optional.of(new ValidationFailure("Time invalid", ErrorCode.BOOKING_TIME_INVALID)));

    assertThatThrownBy(() -> bookingService.createBooking(request, user))
        .isInstanceOf(RequestException.class)
        .hasMessageContaining("Time invalid");

    verify(bookingRepository, never()).save(any());
    verify(bookingStatusService, never()).save(any(), any(), any());
  }

  @Test
  void givenRoomHire_whenCreateBooking_thenBookedForAndCreatedByAreTheUser() {
    when(danceClassService.getActiveDanceClass(ClassType.PRIVATE, Role.ROLE_USER))
        .thenReturn(danceClass);
    when(bookingValidator.validate(request)).thenReturn(Optional.empty());
    when(bookingRepository.save(any())).thenReturn(booking);

    bookingService.createBooking(request, user);

    Booking saved = savedBooking();
    assertThat(saved.getBookingType()).isEqualTo(ClassType.PRIVATE);
    assertThat(saved.getBookedFor()).isEqualTo(user);
    assertThat(saved.getCreatedBy()).isEqualTo(user);
    assertThat(saved.getDanceClass()).isEqualTo(danceClass);
    assertThat(saved.getTotalPrice()).isEqualByComparingTo(BigDecimal.TEN);
  }

  @Test
  void givenAdminBookingForUser_whenCreateBooking_thenCreatedByIsTheAdmin() {
    when(danceClassService.getActiveDanceClass(ClassType.PRIVATE, Role.ROLE_USER))
        .thenReturn(danceClass);
    when(bookingValidator.validate(request)).thenReturn(Optional.empty());
    when(bookingRepository.save(any())).thenReturn(booking);

    bookingService.createBooking(request, user, admin);

    Booking saved = savedBooking();
    assertThat(saved.getBookedFor()).isEqualTo(user);
    assertThat(saved.getCreatedBy()).isEqualTo(admin);
    verify(bookingStatusService).save(booking, admin, BookingStatusType.BOOKED);
  }

  @Test
  void givenAdminAndClosed_whenCreateBooking_thenBookedForTheStudioAtNoCost() {
    when(bookingValidator.validate(closedRequest(false))).thenReturn(Optional.empty());
    when(bookingRepository.save(any())).thenReturn(booking);

    bookingService.createBooking(closedRequest(false), admin);

    Booking saved = savedBooking();
    assertThat(saved.getBookingType()).isEqualTo(ClassType.UNAVAILABLE);
    assertThat(saved.getBookedFor()).isNull();
    assertThat(saved.getCreatedBy()).isEqualTo(admin);
    assertThat(saved.getDanceClass()).isNull();
    assertThat(saved.getTotalPrice()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(saved.isShareable()).isFalse();
    verify(danceClassService, never()).getActiveDanceClass(any(), any());
    verify(advisoryLockRepository).acquireRoomLock(Room.ASTAIRE);
  }

  @Test
  void givenAdminBookingClosedViaAdminEndpoint_whenCreateBooking_thenStillForTheStudio() {
    when(bookingValidator.validate(closedRequest(false))).thenReturn(Optional.empty());
    when(bookingRepository.save(any())).thenReturn(booking);

    bookingService.createBooking(closedRequest(false), user, admin);

    assertThat(savedBooking().getBookedFor()).isNull();
  }

  @Test
  void givenUserAndClosed_whenCreateBooking_thenThrowsAuthorizationExceptionAndDoesNotSave() {
    BookingRequest closed = closedRequest(false);

    assertThatThrownBy(() -> bookingService.createBooking(closed, user))
        .isInstanceOf(AuthorizationException.class);

    verify(bookingRepository, never()).save(any());
    verify(advisoryLockRepository, never()).acquireRoomLock(any());
  }

  @Test
  void givenSharedClosed_whenCreateBooking_thenThrowsRequestException() {
    BookingRequest sharedClosed = closedRequest(true);

    assertThatThrownBy(() -> bookingService.createBooking(sharedClosed, admin))
        .isInstanceOf(RequestException.class)
        .hasMessageContaining("Closed can't be shared");

    verify(bookingRepository, never()).save(any());
  }

  @Test
  void givenGroupClass_whenCreateBooking_thenThrowsRequestExceptionEvenForAdmin() {
    BookingRequest group = requestOfType(ClassType.GROUP);

    assertThatThrownBy(() -> bookingService.createBooking(group, admin))
        .isInstanceOf(RequestException.class)
        .hasMessageContaining("booked through timetables");
    assertThatThrownBy(() -> bookingService.createBooking(group, user))
        .isInstanceOf(RequestException.class);

    verify(bookingRepository, never()).save(any());
  }

  @Test
  void givenUserAndClosed_whenValidateBooking_thenThrowsAuthorizationException() {
    BookingRequest closed = closedRequest(false);

    assertThatThrownBy(() -> bookingService.validateBooking(closed, user))
        .isInstanceOf(AuthorizationException.class);
  }

  @Test
  void givenAdminAndClosed_whenValidateBooking_thenRunsTheClashChecksWithoutAFloorFee() {
    when(bookingValidator.validate(closedRequest(false))).thenReturn(Optional.empty());

    bookingService.validateBooking(closedRequest(false), admin);

    verify(bookingValidator).validate(closedRequest(false));
    verify(danceClassService, never()).getActiveDanceClass(any(), any());
  }

  private Booking savedBooking() {
    ArgumentCaptor<Booking> captor = ArgumentCaptor.forClass(Booking.class);
    verify(bookingRepository).save(captor.capture());
    return captor.getValue();
  }

  private BookingRequest closedRequest(boolean shareable) {
    return new BookingRequest(
        request.room(), ClassType.UNAVAILABLE, shareable, request.dateFrom(), request.dateTo());
  }

  private BookingRequest requestOfType(ClassType type) {
    return new BookingRequest(request.room(), type, false, request.dateFrom(), request.dateTo());
  }

  // --- validateBooking ---

  @Test
  void givenValidRequest_whenValidateBooking_thenPassesWithoutSavingOrLocking() {
    when(danceClassService.getActiveDanceClass(ClassType.PRIVATE, Role.ROLE_USER))
        .thenReturn(danceClass);
    when(bookingValidator.validate(request)).thenReturn(Optional.empty());

    bookingService.validateBooking(request, user);

    verify(bookingRepository, never()).save(any());
    verify(bookingStatusService, never()).save(any(), any(), any());
    verify(advisoryLockRepository, never()).acquireRoomLock(any());
  }

  @Test
  void givenValidationFailure_whenValidateBooking_thenThrowsRequestExceptionWithFailureCode() {
    when(danceClassService.getActiveDanceClass(ClassType.PRIVATE, Role.ROLE_USER))
        .thenReturn(danceClass);
    when(bookingValidator.validate(request))
        .thenReturn(Optional.of(new ValidationFailure("Conflict", ErrorCode.BOOKING_CONFLICT)));

    assertThatThrownBy(() -> bookingService.validateBooking(request, user))
        .isInstanceOfSatisfying(
            RequestException.class,
            e -> assertThat(e.getError()).isEqualTo(ErrorCode.BOOKING_CONFLICT));
  }

  // --- cancelBookingByUserId ---

  @Test
  void
      givenValidUidAndUser_whenCancelBookingByUserId_thenInsertsCancelledStatusWithUserAsCreatedBy() {
    when(bookingRepository.findByUidAndBookedForIdForUpdate(BOOKING_UID, USER_ID))
        .thenReturn(Optional.of(booking));

    when(settingsService.getSettings()).thenReturn(settingsWithWindow(24));

    bookingService.cancelBookingByUserId(BOOKING_UID, USER_ID);

    verify(bookingStatusService).save(booking, user, BookingStatusType.CANCELLED, clock.instant());
  }

  @Test
  void givenCancelledInsideTheWindow_whenCancelBookingByUserId_thenIsCharged() {
    // The clock is 2025-06-01T10:00Z, 23 h before the start
    Booking soon = bookingStartingAt("2025-06-02T09:00:00Z");
    when(bookingRepository.findByUidAndBookedForIdForUpdate(BOOKING_UID, USER_ID))
        .thenReturn(Optional.of(soon));
    when(settingsService.getSettings()).thenReturn(settingsWithWindow(24));

    assertThat(bookingService.cancelBookingByUserId(BOOKING_UID, USER_ID)).isTrue();
  }

  @Test
  void givenCancelledExactlyAtTheWindowEdge_whenCancelBookingByUserId_thenIsNotCharged() {
    Booking edge = bookingStartingAt("2025-06-02T10:00:00Z");
    when(bookingRepository.findByUidAndBookedForIdForUpdate(BOOKING_UID, USER_ID))
        .thenReturn(Optional.of(edge));
    when(settingsService.getSettings()).thenReturn(settingsWithWindow(24));

    assertThat(bookingService.cancelBookingByUserId(BOOKING_UID, USER_ID)).isFalse();
  }

  @Test
  void givenAWindowOfZero_whenCancelBookingByUserId_thenIsNeverCharged() {
    Booking soon = bookingStartingAt("2025-06-01T10:30:00Z");
    when(bookingRepository.findByUidAndBookedForIdForUpdate(BOOKING_UID, USER_ID))
        .thenReturn(Optional.of(soon));
    when(settingsService.getSettings()).thenReturn(settingsWithWindow(0));

    assertThat(bookingService.cancelBookingByUserId(BOOKING_UID, USER_ID)).isFalse();
  }

  @Test
  void givenStudioBooking_whenAdminCancelsInsideTheWindow_thenIsNotCharged() {
    Booking studio =
        Booking.builder()
            .uid(BOOKING_UID)
            .bookedFrom(OffsetDateTime.parse("2025-06-01T10:30:00Z"))
            .build();
    when(bookingRepository.findByUidForUpdate(BOOKING_UID)).thenReturn(Optional.of(studio));

    assertThat(bookingService.cancelBooking(BOOKING_UID, admin)).isFalse();
  }

  @Test
  void givenCancelledInsideTheWindow_whenAdminCancelsBooking_thenIsCharged() {
    Booking soon = bookingStartingAt("2025-06-01T12:00:00Z");
    when(bookingRepository.findByUidForUpdate(BOOKING_UID)).thenReturn(Optional.of(soon));
    when(settingsService.getSettings()).thenReturn(settingsWithWindow(24));

    assertThat(bookingService.cancelBooking(BOOKING_UID, admin)).isTrue();
  }

  private Booking bookingStartingAt(String instant) {
    return Booking.builder()
        .uid(BOOKING_UID)
        .bookedFor(user)
        .bookedFrom(OffsetDateTime.parse(instant))
        .build();
  }

  private static StudioSettings settingsWithWindow(int hours) {
    StudioSettings settings = new StudioSettings();
    settings.setCancellationWindowHours(hours);
    return settings;
  }

  @Test
  void givenBookingNotOwnedByUser_whenCancelBookingByUserId_thenThrowsNotFoundException() {
    when(bookingRepository.findByUidAndBookedForIdForUpdate(BOOKING_UID, USER_ID))
        .thenReturn(Optional.empty());

    assertThatThrownBy(() -> bookingService.cancelBookingByUserId(BOOKING_UID, USER_ID))
        .isInstanceOf(NotFoundException.class);

    verify(bookingStatusService, never()).save(any(), any(), any(), any());
  }

  @Test
  void givenAlreadyCancelled_whenCancelBookingByUserId_thenThrowsAndSavesNothing() {
    when(bookingRepository.findByUidAndBookedForIdForUpdate(BOOKING_UID, USER_ID))
        .thenReturn(Optional.of(booking));
    when(bookingStatusService.resolveStatus(booking)).thenReturn(BookingStatusType.CANCELLED);

    assertThatThrownBy(() -> bookingService.cancelBookingByUserId(BOOKING_UID, USER_ID))
        .isInstanceOfSatisfying(
            RequestException.class,
            e -> assertThat(e.getError()).isEqualTo(ErrorCode.INVALID_BOOKING_REQUEST));

    verify(bookingStatusService, never()).save(any(), any(), any(), any());
  }

  @ParameterizedTest
  @ValueSource(strings = {"2025-06-01T10:00:00Z", "2025-06-01T09:30:00Z", "2025-05-20T10:00:00Z"})
  void givenBookingHasStarted_whenCancelByUserId_thenThrowsAndNothingIsSaved(String start) {
    when(bookingRepository.findByUidAndBookedForIdForUpdate(BOOKING_UID, USER_ID))
        .thenReturn(
            Optional.of(
                Booking.builder().bookedFor(user).bookedFrom(OffsetDateTime.parse(start)).build()));

    assertThatThrownBy(() -> bookingService.cancelBookingByUserId(BOOKING_UID, USER_ID))
        .isInstanceOf(RequestException.class)
        .hasMessage("This booking has already started, so it can't be cancelled.");
    verify(bookingStatusService, never()).save(any(), any(), any(), any());
  }

  @Test
  void givenBookingHasStarted_whenAdminCancels_thenCancelsWithoutCharging() {
    Booking past = bookingStartingAt("2025-05-20T10:00:00Z");
    when(bookingRepository.findByUidForUpdate(BOOKING_UID)).thenReturn(Optional.of(past));
    when(settingsService.getSettings()).thenReturn(settingsWithWindow(24));

    assertThat(bookingService.cancelBooking(BOOKING_UID, admin)).isFalse();
    verify(bookingStatusService).save(past, admin, BookingStatusType.CANCELLED, clock.instant());
  }

  // --- cancelBooking (admin) ---

  @Test
  void givenValidUid_whenAdminCancelsBooking_thenInsertsCancelledStatusWithAdminAsCreatedBy() {
    when(bookingRepository.findByUidForUpdate(BOOKING_UID)).thenReturn(Optional.of(booking));
    when(settingsService.getSettings()).thenReturn(settingsWithWindow(24));

    bookingService.cancelBooking(BOOKING_UID, admin);

    verify(bookingStatusService).save(booking, admin, BookingStatusType.CANCELLED, clock.instant());
  }

  @Test
  void givenUnknownUid_whenAdminCancelsBooking_thenThrowsNotFoundException() {
    when(bookingRepository.findByUidForUpdate(BOOKING_UID)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> bookingService.cancelBooking(BOOKING_UID, user))
        .isInstanceOf(NotFoundException.class);

    verify(bookingStatusService, never()).save(any(), any(), any(), any());
  }

  @Test
  void givenAlreadyCancelled_whenAdminCancelsBooking_thenThrowsAndSavesNothing() {
    when(bookingRepository.findByUidForUpdate(BOOKING_UID)).thenReturn(Optional.of(booking));
    when(bookingStatusService.resolveStatus(booking)).thenReturn(BookingStatusType.CANCELLED);

    assertThatThrownBy(() -> bookingService.cancelBooking(BOOKING_UID, admin))
        .isInstanceOf(RequestException.class);

    verify(bookingStatusService, never()).save(any(), any(), any(), any());
  }

  // --- cancelAllBookingsByUserId ---

  @Test
  void
      givenUserId_whenCancelAllBookings_thenInsertsCancelledForEachActiveBookingWithAdminAsCreatedBy() {
    Booking booking2 = Booking.builder().uid(UUID.randomUUID()).bookedFor(user).build();
    when(bookingRepository.findUpcomingBookingsByUserId(USER_ID))
        .thenReturn(List.of(booking, booking2));

    bookingService.cancelAllBookingsByUserId(USER_ID, admin);

    verify(bookingStatusService).save(booking, admin, BookingStatusType.CANCELLED);
    verify(bookingStatusService).save(booking2, admin, BookingStatusType.CANCELLED);
  }

  // --- getBookingByUid ---

  @Test
  void givenValidUid_whenGetBookingByUid_thenReturnsBookingWithStatus() {
    when(bookingRepository.findByUid(BOOKING_UID)).thenReturn(Optional.of(booking));
    when(bookingStatusService.resolveStatus(booking)).thenReturn(BookingStatusType.BOOKED);

    BookingWithStatus result = bookingService.getBookingByUid(BOOKING_UID);

    assertThat(result.booking().getUid()).isEqualTo(BOOKING_UID);
    assertThat(result.status()).isEqualTo(BookingStatusType.BOOKED);
  }

  @Test
  void givenUnknownUid_whenGetBookingByUid_thenThrowsNotFoundException() {
    when(bookingRepository.findByUid(BOOKING_UID)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> bookingService.getBookingByUid(BOOKING_UID))
        .isInstanceOf(NotFoundException.class);
  }

  // --- getBookingByUidAndUser ---

  @Test
  void givenValidUidAndOwner_whenGetBookingByUidAndUser_thenReturnsBookingWithStatus() {
    when(bookingRepository.findByUidAndBookedForId(BOOKING_UID, USER_ID))
        .thenReturn(Optional.of(booking));
    when(bookingStatusService.resolveStatus(booking)).thenReturn(BookingStatusType.BOOKED);

    BookingWithStatus result = bookingService.getBookingByUidAndUser(BOOKING_UID, USER_ID);

    assertThat(result.booking().getUid()).isEqualTo(BOOKING_UID);
    assertThat(result.status()).isEqualTo(BookingStatusType.BOOKED);
  }

  @Test
  void givenUidNotOwnedByUser_whenGetBookingByUidAndUser_thenThrowsNotFoundException() {
    when(bookingRepository.findByUidAndBookedForId(BOOKING_UID, USER_ID))
        .thenReturn(Optional.empty());

    assertThatThrownBy(() -> bookingService.getBookingByUidAndUser(BOOKING_UID, USER_ID))
        .isInstanceOf(NotFoundException.class);
  }

  // --- getAllBookingsByUserId ---

  @Test
  void givenUserId_whenGetAllBookingsByUserId_thenReturnsPaginatedResults() {
    Page<Booking> page = new PageImpl<>(List.of(booking));
    when(bookingRepository.findAll(any(Specification.class), any(Pageable.class))).thenReturn(page);
    when(bookingStatusService.resolveStatus(booking)).thenReturn(BookingStatusType.BOOKED);

    Page<BookingWithStatus> result = bookingService.getAllBookingsByUserId(USER_ID, 0, 5);

    assertThat(result.getContent()).hasSize(1);
    assertThat(result.getContent().get(0).status()).isEqualTo(BookingStatusType.BOOKED);
  }

  @Test
  void givenNoOrder_whenGetAllBookingsByUserId_thenSortsDescending() {
    Page<Booking> page = new PageImpl<>(List.of(booking));
    ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
    when(bookingRepository.findAll(any(Specification.class), pageableCaptor.capture()))
        .thenReturn(page);
    when(bookingStatusService.resolveStatus(booking)).thenReturn(BookingStatusType.BOOKED);

    bookingService.getAllBookingsByUserId(USER_ID, 0, 5, null, null, null, null);

    Sort.Order order = pageableCaptor.getValue().getSort().getOrderFor("bookedFrom");
    assertThat(order).isNotNull();
    assertThat(order.getDirection()).isEqualTo(Sort.Direction.DESC);
  }

  @Test
  void givenOrderAsc_whenGetAllBookingsByUserId_thenSortsAscending() {
    Page<Booking> page = new PageImpl<>(List.of(booking));
    ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
    when(bookingRepository.findAll(any(Specification.class), pageableCaptor.capture()))
        .thenReturn(page);
    when(bookingStatusService.resolveStatus(booking)).thenReturn(BookingStatusType.BOOKED);

    bookingService.getAllBookingsByUserId(USER_ID, 0, 5, null, null, null, Sort.Direction.ASC);

    Sort.Order order = pageableCaptor.getValue().getSort().getOrderFor("bookedFrom");
    assertThat(order).isNotNull();
    assertThat(order.getDirection()).isEqualTo(Sort.Direction.ASC);
  }

  @Test
  void givenOrderDesc_whenGetAllBookingsByUserId_thenSortsDescending() {
    Page<Booking> page = new PageImpl<>(List.of(booking));
    ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
    when(bookingRepository.findAll(any(Specification.class), pageableCaptor.capture()))
        .thenReturn(page);
    when(bookingStatusService.resolveStatus(booking)).thenReturn(BookingStatusType.BOOKED);

    bookingService.getAllBookingsByUserId(USER_ID, 0, 5, null, null, null, Sort.Direction.DESC);

    Sort.Order order = pageableCaptor.getValue().getSort().getOrderFor("bookedFrom");
    assertThat(order).isNotNull();
    assertThat(order.getDirection()).isEqualTo(Sort.Direction.DESC);
  }

  // --- getAllBookingsByUserUid ---

  @Test
  void givenUserUid_whenGetAllBookingsByUserUid_thenReturnsPaginatedResultsSortedByBookedFrom() {
    UUID userUid = UUID.randomUUID();
    Page<Booking> page = new PageImpl<>(List.of(booking));
    ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
    when(bookingRepository.findAll(any(Specification.class), pageableCaptor.capture()))
        .thenReturn(page);
    when(bookingStatusService.resolveStatus(booking)).thenReturn(BookingStatusType.BOOKED);

    Page<BookingWithStatus> result =
        bookingService.getAllBookingsByUserUid(userUid, 0, 10, null, null, null, null);

    assertThat(result.getContent()).hasSize(1);
    Sort.Order order = pageableCaptor.getValue().getSort().getOrderFor("bookedFrom");
    assertThat(order).isNotNull();
    assertThat(order.getDirection()).isEqualTo(Sort.Direction.DESC);
  }

  @Test
  void givenAscOrder_whenGetAllBookingsByUserUid_thenSortsAscending() {
    ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
    when(bookingRepository.findAll(any(Specification.class), pageableCaptor.capture()))
        .thenReturn(new PageImpl<>(List.of(booking)));
    when(bookingStatusService.resolveStatus(booking)).thenReturn(BookingStatusType.BOOKED);

    bookingService.getAllBookingsByUserUid(
        UUID.randomUUID(), 0, 10, null, null, null, Sort.Direction.ASC);

    Sort.Order order = pageableCaptor.getValue().getSort().getOrderFor("bookedFrom");
    assertThat(order).isNotNull();
    assertThat(order.getDirection()).isEqualTo(Sort.Direction.ASC);
  }

  // --- getBookingsByRoomAndDates ---

  @Test
  void givenRoomAndDates_whenGetBookingsByRoomAndDates_thenReturnsBookings() {
    OffsetDateTime from = OffsetDateTime.of(2025, 6, 2, 10, 0, 0, 0, ZoneOffset.UTC);
    OffsetDateTime to = OffsetDateTime.of(2025, 6, 2, 11, 0, 0, 0, ZoneOffset.UTC);
    when(bookingRepository.findActiveBookingsForRoomAndTimeRange(Room.ASTAIRE, null, from, to))
        .thenReturn(List.of(booking));
    when(bookingStatusService.resolveStatus(booking)).thenReturn(BookingStatusType.BOOKED);

    List<BookingWithStatus> result =
        bookingService.getBookingsByRoomAndDates(Room.ASTAIRE, from, to);

    assertThat(result).hasSize(1);
    assertThat(result.get(0).status()).isEqualTo(BookingStatusType.BOOKED);
  }
}
