package com.acs.bookingsystem.booking.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.acs.bookingsystem.BaseIntegrationTest;
import com.acs.bookingsystem.booking.entity.Booking;
import com.acs.bookingsystem.booking.entity.BookingStatus;
import com.acs.bookingsystem.booking.enums.BookingStatusType;
import com.acs.bookingsystem.booking.enums.Room;
import com.acs.bookingsystem.booking.repository.BookingRepository;
import com.acs.bookingsystem.booking.repository.BookingStatusRepository;
import com.acs.bookingsystem.danceclass.entity.DanceClass;
import com.acs.bookingsystem.danceclass.enums.ClassType;
import com.acs.bookingsystem.danceclass.repository.DanceClassRepository;
import com.acs.bookingsystem.security.util.JwtUtil;
import com.acs.bookingsystem.user.entity.User;
import com.acs.bookingsystem.user.enums.Role;
import com.acs.bookingsystem.user.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs the late-cancellation rule through the real endpoints, the real clock and the settings row,
 * so it checks what the UI will actually receive.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LateCancellationIT extends BaseIntegrationTest {

  @Autowired private TestRestTemplate restTemplate;
  @Autowired private UserRepository userRepository;
  @Autowired private JwtUtil jwtUtil;
  @Autowired private BookingRepository bookingRepository;
  @Autowired private BookingStatusRepository bookingStatusRepository;
  @Autowired private DanceClassRepository danceClassRepository;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private TransactionTemplate transactionTemplate;

  @BeforeEach
  @AfterEach
  void restoreDefaultWindow() {
    setWindowHours(24);
  }

  // Hikari runs with auto-commit off, so a bare JdbcTemplate write would never be committed.
  private void setWindowHours(int hours) {
    transactionTemplate.executeWithoutResult(
        status ->
            jdbc.update(
                "UPDATE studio_settings SET cancellation_window_hours = ? WHERE id = 1", hours));
  }

  private User saveUser(Role role) {
    return userRepository.save(
        User.builder()
            .uid(UUID.randomUUID())
            .email(UUID.randomUUID() + "@test.com")
            .role(role)
            .firstName("Ginger")
            .lastName("Rogers")
            .locked(false)
            .enabled(true)
            .build());
  }

  /** Whole minutes, so the value survives the round trip through Postgres unchanged. */
  private static OffsetDateTime inFromNow(Duration duration) {
    return OffsetDateTime.now(ZoneOffset.UTC).plus(duration).truncatedTo(ChronoUnit.MINUTES);
  }

  private Booking saveBooking(User bookedFor, User createdBy, OffsetDateTime from) {
    DanceClass danceClass =
        danceClassRepository.save(
            new DanceClass(null, ClassType.PRIVATE, false, BigDecimal.TEN, Role.ROLE_USER));
    Booking booking =
        bookingRepository.save(
            Booking.builder()
                .bookingType(bookedFor == null ? ClassType.UNAVAILABLE : ClassType.PRIVATE)
                .bookedFor(bookedFor)
                .createdBy(createdBy)
                .room(Room.FOSSE)
                .danceClass(bookedFor == null ? null : danceClass)
                .shareable(false)
                .bookedFrom(from)
                .bookedTo(from.plusHours(1))
                .totalPrice(bookedFor == null ? BigDecimal.ZERO : BigDecimal.TEN)
                .build());
    bookingStatusRepository.save(
        BookingStatus.builder()
            .booking(booking)
            .status(BookingStatusType.BOOKED)
            .createdBy(createdBy)
            .build());
    return booking;
  }

  private ResponseEntity<String> exchange(String url, HttpMethod method, User as) {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(jwtUtil.generateToken(as));
    return restTemplate.exchange(url, method, new HttpEntity<>(headers), String.class);
  }

  private JsonNode json(ResponseEntity<String> response) throws Exception {
    return objectMapper.readTree(response.getBody());
  }

  private int cancelledRows(Booking booking) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM booking_status WHERE booking_id = ? AND status = 'CANCELLED'",
        Integer.class,
        booking.getId());
  }

  private Instant cancelledAt(Booking booking) {
    return jdbc.queryForObject(
            "SELECT created_on FROM booking_status WHERE booking_id = ? AND status = 'CANCELLED'",
            java.sql.Timestamp.class,
            booking.getId())
        .toInstant();
  }

  // --- charged ---

  @Test
  void givenUserCancelsInsideTheWindow_whenCancel_thenChargedAndCancellationIsRecorded()
      throws Exception {
    User ginger = saveUser(Role.ROLE_USER);
    Booking booking = saveBooking(ginger, ginger, inFromNow(Duration.ofHours(2)));
    Instant before = Instant.now();

    ResponseEntity<String> response =
        exchange("/api/v1/bookings/" + booking.getUid(), HttpMethod.DELETE, ginger);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(json(response).get("charged").asBoolean()).isTrue();
    assertThat(cancelledRows(booking)).isEqualTo(1);
    assertThat(cancelledAt(booking)).isBetween(before.minusSeconds(1), Instant.now());
  }

  @Test
  void givenUserCancelsBeforeTheWindow_whenCancel_thenNotCharged() throws Exception {
    User ginger = saveUser(Role.ROLE_USER);
    Booking booking = saveBooking(ginger, ginger, inFromNow(Duration.ofDays(3)));

    ResponseEntity<String> response =
        exchange("/api/v1/bookings/" + booking.getUid(), HttpMethod.DELETE, ginger);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(json(response).get("charged").asBoolean()).isFalse();
  }

  @Test
  void givenAWindowOfZero_whenUserCancelsAnHourBefore_thenNotCharged() throws Exception {
    setWindowHours(0);
    User ginger = saveUser(Role.ROLE_USER);
    Booking booking = saveBooking(ginger, ginger, inFromNow(Duration.ofHours(1)));

    ResponseEntity<String> response =
        exchange("/api/v1/bookings/" + booking.getUid(), HttpMethod.DELETE, ginger);

    assertThat(json(response).get("charged").asBoolean()).isFalse();
  }

  @Test
  void givenAdminCancelsAPersonsBookingInsideTheWindow_whenCancel_thenCharged() throws Exception {
    User ginger = saveUser(Role.ROLE_USER);
    User admin = saveUser(Role.ROLE_ADMIN);
    Booking booking = saveBooking(ginger, ginger, inFromNow(Duration.ofHours(2)));

    ResponseEntity<String> response =
        exchange("/api/v1/admin/bookings/" + booking.getUid(), HttpMethod.DELETE, admin);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(json(response).get("charged").asBoolean()).isTrue();
  }

  @Test
  void givenStudioBookingInsideTheWindow_whenAdminCancels_thenNotCharged() throws Exception {
    User admin = saveUser(Role.ROLE_ADMIN);
    Booking closed = saveBooking(null, admin, inFromNow(Duration.ofHours(2)));

    ResponseEntity<String> response =
        exchange("/api/v1/admin/bookings/" + closed.getUid(), HttpMethod.DELETE, admin);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(json(response).get("charged").asBoolean()).isFalse();
  }

  // --- cancelling twice ---

  @Test
  void givenAlreadyCancelled_whenUserCancelsAgain_thenReturns400AndKeepsTheFirstCancellation()
      throws Exception {
    User ginger = saveUser(Role.ROLE_USER);
    Booking booking = saveBooking(ginger, ginger, inFromNow(Duration.ofDays(3)));
    exchange("/api/v1/bookings/" + booking.getUid(), HttpMethod.DELETE, ginger);
    Instant firstCancellation = cancelledAt(booking);

    ResponseEntity<String> again =
        exchange("/api/v1/bookings/" + booking.getUid(), HttpMethod.DELETE, ginger);

    assertThat(again.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(json(again).get("message").asText()).isEqualTo("This booking is already cancelled.");
    assertThat(cancelledRows(booking)).isEqualTo(1);
    assertThat(cancelledAt(booking)).isEqualTo(firstCancellation);
  }

  @Test
  void givenAlreadyCancelled_whenAdminCancelsAgain_thenReturns400() {
    User ginger = saveUser(Role.ROLE_USER);
    User admin = saveUser(Role.ROLE_ADMIN);
    Booking booking = saveBooking(ginger, ginger, inFromNow(Duration.ofDays(3)));
    exchange("/api/v1/bookings/" + booking.getUid(), HttpMethod.DELETE, ginger);

    ResponseEntity<String> again =
        exchange("/api/v1/admin/bookings/" + booking.getUid(), HttpMethod.DELETE, admin);

    assertThat(again.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(cancelledRows(booking)).isEqualTo(1);
  }

  @Test
  void givenTwoCancelsAtTheSameTime_whenBothRun_thenOneSucceedsAndOnlyOneCancellationIsStored()
      throws Exception {
    User ginger = saveUser(Role.ROLE_USER);
    User admin = saveUser(Role.ROLE_ADMIN);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      // Repeated because a race that slips through only shows up some of the time.
      for (int attempt = 0; attempt < 5; attempt++) {
        Booking booking = saveBooking(ginger, ginger, inFromNow(Duration.ofDays(3)));
        CountDownLatch start = new CountDownLatch(1);
        Future<ResponseEntity<String>> byUser =
            pool.submit(
                () -> {
                  start.await();
                  return exchange(
                      "/api/v1/bookings/" + booking.getUid(), HttpMethod.DELETE, ginger);
                });
        Future<ResponseEntity<String>> byAdmin =
            pool.submit(
                () -> {
                  start.await();
                  return exchange(
                      "/api/v1/admin/bookings/" + booking.getUid(), HttpMethod.DELETE, admin);
                });
        start.countDown();

        List<HttpStatusCode> statuses =
            List.of(
                byUser.get(10, TimeUnit.SECONDS).getStatusCode(),
                byAdmin.get(10, TimeUnit.SECONDS).getStatusCode());

        assertThat(statuses).containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.BAD_REQUEST);
        assertThat(cancelledRows(booking)).isEqualTo(1);
      }
    } finally {
      pool.shutdownNow();
    }
  }

  // --- cancelFreeUntil ---

  @Test
  void givenBookingForAPerson_whenGetOwnBooking_thenCancelFreeUntilIsOneWindowBeforeTheStart()
      throws Exception {
    User ginger = saveUser(Role.ROLE_USER);
    OffsetDateTime from = inFromNow(Duration.ofDays(5));
    Booking booking = saveBooking(ginger, ginger, from);

    JsonNode detail =
        json(exchange("/api/v1/bookings/" + booking.getUid(), HttpMethod.GET, ginger));

    assertThat(OffsetDateTime.parse(detail.get("cancelFreeUntil").asText()).toInstant())
        .isEqualTo(from.minusHours(24).toInstant());
  }

  @Test
  void givenTheWindowChanges_whenGetOwnBooking_thenCancelFreeUntilFollowsTheNewWindow()
      throws Exception {
    User ginger = saveUser(Role.ROLE_USER);
    OffsetDateTime from = inFromNow(Duration.ofDays(5));
    Booking booking = saveBooking(ginger, ginger, from);

    setWindowHours(48);
    JsonNode detail =
        json(exchange("/api/v1/bookings/" + booking.getUid(), HttpMethod.GET, ginger));

    assertThat(OffsetDateTime.parse(detail.get("cancelFreeUntil").asText()).toInstant())
        .isEqualTo(from.minusHours(48).toInstant());
  }

  @Test
  void givenSeveralBookings_whenGetMyBookings_thenEachHasItsOwnCancelFreeUntil() throws Exception {
    User ginger = saveUser(Role.ROLE_USER);
    OffsetDateTime first = inFromNow(Duration.ofDays(5));
    OffsetDateTime second = inFromNow(Duration.ofDays(6));
    saveBooking(ginger, ginger, first);
    saveBooking(ginger, ginger, second);

    JsonNode page =
        json(
            exchange(
                "/api/v1/bookings?dateFrom=" + first.minusMinutes(1) + "&order=ASC",
                HttpMethod.GET,
                ginger));

    assertThat(page.get("content")).hasSize(2);
    assertThat(
            OffsetDateTime.parse(page.get("content").get(0).get("cancelFreeUntil").asText())
                .toInstant())
        .isEqualTo(first.minusHours(24).toInstant());
    assertThat(
            OffsetDateTime.parse(page.get("content").get(1).get("cancelFreeUntil").asText())
                .toInstant())
        .isEqualTo(second.minusHours(24).toInstant());
  }

  @Test
  void givenStudioBooking_whenAdminGetsIt_thenCancelFreeUntilIsNull() throws Exception {
    User admin = saveUser(Role.ROLE_ADMIN);
    Booking closed = saveBooking(null, admin, inFromNow(Duration.ofDays(5)));

    JsonNode detail =
        json(exchange("/api/v1/admin/bookings/" + closed.getUid(), HttpMethod.GET, admin));

    assertThat(detail.get("cancelFreeUntil").isNull()).isTrue();
  }
}
