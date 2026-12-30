package com.acs.bookingsystem.booking.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.acs.bookingsystem.BaseIntegrationTest;
import com.acs.bookingsystem.booking.enums.Room;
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
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Month;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The scenarios in {@code features/recurring-bookings.feature} that {@link RecurringBookingIT}
 * doesn't already run. Each test's display name is its scenario's name.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RecurringBookingScenariosIT extends BaseIntegrationTest {

  private static final String BASE = "/api/v1/recurring-bookings";
  private static final ZoneId LONDON = ZoneId.of("Europe/London");
  private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);

  @Autowired private TestRestTemplate restTemplate;
  @Autowired private UserRepository userRepository;
  @Autowired private DanceClassRepository danceClassRepository;
  @Autowired private JwtUtil jwtUtil;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private JdbcTemplate jdbc;

  // Each test uses its own year, after the years RecurringBookingIT uses, so rooms never overlap.
  // From 2053 on, leave ASTAIRE empty: the rule-breaking test checks that nothing was booked there.
  private static LocalDate firstSaturdayOf(int year) {
    return LocalDate.of(year, Month.JANUARY, 1)
        .with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY));
  }

  private User saveUser(Role role) {
    return userRepository.save(
        User.builder()
            .uid(UUID.randomUUID())
            .email(UUID.randomUUID() + "@test.com")
            .role(role)
            .locked(false)
            .enabled(true)
            .build());
  }

  private String token(Role role) {
    return jwtUtil.generateToken(saveUser(role));
  }

  // PRIVATE is the rate other ITs share; PRACTICE and OTHER belong to DanceClassRoleIT.
  private void ensureActivePrivateRate() {
    if (danceClassRepository
        .findByActiveIsTrueAndClassTypeAndRole(ClassType.PRIVATE, Role.ROLE_USER)
        .isEmpty()) {
      danceClassRepository.save(
          new DanceClass(null, ClassType.PRIVATE, true, BigDecimal.TEN, Role.ROLE_USER));
    }
  }

  private ResponseEntity<String> send(HttpMethod method, String path, String token, String body) {
    HttpHeaders headers = new HttpHeaders();
    if (token != null) {
      headers.setBearerAuth(token);
    }
    headers.setContentType(MediaType.APPLICATION_JSON);
    return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), String.class);
  }

  private static String body(
      String name,
      Room room,
      String type,
      boolean shareable,
      String frequency,
      LocalDate start,
      LocalDate end,
      String startTime,
      String endTime,
      String excluded) {
    return String.format(
        "{\"name\":\"%s\",\"room\":\"%s\",\"classType\":\"%s\",\"shareable\":%s,"
            + "\"frequency\":\"%s\",\"startDate\":\"%s\",\"endDate\":\"%s\","
            + "\"startTime\":\"%s\",\"endTime\":\"%s\",\"excludedDates\":%s}",
        name, room, type, shareable, frequency, start, end, startTime, endTime, excluded);
  }

  private static String weekly(Room room, LocalDate start, int weeks) {
    return body(
        "Weekly",
        room,
        "PRIVATE",
        false,
        "WEEKLY",
        start,
        start.plusWeeks(weeks - 1),
        "10:00",
        "11:00",
        "null");
  }

  private JsonNode json(ResponseEntity<String> response) throws Exception {
    return objectMapper.readTree(response.getBody());
  }

  private long seriesCountNamed(String name) {
    return jdbc.queryForObject(
        "SELECT COUNT(*) FROM recurring_booking WHERE name = ?", Long.class, name);
  }

  @Test
  @DisplayName("A TAKEN date says why it can't be booked")
  void takenDateSaysWhy() throws Exception {
    ensureActivePrivateRate();
    LocalDate first = firstSaturdayOf(2045);
    String closed =
        String.format(
            "{\"room\":\"ASTAIRE\",\"classType\":\"UNAVAILABLE\",\"isShareable\":false,"
                + "\"dateFrom\":\"%s\",\"dateTo\":\"%s\"}",
            first.atTime(9, 30).atZone(LONDON).toOffsetDateTime(),
            first.atTime(19, 30).atZone(LONDON).toOffsetDateTime());
    assertThat(
            send(HttpMethod.POST, "/api/v1/bookings", token(Role.ROLE_ADMIN), closed)
                .getStatusCode())
        .isEqualTo(HttpStatus.CREATED);

    JsonNode preview =
        json(
            send(
                HttpMethod.POST,
                BASE + "/preview",
                token(Role.ROLE_USER),
                weekly(Room.ASTAIRE, first, 3)));

    JsonNode taken = preview.get("dates").get(0);
    assertThat(taken.get("state").asText()).isEqualTo("TAKEN");
    assertThat(taken.get("code").asText()).isEqualTo("BOOKING_CONFLICT");
    assertThat(taken.get("message").asText()).isNotBlank();
    assertThat(taken.get("price").isNull()).isTrue();
    assertThat(preview.get("dates").findValuesAsText("state"))
        .containsExactly("TAKEN", "FREE", "FREE");
  }

  @Test
  @DisplayName("A daily series is priced per date")
  void dailySeriesIsPricedPerDate() throws Exception {
    ensureActivePrivateRate();
    LocalDate monday =
        LocalDate.of(2046, Month.FEBRUARY, 1).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
    String request =
        body(
            "Daily",
            Room.BUSSELL,
            "PRIVATE",
            false,
            "DAILY",
            monday,
            monday.plusDays(2),
            "12:00",
            "13:30",
            "null");
    String token = token(Role.ROLE_USER);

    JsonNode preview = json(send(HttpMethod.POST, BASE + "/preview", token, request));
    assertThat(preview.get("dates")).hasSize(3);
    for (JsonNode date : preview.get("dates")) {
      assertThat(date.get("state").asText()).isEqualTo("FREE");
      assertThat(date.get("price").decimalValue()).isEqualByComparingTo("15.00");
    }
    assertThat(preview.get("total").decimalValue()).isEqualByComparingTo("45.00");

    ResponseEntity<String> created = send(HttpMethod.POST, BASE, token, request);
    assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(
            jdbc.queryForList(
                "SELECT b.total_price FROM booking b JOIN recurring_booking rb"
                    + " ON rb.id = b.recurring_booking_id WHERE rb.uid = ?::uuid",
                BigDecimal.class,
                json(created).get("series").get("uid").asText()))
        .hasSize(3)
        .allSatisfy(price -> assertThat(price).isEqualByComparingTo("15.00"));
  }

  @Test
  @DisplayName("Preview already refuses a person at the active limit")
  void previewRefusesAPersonAtTheActiveLimit() throws Exception {
    ensureActivePrivateRate();
    String token = token(Role.ROLE_USER);
    LocalDate first = firstSaturdayOf(2047);
    for (int i = 0; i < 3; i++) {
      assertThat(
              send(HttpMethod.POST, BASE, token, weekly(Room.values()[i], first, 2))
                  .getStatusCode())
          .isEqualTo(HttpStatus.CREATED);
    }

    ResponseEntity<String> preview =
        send(HttpMethod.POST, BASE + "/preview", token, weekly(Room.FOSSE, first, 2));

    assertThat(preview.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(json(preview).get("message").asText())
        .isEqualTo("You already have 3 recurring bookings. Cancel one to make another.");
  }

  @Test
  @DisplayName("Excluded dates are stored once and never booked; each booking shows the name")
  void excludedDatesAreStoredOnceAndNeverBooked() throws Exception {
    ensureActivePrivateRate();
    LocalDate first = firstSaturdayOf(2048);
    LocalDate third = first.plusWeeks(2);
    String token = token(Role.ROLE_USER);
    String request =
        body(
            "  Tango practice  ",
            Room.ALEX_MOORE,
            "PRIVATE",
            false,
            "WEEKLY",
            first,
            first.plusWeeks(3),
            "10:00",
            "11:00",
            "[\"" + third + "\",\"" + third + "\"]");

    ResponseEntity<String> response = send(HttpMethod.POST, BASE, token, request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    JsonNode created = json(response);
    assertThat(created.get("series").get("name").asText()).isEqualTo("Tango practice");
    assertThat(created.get("excluded")).hasSize(1);
    assertThat(created.get("excluded").get(0).asText()).isEqualTo(third.toString());
    assertThat(created.get("series").get("excludedDates")).hasSize(1);
    assertThat(created.get("booked").findValuesAsText("date"))
        .containsExactly(
            first.toString(), first.plusWeeks(1).toString(), first.plusWeeks(3).toString());

    String uid = created.get("series").get("uid").asText();
    assertThat(
            jdbc.queryForObject(
                "SELECT name || '|' || array_to_string(excluded_dates, ',')"
                    + " FROM recurring_booking WHERE uid = ?::uuid",
                String.class,
                uid))
        .isEqualTo("Tango practice|" + third);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM booking WHERE room = 'ALEX_MOORE'"
                    + " AND (booked_from AT TIME ZONE 'Europe/London')::date = ?",
                Long.class,
                third))
        .isZero();

    JsonNode mine = json(send(HttpMethod.GET, "/api/v1/bookings?size=20", token, null));
    assertThat(mine.get("content")).hasSize(3);
    assertThat(mine.get("content").findValuesAsText("recurringBookingName"))
        .containsOnly("Tango practice");
    String bookingUid = created.get("booked").get(0).get("bookingUid").asText();
    assertThat(
            json(send(HttpMethod.GET, "/api/v1/bookings/" + bookingUid, token, null))
                .get("recurringBookingName")
                .asText())
        .isEqualTo("Tango practice");
  }

  @Test
  @DisplayName("The time stays the same across a clock change")
  void timeStaysTheSameAcrossTheClockChange() throws Exception {
    ensureActivePrivateRate();
    LocalDate clocksGoForward =
        LocalDate.of(2049, Month.MARCH, 31).with(TemporalAdjusters.lastInMonth(DayOfWeek.SUNDAY));
    LocalDate saturdayBefore = clocksGoForward.minusDays(1);

    ResponseEntity<String> response =
        send(
            HttpMethod.POST,
            BASE,
            token(Role.ROLE_USER),
            weekly(Room.FOSSE, saturdayBefore.minusWeeks(1), 3));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    List<String> utcStarts =
        jdbc.queryForList(
            "SELECT to_char(b.booked_from AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI')"
                + " FROM booking b JOIN recurring_booking rb ON rb.id = b.recurring_booking_id"
                + " WHERE rb.uid = ?::uuid ORDER BY b.booked_from",
            String.class,
            json(response).get("series").get("uid").asText());
    assertThat(utcStarts)
        .containsExactly(
            saturdayBefore.minusWeeks(1) + " 10:00",
            saturdayBefore + " 10:00",
            saturdayBefore.plusWeeks(1) + " 09:00");
  }

  @Test
  @DisplayName("Two people booking the same room and dates at once never double book")
  void twoPeopleAtOnceNeverDoubleBook() throws Exception {
    ensureActivePrivateRate();
    LocalDate first = firstSaturdayOf(2050);
    String request = weekly(Room.BUSSELL, first, 3);
    List<String> tokens = List.of(token(Role.ROLE_USER), token(Role.ROLE_USER));

    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    List<HttpStatus> statuses;
    try {
      List<Future<HttpStatus>> futures =
          tokens.stream()
              .map(
                  token ->
                      pool.submit(
                          () -> {
                            go.await();
                            return HttpStatus.valueOf(
                                send(HttpMethod.POST, BASE, token, request)
                                    .getStatusCode()
                                    .value());
                          }))
              .toList();
      go.countDown();
      statuses = List.of(futures.get(0).get(), futures.get(1).get());
    } finally {
      pool.shutdownNow();
    }

    assertThat(statuses).containsExactlyInAnyOrder(HttpStatus.CREATED, HttpStatus.BAD_REQUEST);
    assertThat(
            jdbc.queryForList(
                "SELECT COUNT(*) FROM booking WHERE room = 'BUSSELL'"
                    + " AND booked_from >= ? AND booked_from < ?"
                    + " GROUP BY (booked_from AT TIME ZONE 'Europe/London')::date",
                Long.class,
                first.atStartOfDay().atOffset(ZoneOffset.UTC),
                first.plusWeeks(3).atStartOfDay().atOffset(ZoneOffset.UTC)))
        .containsExactly(1L, 1L, 1L);
  }

  @Test
  @DisplayName("An admin's own room hire counts like anyone's")
  void adminsOwnRoomHireCountsLikeAnyones() throws Exception {
    ensureActivePrivateRate();
    User admin = saveUser(Role.ROLE_ADMIN);
    String token = jwtUtil.generateToken(admin);

    ResponseEntity<String> response =
        send(HttpMethod.POST, BASE, token, weekly(Room.ASTAIRE, firstSaturdayOf(2051), 2));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(json(response).get("series").get("forStudio").asBoolean()).isFalse();
    assertThat(
            jdbc.queryForList(
                "SELECT total_price FROM booking WHERE booked_for_id = ?",
                BigDecimal.class,
                admin.getId()))
        .hasSize(2)
        .allSatisfy(price -> assertThat(price).isEqualByComparingTo("10.00"));
    assertThat(json(send(HttpMethod.GET, BASE + "/limits", token, null)).get("activeCount").asInt())
        .isEqualTo(1);
  }

  @Test
  @DisplayName("A series still counts while any date is left")
  void aSeriesStillCountsWhileAnyDateIsLeft() throws Exception {
    ensureActivePrivateRate();
    String token = token(Role.ROLE_USER);
    JsonNode created =
        json(send(HttpMethod.POST, BASE, token, weekly(Room.FOSSE, firstSaturdayOf(2052), 2)));

    send(
        HttpMethod.DELETE,
        "/api/v1/bookings/" + created.get("booked").get(0).get("bookingUid").asText(),
        token,
        null);

    assertThat(json(send(HttpMethod.GET, BASE + "/limits", token, null)).get("activeCount").asInt())
        .isEqualTo(1);
  }

  private static String single(
      Room room, LocalDate date, String startTime, String endTime, boolean shareable) {
    return String.format(
        "{\"room\":\"%s\",\"classType\":\"PRIVATE\",\"isShareable\":%s,"
            + "\"dateFrom\":\"%s\",\"dateTo\":\"%s\"}",
        room,
        shareable,
        date.atTime(LocalTime.parse(startTime)).atZone(LONDON).toOffsetDateTime(),
        date.atTime(LocalTime.parse(endTime)).atZone(LONDON).toOffsetDateTime());
  }

  private HttpStatusCode bookSingle(String token, String body) {
    return send(HttpMethod.POST, "/api/v1/bookings", token, body).getStatusCode();
  }

  @Test
  @DisplayName("Cancelling one date frees only that date")
  void cancellingOneDateFreesOnlyThatDate() throws Exception {
    ensureActivePrivateRate();
    LocalDate first = firstSaturdayOf(2055);
    String owner = token(Role.ROLE_USER);
    String other = token(Role.ROLE_USER);
    JsonNode created = json(send(HttpMethod.POST, BASE, owner, weekly(Room.ALEX_MOORE, first, 2)));
    String firstBooking =
        "/api/v1/bookings/" + created.get("booked").get(0).get("bookingUid").asText();

    assertThat(send(HttpMethod.DELETE, firstBooking, other, null).getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(send(HttpMethod.DELETE, firstBooking, owner, null).getStatusCode())
        .isEqualTo(HttpStatus.OK);

    assertThat(bookSingle(other, single(Room.ALEX_MOORE, first, "10:00", "11:00", false)))
        .isEqualTo(HttpStatus.CREATED);
    assertThat(
            bookSingle(other, single(Room.ALEX_MOORE, first.plusWeeks(1), "10:00", "11:00", false)))
        .isEqualTo(HttpStatus.BAD_REQUEST);
  }

  @Test
  @DisplayName("A shared series skips a date that is already full")
  void sharedSeriesSkipsAFullDate() throws Exception {
    ensureActivePrivateRate();
    LocalDate first = firstSaturdayOf(2057);
    LocalDate full = first.plusWeeks(1);
    for (int i = 0; i < 3; i++) {
      assertThat(
              bookSingle(token(Role.ROLE_USER), single(Room.BUSSELL, full, "10:00", "11:00", true)))
          .isEqualTo(HttpStatus.CREATED);
    }
    String request =
        body(
            "Shared",
            Room.BUSSELL,
            "PRIVATE",
            true,
            "WEEKLY",
            first,
            first.plusWeeks(2),
            "10:00",
            "11:00",
            "null");

    ResponseEntity<String> response = send(HttpMethod.POST, BASE, token(Role.ROLE_USER), request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    JsonNode created = json(response);
    assertThat(created.get("booked").findValuesAsText("date"))
        .containsExactly(first.toString(), first.plusWeeks(2).toString());
    assertThat(created.get("skipped")).hasSize(1);
    assertThat(created.get("skipped").get(0).get("date").asText()).isEqualTo(full.toString());
    assertThat(created.get("skipped").get(0).get("code").asText())
        .isEqualTo("BOOKING_SHAREABLE_LIMIT");
  }

  @Test
  @DisplayName("A series can start on 29 February")
  void seriesCanStartOn29February() throws Exception {
    ensureActivePrivateRate();
    LocalDate leapDay = LocalDate.of(2056, Month.FEBRUARY, 29);

    JsonNode created =
        json(
            send(
                HttpMethod.POST, BASE, token(Role.ROLE_USER), weekly(Room.ALEX_MOORE, leapDay, 2)));

    assertThat(created.get("booked").findValuesAsText("date"))
        .containsExactly("2056-02-29", "2056-03-07");
  }

  @Test
  @DisplayName("Summer opening hours are the studio's local time")
  void summerOpeningHoursAreTheStudiosLocalTime() {
    ensureActivePrivateRate();
    LocalDate monday =
        LocalDate.of(2058, Month.JUNE, 1).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
    String token = token(Role.ROLE_USER);

    assertThat(bookSingle(token, single(Room.ALEX_MOORE, monday, "09:00", "10:00", false)))
        .isEqualTo(HttpStatus.CREATED);
    assertThat(bookSingle(token, single(Room.ALEX_MOORE, monday, "19:00", "20:00", false)))
        .isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(createSummerSeries(token, monday, "09:00", "10:00")).isEqualTo(HttpStatus.CREATED);
    assertThat(createSummerSeries(token, monday, "19:00", "20:00"))
        .isEqualTo(HttpStatus.BAD_REQUEST);
  }

  private HttpStatusCode createSummerSeries(
      String token, LocalDate start, String startTime, String endTime) {
    String request =
        body(
            "Summer",
            Room.FOSSE,
            "PRIVATE",
            false,
            "WEEKLY",
            start,
            start.plusWeeks(1),
            startTime,
            endTime,
            "null");
    return send(HttpMethod.POST, BASE, token, request).getStatusCode();
  }

  @Test
  @DisplayName("A recurring Closed isn't held to the 5 dates")
  void recurringClosedIsNotHeldToTheDateLimit() throws Exception {
    LocalDate first = firstSaturdayOf(2059);
    String request =
        body(
            "Two weeks off",
            Room.ALEX_MOORE,
            "UNAVAILABLE",
            false,
            "DAILY",
            first,
            first.plusDays(13),
            "11:00",
            "17:00",
            "null");

    ResponseEntity<String> response = send(HttpMethod.POST, BASE, token(Role.ROLE_ADMIN), request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(json(response).get("booked")).hasSize(14);
  }

  static Stream<Arguments> ruleBreakingRequests() {
    LocalDate first = firstSaturdayOf(2053);
    LocalDate monday = first.plusDays(2);
    LocalDate pastSaturday =
        LocalDate.now(LONDON)
            .minusDays(7)
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.SATURDAY));
    String bad = "Rule breaker";
    return Stream.of(
        Arguments.of(
            "the start date is in the past",
            Role.ROLE_USER,
            body(
                bad,
                Room.ASTAIRE,
                "PRIVATE",
                false,
                "WEEKLY",
                pastSaturday,
                pastSaturday.plusWeeks(2),
                "10:00",
                "11:00",
                "null"),
            400,
            "INVALID_RECURRING_BOOKING_REQUEST",
            "The start date can't be in the past."),
        Arguments.of(
            "the end date is the start date",
            Role.ROLE_USER,
            body(
                bad,
                Room.ASTAIRE,
                "PRIVATE",
                false,
                "WEEKLY",
                first,
                first,
                "10:00",
                "11:00",
                "null"),
            400,
            "INVALID_RECURRING_BOOKING_REQUEST",
            "The end date must be after the start date."),
        Arguments.of(
            "there are 6 weekly dates",
            Role.ROLE_USER,
            body(
                bad,
                Room.ASTAIRE,
                "PRIVATE",
                false,
                "WEEKLY",
                first,
                first.plusWeeks(5),
                "10:00",
                "11:00",
                "null"),
            400,
            "INVALID_RECURRING_BOOKING_REQUEST",
            "A recurring booking can have up to 5 dates. The last one can be "
                + DAY.format(first.plusWeeks(4))
                + "."),
        Arguments.of(
            "there are 6 daily dates",
            Role.ROLE_USER,
            body(
                bad,
                Room.ASTAIRE,
                "PRIVATE",
                false,
                "DAILY",
                monday,
                monday.plusDays(5),
                "10:00",
                "11:00",
                "null"),
            400,
            "INVALID_RECURRING_BOOKING_REQUEST",
            "A recurring booking can have up to 5 dates. The last one can be "
                + DAY.format(monday.plusDays(4))
                + "."),
        Arguments.of(
            "the daily end date is 20 years away",
            Role.ROLE_USER,
            body(
                bad,
                Room.ASTAIRE,
                "PRIVATE",
                false,
                "DAILY",
                monday,
                monday.plusYears(20),
                "10:00",
                "11:00",
                "null"),
            400,
            "INVALID_RECURRING_BOOKING_REQUEST",
            null),
        Arguments.of(
            "an excluded date isn't one of the dates",
            Role.ROLE_USER,
            body(
                bad,
                Room.ASTAIRE,
                "PRIVATE",
                false,
                "WEEKLY",
                first,
                first.plusWeeks(2),
                "10:00",
                "11:00",
                "[\"" + first.plusDays(1) + "\"]"),
            400,
            "INVALID_RECURRING_BOOKING_REQUEST",
            DAY.format(first.plusDays(1)) + " is not one of the dates in this recurring booking."),
        Arguments.of(
            "a recurring Closed is longer than a year",
            Role.ROLE_ADMIN,
            body(
                bad,
                Room.ASTAIRE,
                "UNAVAILABLE",
                false,
                "DAILY",
                first,
                first.plusYears(1).plusDays(1),
                "11:00",
                "17:00",
                "null"),
            400,
            "INVALID_RECURRING_BOOKING_REQUEST",
            "Closed can repeat for up to a year. The last date can be "
                + DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.UK)
                    .format(first.plusYears(1))
                + "."),
        Arguments.of(
            "an excluded date is empty",
            Role.ROLE_USER,
            body(
                bad,
                Room.ASTAIRE,
                "PRIVATE",
                false,
                "WEEKLY",
                first,
                first.plusWeeks(2),
                "10:00",
                "11:00",
                "[null]"),
            400,
            "VALIDATION_ERROR",
            null),
        Arguments.of(
            "it starts before opening (08:00)",
            Role.ROLE_USER,
            body(
                bad,
                Room.ASTAIRE,
                "PRIVATE",
                false,
                "WEEKLY",
                first,
                first.plusWeeks(2),
                "08:00",
                "09:00",
                "null"),
            400,
            "BOOKING_TIME_INVALID",
            "Booking time is not within opening hours."),
        Arguments.of(
            "the end time is before the start time",
            Role.ROLE_USER,
            body(
                bad,
                Room.ASTAIRE,
                "PRIVATE",
                false,
                "WEEKLY",
                first,
                first.plusWeeks(2),
                "11:00",
                "10:00",
                "null"),
            400,
            "BOOKING_TIME_INVALID",
            null),
        Arguments.of(
            "it's a Group class",
            Role.ROLE_ADMIN,
            body(
                bad,
                Room.ASTAIRE,
                "GROUP",
                false,
                "WEEKLY",
                first,
                first.plusWeeks(2),
                "10:00",
                "11:00",
                "null"),
            400,
            "INVALID_BOOKING_REQUEST",
            "Group classes are booked through timetables."),
        Arguments.of(
            "an admin's Closed is shared",
            Role.ROLE_ADMIN,
            body(
                bad,
                Room.ASTAIRE,
                "UNAVAILABLE",
                true,
                "WEEKLY",
                first,
                first.plusWeeks(2),
                "10:00",
                "11:00",
                "null"),
            400,
            "INVALID_BOOKING_REQUEST",
            "Closed can't be shared."),
        Arguments.of(
            "the name is blank",
            Role.ROLE_USER,
            body(
                "   ",
                Room.ASTAIRE,
                "PRIVATE",
                false,
                "WEEKLY",
                first,
                first.plusWeeks(2),
                "10:00",
                "11:00",
                "null"),
            400,
            "VALIDATION_ERROR",
            null),
        Arguments.of(
            "the name is 101 characters",
            Role.ROLE_USER,
            body(
                "a".repeat(101),
                Room.ASTAIRE,
                "PRIVATE",
                false,
                "WEEKLY",
                first,
                first.plusWeeks(2),
                "10:00",
                "11:00",
                "null"),
            400,
            "VALIDATION_ERROR",
            null),
        Arguments.of(
            "the frequency is lowercase \"weekly\"",
            Role.ROLE_USER,
            body(
                bad,
                Room.ASTAIRE,
                "PRIVATE",
                false,
                "weekly",
                first,
                first.plusWeeks(2),
                "10:00",
                "11:00",
                "null"),
            400,
            "INVALID_FORMAT",
            null),
        Arguments.of(
            "the room is missing",
            Role.ROLE_USER,
            "{\"name\":\""
                + bad
                + "\",\"classType\":\"PRIVATE\",\"frequency\":\"WEEKLY\","
                + "\"startDate\":\""
                + first
                + "\",\"endDate\":\""
                + first.plusWeeks(2)
                + "\","
                + "\"startTime\":\"10:00\",\"endTime\":\"11:00\"}",
            400,
            "VALIDATION_ERROR",
            null));
  }

  @ParameterizedTest(name = "refused when {0}")
  @MethodSource("ruleBreakingRequests")
  @DisplayName("A request that breaks a rule is refused before any date is booked")
  void ruleBreakingRequestsAreRefusedAndSaveNothing(
      String rule, Role role, String request, int status, String code, String message)
      throws Exception {
    ensureActivePrivateRate();
    String token = token(role);

    for (String path : List.of(BASE + "/preview", BASE)) {
      ResponseEntity<String> response = send(HttpMethod.POST, path, token, request);

      assertThat(response.getStatusCode().value()).as(path).isEqualTo(status);
      JsonNode error = json(response);
      assertThat(error.get("error").asText()).as(path).isEqualTo(code);
      if (message != null) {
        assertThat(error.get("message").asText()).as(path).isEqualTo(message);
      }
    }
    assertThat(seriesCountNamed("Rule breaker")).isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM booking WHERE room = 'ASTAIRE' AND booked_from >= ?",
                Long.class,
                firstSaturdayOf(2053).atStartOfDay().atOffset(ZoneOffset.UTC)))
        .isZero();
  }

  @Test
  @DisplayName("Signed-out requests are refused on preview, limits and create")
  void signedOutRequestsAreRefusedEverywhere() {
    String request = weekly(Room.ASTAIRE, firstSaturdayOf(2054), 2);

    assertThat(send(HttpMethod.POST, BASE + "/preview", null, request).getStatusCode())
        .isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(send(HttpMethod.GET, BASE + "/limits", null, null).getStatusCode())
        .isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(send(HttpMethod.POST, BASE, null, request).getStatusCode())
        .isEqualTo(HttpStatus.FORBIDDEN);
  }
}
