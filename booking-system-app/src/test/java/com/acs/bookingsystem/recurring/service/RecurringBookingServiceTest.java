package com.acs.bookingsystem.recurring.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.acs.bookingsystem.booking.entity.Booking;
import com.acs.bookingsystem.booking.enums.Room;
import com.acs.bookingsystem.booking.repository.AdvisoryLockRepository;
import com.acs.bookingsystem.booking.request.BookingRequest;
import com.acs.bookingsystem.booking.service.BookingService;
import com.acs.bookingsystem.booking.service.validation.BookingValidator;
import com.acs.bookingsystem.booking.service.validation.ScheduleProperties;
import com.acs.bookingsystem.booking.service.validation.ValidationFailure;
import com.acs.bookingsystem.common.exception.AuthorizationException;
import com.acs.bookingsystem.common.exception.RequestException;
import com.acs.bookingsystem.common.exception.model.ErrorCode;
import com.acs.bookingsystem.danceclass.entity.DanceClass;
import com.acs.bookingsystem.danceclass.enums.ClassType;
import com.acs.bookingsystem.recurring.entity.RecurringBooking;
import com.acs.bookingsystem.recurring.enums.Frequency;
import com.acs.bookingsystem.recurring.repository.RecurringBookingRepository;
import com.acs.bookingsystem.recurring.request.RecurringBookingRequest;
import com.acs.bookingsystem.recurring.response.DateState;
import com.acs.bookingsystem.recurring.response.PreviewDate;
import com.acs.bookingsystem.recurring.response.RecurringBookingPreview;
import com.acs.bookingsystem.recurring.response.RecurringBookingResponse;
import com.acs.bookingsystem.recurring.response.RecurringLimits;
import com.acs.bookingsystem.settings.entity.StudioSettings;
import com.acs.bookingsystem.settings.service.StudioSettingsService;
import com.acs.bookingsystem.user.entity.User;
import com.acs.bookingsystem.user.enums.Role;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Month;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RecurringBookingServiceTest {

  // Monday 1 March 2027, 08:00 in London. 6 March 2027 is a Saturday.
  private static final Instant NOW = Instant.parse("2027-03-01T08:00:00Z");
  private static final LocalDate SAT_6_MAR = LocalDate.of(2027, Month.MARCH, 6);

  @Mock private RecurringBookingRepository recurringBookingRepository;
  @Mock private BookingService bookingService;
  @Mock private BookingValidator bookingValidator;
  @Mock private AdvisoryLockRepository advisoryLockRepository;
  @Mock private StudioSettingsService settingsService;

  private RecurringBookingService service;
  private StudioSettings settings;

  private final User user =
      User.builder().id(1L).uid(UUID.randomUUID()).role(Role.ROLE_USER).build();
  private final User admin =
      User.builder().id(99L).uid(UUID.randomUUID()).role(Role.ROLE_ADMIN).build();
  private final DanceClass floorFee =
      new DanceClass(1L, ClassType.PRACTICE, true, BigDecimal.TEN, Role.ROLE_USER);

  @BeforeEach
  void setUp() {
    settings = new StudioSettings();
    settings.setRecurringMaxDates(5);
    settings.setRecurringMaxActive(3);
    lenient().when(settingsService.getSettings()).thenReturn(settings);
    service = serviceWith(schedule(true));
  }

  private RecurringBookingService serviceWith(ScheduleProperties schedule) {
    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    return new RecurringBookingService(
        recurringBookingRepository,
        new RecurringBookingPlanner(
            bookingService, bookingValidator, settingsService, schedule, clock),
        bookingService,
        bookingValidator,
        advisoryLockRepository,
        settingsService,
        clock);
  }

  private ScheduleProperties schedule(boolean sundayOpen) {
    ScheduleProperties props = new ScheduleProperties();
    props.setWeekday(hours("09:00", "19:00"));
    props.setSaturday(hours("09:30", "19:30"));
    props.setSunday(sundayOpen ? hours("11:00", "17:00") : null);
    return props;
  }

  private ScheduleProperties.DayTime hours(String opening, String closing) {
    ScheduleProperties.DayTime dayTime = new ScheduleProperties.DayTime();
    dayTime.setOpening(LocalTime.parse(opening));
    dayTime.setClosing(LocalTime.parse(closing));
    return dayTime;
  }

  private RecurringBookingRequest weekly(int weeks) {
    return request(
        ClassType.PRACTICE, Frequency.WEEKLY, SAT_6_MAR, SAT_6_MAR.plusWeeks(weeks - 1), null);
  }

  private RecurringBookingRequest request(
      ClassType type,
      Frequency frequency,
      LocalDate start,
      LocalDate end,
      List<LocalDate> excluded) {
    return new RecurringBookingRequest(
        "  Practice  ",
        Room.ASTAIRE,
        type,
        false,
        frequency,
        start,
        end,
        LocalTime.of(10, 0),
        LocalTime.of(11, 0),
        excluded);
  }

  private void givenFloorFee() {
    lenient()
        .when(bookingService.resolveFloorFee(any(), anyBoolean(), any(), any()))
        .thenReturn(floorFee);
  }

  private void givenEverythingFree() {
    lenient().when(bookingValidator.validate(any())).thenReturn(Optional.empty());
    lenient().when(bookingValidator.validateTimes(any())).thenReturn(Optional.empty());
  }

  private void givenSaveReturnsABooking() {
    when(recurringBookingRepository.save(any(RecurringBooking.class)))
        .thenAnswer(i -> i.getArgument(0));
    when(bookingService.saveBooking(any(), any(), any(), any(), any()))
        .thenAnswer(i -> Booking.builder().uid(UUID.randomUUID()).build());
  }

  // --- preview ---

  @Test
  void preview_showsEachDatesStateAndAddsUpOnlyTheFreePrices() {
    givenFloorFee();
    givenEverythingFree();
    ValidationFailure clash =
        new ValidationFailure("Booking timeslot is unavailable.", ErrorCode.BOOKING_CONFLICT);
    when(bookingValidator.validate(any()))
        .thenReturn(Optional.empty())
        .thenReturn(Optional.of(clash))
        .thenReturn(Optional.empty());

    RecurringBookingPreview preview =
        service.preview(
            request(
                ClassType.PRACTICE,
                Frequency.WEEKLY,
                SAT_6_MAR,
                SAT_6_MAR.plusWeeks(3),
                List.of(SAT_6_MAR.plusWeeks(2))),
            user);

    assertThat(preview.dates())
        .extracting(PreviewDate::state)
        .containsExactly(DateState.FREE, DateState.TAKEN, DateState.EXCLUDED, DateState.FREE);
    assertThat(preview.dates().get(0).price()).isEqualByComparingTo("10.00");
    assertThat(preview.dates().get(1).message()).isEqualTo("Booking timeslot is unavailable.");
    assertThat(preview.dates().get(1).code()).isEqualTo(ErrorCode.BOOKING_CONFLICT);
    assertThat(preview.bookableCount()).isEqualTo(2);
    assertThat(preview.total()).isEqualByComparingTo("20.00");
  }

  @Test
  void preview_marksClosedDaysOfADailySeries() {
    service = serviceWith(schedule(false));
    givenFloorFee();
    givenEverythingFree();

    RecurringBookingPreview preview =
        service.preview(
            request(ClassType.PRACTICE, Frequency.DAILY, SAT_6_MAR, SAT_6_MAR.plusDays(5), null),
            user);

    assertThat(preview.dates()).hasSize(6);
    assertThat(preview.dates().get(1).state()).isEqualTo(DateState.CLOSED);
    assertThat(preview.bookableCount()).isEqualTo(5);
  }

  @Test
  void preview_savesNothingAndTakesNoLock() {
    givenFloorFee();
    givenEverythingFree();

    service.preview(weekly(3), user);

    verifyNoInteractions(advisoryLockRepository);
    verify(recurringBookingRepository, never()).save(any());
    verify(bookingService, never()).saveBooking(any(), any(), any(), any(), any());
  }

  @Test
  void preview_ofARecurringClosedCostsNothing() {
    when(bookingService.resolveFloorFee(eq(ClassType.UNAVAILABLE), eq(false), any(), any()))
        .thenReturn(null);
    givenEverythingFree();

    RecurringBookingPreview preview =
        service.preview(
            request(
                ClassType.UNAVAILABLE, Frequency.WEEKLY, SAT_6_MAR, SAT_6_MAR.plusWeeks(2), null),
            admin);

    assertThat(preview.total()).isEqualByComparingTo("0");
    assertThat(preview.dates()).allMatch(d -> d.price().signum() == 0);
    verify(recurringBookingRepository, never()).countActiveByBookedForId(anyLong(), any());
  }

  @Test
  void preview_rejectsAPersonWhoAlreadyHasTheMaximumActive() {
    givenFloorFee();
    givenEverythingFree();
    when(recurringBookingRepository.countActiveByBookedForId(eq(1L), any())).thenReturn(3L);

    RecurringBookingRequest request = weekly(3);

    assertThatThrownBy(() -> service.preview(request, user))
        .isInstanceOf(RequestException.class)
        .hasMessage("You already have 3 recurring bookings. Cancel one to make another.");
  }

  // --- create ---

  @Test
  void create_booksFreeDatesForTheUserAndSkipsClashes() {
    givenFloorFee();
    givenSaveReturnsABooking();
    when(bookingValidator.validateTimes(any())).thenReturn(Optional.empty());
    ValidationFailure clash =
        new ValidationFailure("Booking timeslot is unavailable.", ErrorCode.BOOKING_CONFLICT);
    when(bookingValidator.validate(any()))
        .thenReturn(Optional.empty())
        .thenReturn(Optional.of(clash))
        .thenReturn(Optional.empty());

    RecurringBookingResponse response = service.create(weekly(3), user);

    assertThat(response.booked())
        .extracting(b -> b.date())
        .containsExactly(SAT_6_MAR, SAT_6_MAR.plusWeeks(2));
    assertThat(response.skipped()).hasSize(1);
    assertThat(response.skipped().get(0).date()).isEqualTo(SAT_6_MAR.plusWeeks(1));
    assertThat(response.skipped().get(0).code()).isEqualTo(ErrorCode.BOOKING_CONFLICT);
    assertThat(response.excluded()).isEmpty();

    ArgumentCaptor<RecurringBooking> series = ArgumentCaptor.forClass(RecurringBooking.class);
    verify(recurringBookingRepository).save(series.capture());
    assertThat(series.getValue().getName()).isEqualTo("Practice");
    assertThat(series.getValue().getBookedFor()).isSameAs(user);
    assertThat(series.getValue().getCreatedBy()).isSameAs(user);

    ArgumentCaptor<BookingRequest> single = ArgumentCaptor.forClass(BookingRequest.class);
    verify(bookingService, times(2))
        .saveBooking(single.capture(), eq(floorFee), eq(user), eq(user), eq(series.getValue()));
    // Saturday 6 March is before the clocks change, 27 March is the last Saturday before it, so
    // 10:00 stays 10:00.
    assertThat(single.getAllValues().get(0).dateFrom())
        .isEqualTo(OffsetDateTime.of(2027, 3, 6, 10, 0, 0, 0, ZoneOffset.UTC));
  }

  @Test
  void create_keepsLocalTimeAcrossTheClockChange() {
    givenFloorFee();
    givenSaveReturnsABooking();
    givenEverythingFree();

    service.create(
        request(
            ClassType.PRACTICE,
            Frequency.WEEKLY,
            LocalDate.of(2027, Month.MARCH, 13),
            LocalDate.of(2027, Month.APRIL, 3),
            null),
        user);

    ArgumentCaptor<BookingRequest> single = ArgumentCaptor.forClass(BookingRequest.class);
    verify(bookingService, times(4)).saveBooking(single.capture(), any(), any(), any(), any());
    assertThat(single.getAllValues())
        .extracting(r -> r.dateFrom().toLocalTime())
        .containsOnly(LocalTime.of(10, 0));
    assertThat(single.getAllValues().get(3).dateFrom().getOffset())
        .isEqualTo(ZoneOffset.ofHours(1));
  }

  @Test
  void create_neverBooksExcludedDatesAndTreatsDuplicatesAsOne() {
    givenFloorFee();
    givenSaveReturnsABooking();
    givenEverythingFree();
    LocalDate second = SAT_6_MAR.plusWeeks(1);

    RecurringBookingResponse response =
        service.create(
            request(
                ClassType.PRACTICE,
                Frequency.WEEKLY,
                SAT_6_MAR,
                SAT_6_MAR.plusWeeks(2),
                List.of(second, second)),
            user);

    assertThat(response.booked()).hasSize(2);
    assertThat(response.excluded()).containsExactly(second);
    assertThat(response.series().excludedDates()).containsExactly(second);
  }

  @Test
  void create_acceptsNullExcludedDates() {
    givenFloorFee();
    givenSaveReturnsABooking();
    givenEverythingFree();

    RecurringBookingResponse response = service.create(weekly(2), user);

    assertThat(response.excluded()).isEmpty();
  }

  @Test
  void create_whenNothingCanBeBooked_throwsSoEverythingRollsBack() {
    givenFloorFee();
    when(recurringBookingRepository.save(any(RecurringBooking.class)))
        .thenAnswer(i -> i.getArgument(0));
    when(bookingValidator.validateTimes(any())).thenReturn(Optional.empty());
    when(bookingValidator.validate(any()))
        .thenReturn(
            Optional.of(
                new ValidationFailure(
                    "Booking timeslot is unavailable.", ErrorCode.BOOKING_CONFLICT)));

    RecurringBookingRequest request = weekly(2);

    assertThatThrownBy(() -> service.create(request, user))
        .isInstanceOf(RequestException.class)
        .hasMessage("None of the dates can be booked.");
  }

  @Test
  void create_whenEveryDateIsExcluded_throws() {
    givenFloorFee();
    when(bookingValidator.validateTimes(any())).thenReturn(Optional.empty());
    when(recurringBookingRepository.save(any(RecurringBooking.class)))
        .thenAnswer(i -> i.getArgument(0));

    RecurringBookingRequest request =
        request(
            ClassType.PRACTICE,
            Frequency.WEEKLY,
            SAT_6_MAR,
            SAT_6_MAR.plusWeeks(1),
            List.of(SAT_6_MAR, SAT_6_MAR.plusWeeks(1)));

    assertThatThrownBy(() -> service.create(request, user)).isInstanceOf(RequestException.class);
  }

  @Test
  void create_takesTheUserLockThenTheRoomLockThenChecksTheActiveLimitInsideThem() {
    givenFloorFee();
    givenSaveReturnsABooking();
    givenEverythingFree();

    service.create(weekly(2), user);

    InOrder order = inOrder(advisoryLockRepository, recurringBookingRepository);
    order.verify(advisoryLockRepository).acquireUserLock(1L);
    order.verify(advisoryLockRepository).acquireRoomLock(Room.ASTAIRE);
    order.verify(recurringBookingRepository).countActiveByBookedForId(eq(1L), any());
    order.verify(recurringBookingRepository).save(any(RecurringBooking.class));
  }

  @Test
  void create_rejectsAFourthActiveRecurringBooking() {
    givenFloorFee();
    givenEverythingFree();
    when(recurringBookingRepository.countActiveByBookedForId(eq(1L), any())).thenReturn(3L);

    RecurringBookingRequest request = weekly(2);

    assertThatThrownBy(() -> service.create(request, user))
        .isInstanceOf(RequestException.class)
        .hasMessage("You already have 3 recurring bookings. Cancel one to make another.")
        .extracting(e -> ((RequestException) e).getError())
        .isEqualTo(ErrorCode.INVALID_RECURRING_BOOKING_REQUEST);
    verify(recurringBookingRepository, never()).save(any(RecurringBooking.class));
  }

  @Test
  void create_appliesTheActiveLimitToAdminsBookingForThemselves() {
    givenFloorFee();
    givenEverythingFree();
    when(recurringBookingRepository.countActiveByBookedForId(eq(99L), any())).thenReturn(3L);

    RecurringBookingRequest request = weekly(2);

    assertThatThrownBy(() -> service.create(request, admin))
        .isInstanceOf(RequestException.class)
        .hasMessageContaining("You already have 3 recurring bookings");
  }

  @Test
  void create_readsTheLimitFromSettings() {
    settings.setRecurringMaxActive(1);
    givenFloorFee();
    givenEverythingFree();
    when(recurringBookingRepository.countActiveByBookedForId(eq(1L), any())).thenReturn(1L);

    RecurringBookingRequest request = weekly(2);

    assertThatThrownBy(() -> service.create(request, user))
        .hasMessage("You already have 1 recurring booking. Cancel one to make another.");
  }

  @Test
  void create_ofARecurringClosedIsForTheStudioAndNeverCounted() {
    when(bookingService.resolveFloorFee(eq(ClassType.UNAVAILABLE), eq(false), any(), any()))
        .thenReturn(null);
    givenSaveReturnsABooking();
    givenEverythingFree();

    service.create(
        request(ClassType.UNAVAILABLE, Frequency.WEEKLY, SAT_6_MAR, SAT_6_MAR.plusWeeks(2), null),
        admin);

    ArgumentCaptor<RecurringBooking> series = ArgumentCaptor.forClass(RecurringBooking.class);
    verify(recurringBookingRepository).save(series.capture());
    assertThat(series.getValue().getBookedFor()).isNull();
    assertThat(series.getValue().getCreatedBy()).isSameAs(admin);
    verify(recurringBookingRepository, never()).countActiveByBookedForId(anyLong(), any());
    verify(advisoryLockRepository, never()).acquireUserLock(anyLong());
    verify(bookingService, times(3))
        .saveBooking(any(), eq(null), eq(null), eq(admin), eq(series.getValue()));
  }

  @Test
  void create_passesOnTheFloorFeeErrors() {
    when(bookingService.resolveFloorFee(any(), eq(false), any(), any()))
        .thenThrow(
            new AuthorizationException(
                "Only admins can book the studio as Closed.", ErrorCode.INVALID_BOOKING_REQUEST));

    RecurringBookingRequest request =
        request(ClassType.UNAVAILABLE, Frequency.WEEKLY, SAT_6_MAR, SAT_6_MAR.plusWeeks(1), null);
    assertThatThrownBy(() -> service.create(request, user))
        .isInstanceOf(AuthorizationException.class);
    verifyNoInteractions(advisoryLockRepository);
  }

  // --- rules that are checked before any date ---

  private void assertRejectedBeforeAnyDate(RecurringBookingRequest request, String message) {
    givenFloorFee();
    assertThatThrownBy(() -> service.create(request, user))
        .isInstanceOf(RequestException.class)
        .hasMessage(message);
    assertThatThrownBy(() -> service.preview(request, user))
        .isInstanceOf(RequestException.class)
        .hasMessage(message);
    verify(bookingValidator, never()).validate(any());
    verifyNoInteractions(advisoryLockRepository);
  }

  @Test
  void rejectsAStartDateInThePast() {
    assertRejectedBeforeAnyDate(
        request(
            ClassType.PRACTICE,
            Frequency.WEEKLY,
            LocalDate.of(2027, Month.FEBRUARY, 27),
            LocalDate.of(2027, Month.MARCH, 13),
            null),
        "The start date can't be in the past.");
  }

  @Test
  void rejectsAnEndDateThatIsNotAfterTheStartDate() {
    assertRejectedBeforeAnyDate(
        request(ClassType.PRACTICE, Frequency.WEEKLY, SAT_6_MAR, SAT_6_MAR, null),
        "The end date must be after the start date.");
  }

  @Test
  void rejectsASixthDate_weekly_andNamesTheLastAllowedOne() {
    assertRejectedBeforeAnyDate(
        weekly(6), "A recurring booking can have up to 5 dates. The last one can be Sat 3 Apr.");
  }

  @Test
  void allowsFiveDates_weekly() {
    givenFloorFee();
    givenSaveReturnsABooking();
    givenEverythingFree();

    assertThat(service.create(weekly(5), user).booked()).hasSize(5);
  }

  @Test
  void rejectsASixthDate_daily() {
    assertRejectedBeforeAnyDate(
        request(ClassType.PRACTICE, Frequency.DAILY, SAT_6_MAR, SAT_6_MAR.plusDays(5), null),
        "A recurring booking can have up to 5 dates. The last one can be Wed 10 Mar.");
  }

  @Test
  void rejectsASixthDateForAnAdminToo() {
    givenFloorFee();

    RecurringBookingRequest sixWeeks = weekly(6);
    assertThatThrownBy(() -> service.create(sixWeeks, admin))
        .isInstanceOf(RequestException.class)
        .hasMessageContaining("up to 5 dates");
  }

  @Test
  void aRecurringClosedCanHaveMoreDatesThanTheLimit_upToAYear() {
    when(bookingService.resolveFloorFee(any(), eq(false), any(), any())).thenReturn(null);
    givenSaveReturnsABooking();
    givenEverythingFree();

    RecurringBookingRequest aYear = closedDailyUntil(LocalDate.of(2028, Month.MARCH, 6));

    assertThat(service.preview(aYear, admin).bookableCount()).isEqualTo(367);
    assertThat(service.create(aYear, admin).booked()).hasSize(367);
  }

  @Test
  void rejectsARecurringClosedLongerThanAYear() {
    when(bookingService.resolveFloorFee(any(), eq(false), any(), any())).thenReturn(null);

    RecurringBookingRequest aDayTooLong = closedDailyUntil(LocalDate.of(2028, Month.MARCH, 7));
    assertThatThrownBy(() -> service.create(aDayTooLong, admin))
        .isInstanceOf(RequestException.class)
        .hasMessage("Closed can repeat for up to a year. The last date can be Mon 6 Mar 2028.");
    verify(bookingValidator, never()).validate(any());
  }

  private RecurringBookingRequest closedDailyUntil(LocalDate end) {
    return request(ClassType.UNAVAILABLE, Frequency.DAILY, SAT_6_MAR, end, null);
  }

  @Test
  void closedDaysDontCountTowardsTheLimit() {
    service = serviceWith(schedule(false));
    givenFloorFee();
    givenSaveReturnsABooking();
    givenEverythingFree();

    // Saturday to Thursday is six days but only five are open.
    RecurringBookingResponse response =
        service.create(
            request(
                ClassType.PRACTICE,
                Frequency.DAILY,
                SAT_6_MAR,
                LocalDate.of(2027, Month.MARCH, 11),
                null),
            user);

    assertThat(response.booked()).hasSize(5);
  }

  @Test
  void rejectsADailySeriesMadeOnlyOfClosedDays() {
    ScheduleProperties onlySundays = new ScheduleProperties();
    onlySundays.setSunday(hours("11:00", "17:00"));
    service = serviceWith(onlySundays);
    LocalDate monday = LocalDate.of(2027, Month.MARCH, 8);

    assertRejectedBeforeAnyDate(
        request(ClassType.PRACTICE, Frequency.DAILY, monday, monday.plusDays(4), null),
        "None of the dates can be booked because the studio is closed on all of them.");
  }

  @Test
  void rejectsExcludedDatesThatAreNotInTheSeries() {
    assertRejectedBeforeAnyDate(
        request(
            ClassType.PRACTICE,
            Frequency.WEEKLY,
            SAT_6_MAR,
            SAT_6_MAR.plusWeeks(2),
            List.of(SAT_6_MAR.plusDays(1))),
        "Sun 7 Mar is not one of the dates in this recurring booking.");
  }

  @Test
  void rejectsExcludedDatesThatAreClosedDays() {
    service = serviceWith(schedule(false));

    assertRejectedBeforeAnyDate(
        request(
            ClassType.PRACTICE,
            Frequency.DAILY,
            SAT_6_MAR,
            SAT_6_MAR.plusDays(3),
            List.of(LocalDate.of(2027, Month.MARCH, 7))),
        "Sun 7 Mar is not one of the dates in this recurring booking.");
  }

  @Test
  void rejectsTimesThatBreakTheSingleBookingRules() {
    givenFloorFee();
    when(bookingValidator.validateTimes(any()))
        .thenReturn(
            Optional.of(
                new ValidationFailure(
                    "Booking time is not within opening hours.", ErrorCode.BOOKING_TIME_INVALID)));

    RecurringBookingRequest request = weekly(2);

    assertThatThrownBy(() -> service.create(request, user))
        .isInstanceOf(RequestException.class)
        .hasMessage("Booking time is not within opening hours.");
    verify(bookingValidator, never()).validate(any());
  }

  @Test
  void checksTheTimesOnceUsingTheFirstDate() {
    givenFloorFee();
    givenSaveReturnsABooking();
    givenEverythingFree();

    service.create(weekly(3), user);

    ArgumentCaptor<BookingRequest> checked = ArgumentCaptor.forClass(BookingRequest.class);
    verify(bookingValidator).validateTimes(checked.capture());
    assertThat(checked.getValue().dateFrom().toLocalDate()).isEqualTo(SAT_6_MAR);
  }

  @Test
  void rejectsAFirstDateThatHasAlreadyStarted() {
    LocalDate today = LocalDate.of(2027, Month.MARCH, 1);
    // It is 08:00 on the 1st, and this starts at 07:00.
    RecurringBookingRequest request =
        new RecurringBookingRequest(
            "Practice",
            Room.ASTAIRE,
            ClassType.PRACTICE,
            false,
            Frequency.WEEKLY,
            today,
            today.plusWeeks(1),
            LocalTime.of(7, 0),
            LocalTime.of(8, 0),
            null);
    givenFloorFee();
    when(bookingValidator.validateTimes(any())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.create(request, user))
        .isInstanceOf(RequestException.class)
        .hasMessage("The first date has already started.");
  }

  // --- limits ---

  @Test
  void getLimits_returnsTheSettingsAndTheUsersActiveCount() {
    when(recurringBookingRepository.countActiveByBookedForId(eq(1L), any())).thenReturn(2L);

    RecurringLimits limits = service.getLimits(user);

    assertThat(limits).isEqualTo(new RecurringLimits(5, 3, 2));
  }
}
