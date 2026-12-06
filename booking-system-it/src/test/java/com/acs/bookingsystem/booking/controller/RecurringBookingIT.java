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
import java.time.Month;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RecurringBookingIT extends BaseIntegrationTest {

  private static final String BASE = "/api/v1/recurring-bookings";

  @Autowired private TestRestTemplate restTemplate;
  @Autowired private UserRepository userRepository;
  @Autowired private DanceClassRepository danceClassRepository;
  @Autowired private JwtUtil jwtUtil;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private JdbcTemplate jdbc;

  // Each test books its own Saturdays in a year the other tests don't use, so rooms never overlap.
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

  // PRIVATE is the rate other ITs share; PRACTICE belongs to DanceClassRoleIT.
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

  private String recurringBody(
      Room room, String type, LocalDate start, LocalDate end, String excluded) {
    return String.format(
        "{\"name\":\"Saturday practice\",\"room\":\"%s\",\"classType\":\"%s\","
            + "\"shareable\":false,\"frequency\":\"WEEKLY\",\"startDate\":\"%s\","
            + "\"endDate\":\"%s\",\"startTime\":\"10:00\",\"endTime\":\"11:00\","
            + "\"excludedDates\":%s}",
        room, type, start, end, excluded);
  }

  private ResponseEntity<String> createSeries(String token, Room room, LocalDate start, int weeks) {
    return send(
        HttpMethod.POST,
        BASE,
        token,
        recurringBody(room, "PRIVATE", start, start.plusWeeks(weeks - 1), "null"));
  }

  private void bookSingle(String token, Room room, OffsetDateTime from) {
    String body =
        String.format(
            "{\"room\":\"%s\",\"classType\":\"PRIVATE\",\"isShareable\":false,"
                + "\"dateFrom\":\"%s\",\"dateTo\":\"%s\"}",
            room, from, from.plusHours(1));
    assertThat(send(HttpMethod.POST, "/api/v1/bookings", token, body).getStatusCode())
        .isEqualTo(HttpStatus.CREATED);
  }

  private JsonNode json(ResponseEntity<String> response) throws Exception {
    return objectMapper.readTree(response.getBody());
  }

  private long seriesCountFor(User user) {
    return jdbc.queryForObject(
        "SELECT COUNT(*) FROM recurring_booking WHERE created_by_id = ?", Long.class, user.getId());
  }

  @Test
  void createSkipsARealClash_showsInTheScheduleWithItsName_andBlocksALaterBooking()
      throws Exception {
    ensureActivePrivateRate();
    LocalDate first = firstSaturdayOf(2036);
    User user = saveUser(Role.ROLE_USER);
    User other = saveUser(Role.ROLE_USER);
    String token = jwtUtil.generateToken(user);
    String otherToken = jwtUtil.generateToken(other);
    // The second Saturday is already taken by someone else.
    bookSingle(otherToken, Room.ASTAIRE, first.plusWeeks(1).atTime(10, 0).atOffset(ZoneOffset.UTC));

    ResponseEntity<String> response = createSeries(token, Room.ASTAIRE, first, 3);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    JsonNode body = json(response);
    assertThat(body.get("booked")).hasSize(2);
    assertThat(body.get("booked").get(0).get("date").asText()).isEqualTo(first.toString());
    assertThat(body.get("booked").get(1).get("date").asText())
        .isEqualTo(first.plusWeeks(2).toString());
    assertThat(body.get("skipped")).hasSize(1);
    assertThat(body.get("skipped").get(0).get("date").asText())
        .isEqualTo(first.plusWeeks(1).toString());
    assertThat(body.get("skipped").get(0).get("code").asText()).isEqualTo("BOOKING_CONFLICT");
    assertThat(body.get("series").get("forStudio").asBoolean()).isFalse();

    String schedule =
        "/api/v1/bookings/schedule?room=ASTAIRE&dateFrom="
            + first.atStartOfDay().atOffset(ZoneOffset.UTC)
            + "&dateTo="
            + first.plusWeeks(3).atStartOfDay().atOffset(ZoneOffset.UTC);
    JsonNode userView = json(send(HttpMethod.GET, schedule, otherToken, null));
    assertThat(userView).hasSize(3);
    assertThat(userView.get(0).get("recurringBookingName").asText()).isEqualTo("Saturday practice");
    assertThat(userView.get(1).get("recurringBookingName").isNull()).isTrue();

    JsonNode mine = json(send(HttpMethod.GET, "/api/v1/bookings", token, null));
    assertThat(mine.get("content")).hasSize(2);
    assertThat(mine.get("content").get(0).get("totalPrice").decimalValue())
        .isEqualByComparingTo("10.00");

    String blocked =
        String.format(
            "{\"room\":\"ASTAIRE\",\"classType\":\"PRIVATE\",\"isShareable\":false,"
                + "\"dateFrom\":\"%s\",\"dateTo\":\"%s\"}",
            first.atTime(10, 30).atOffset(ZoneOffset.UTC),
            first.atTime(11, 30).atOffset(ZoneOffset.UTC));
    assertThat(send(HttpMethod.POST, "/api/v1/bookings", otherToken, blocked).getStatusCode())
        .isEqualTo(HttpStatus.BAD_REQUEST);
  }

  @Test
  void createWhenNothingIsBookableReturns400AndSavesNothing() throws Exception {
    ensureActivePrivateRate();
    LocalDate first = firstSaturdayOf(2037);
    User user = saveUser(Role.ROLE_USER);
    String otherToken = jwtUtil.generateToken(saveUser(Role.ROLE_USER));
    bookSingle(otherToken, Room.BUSSELL, first.atTime(10, 0).atOffset(ZoneOffset.UTC));
    bookSingle(otherToken, Room.BUSSELL, first.plusWeeks(1).atTime(10, 0).atOffset(ZoneOffset.UTC));

    ResponseEntity<String> response =
        createSeries(jwtUtil.generateToken(user), Room.BUSSELL, first, 2);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(seriesCountFor(user)).isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM booking WHERE created_by_id = ?", Long.class, user.getId()))
        .isZero();
  }

  @Test
  void previewShowsTheStatesAndTotalAndSavesNothing() throws Exception {
    ensureActivePrivateRate();
    LocalDate first = firstSaturdayOf(2038);
    User user = saveUser(Role.ROLE_USER);
    String token = jwtUtil.generateToken(user);
    bookSingle(
        jwtUtil.generateToken(saveUser(Role.ROLE_USER)),
        Room.FOSSE,
        first.plusWeeks(1).atTime(10, 0).atOffset(ZoneOffset.UTC));

    ResponseEntity<String> response =
        send(
            HttpMethod.POST,
            BASE + "/preview",
            token,
            recurringBody(
                Room.FOSSE,
                "PRIVATE",
                first,
                first.plusWeeks(3),
                "[\"" + first.plusWeeks(2) + "\"]"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode body = json(response);
    List<String> states = body.get("dates").findValuesAsText("state");
    assertThat(states).containsExactly("FREE", "TAKEN", "EXCLUDED", "FREE");
    assertThat(body.get("bookableCount").asInt()).isEqualTo(2);
    assertThat(body.get("total").decimalValue()).isEqualByComparingTo("20.00");
    assertThat(seriesCountFor(user)).isZero();
  }

  @Test
  void adminsRecurringClosedIsForTheStudio_blocksOthers_andIsNeverCounted() throws Exception {
    ensureActivePrivateRate();
    LocalDate first = firstSaturdayOf(2039);
    User admin = saveUser(Role.ROLE_ADMIN);
    String adminToken = jwtUtil.generateToken(admin);

    ResponseEntity<String> response =
        send(
            HttpMethod.POST,
            BASE,
            adminToken,
            recurringBody(Room.ALEX_MOORE, "UNAVAILABLE", first, first.plusWeeks(2), "null"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(json(response).get("series").get("forStudio").asBoolean()).isTrue();
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM booking WHERE created_by_id = ? AND booked_for_id IS NULL AND total_price = 0",
                Long.class,
                admin.getId()))
        .isEqualTo(3);
    assertThat(
            json(send(HttpMethod.GET, BASE + "/limits", adminToken, null))
                .get("activeCount")
                .asInt())
        .isZero();
  }

  @Test
  void aUserAskingForRecurringClosedGets403() {
    LocalDate first = firstSaturdayOf(2040);

    ResponseEntity<String> response =
        send(
            HttpMethod.POST,
            BASE,
            jwtUtil.generateToken(saveUser(Role.ROLE_USER)),
            recurringBody(Room.ALEX_MOORE, "UNAVAILABLE", first, first.plusWeeks(2), "null"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
  }

  @Test
  void aFourthActiveRecurringBookingIsRejected_andLimitsCountsThem() throws Exception {
    ensureActivePrivateRate();
    User user = saveUser(Role.ROLE_USER);
    String token = jwtUtil.generateToken(user);
    LocalDate first = firstSaturdayOf(2041);
    for (int i = 0; i < 3; i++) {
      assertThat(createSeries(token, Room.values()[i], first, 2).getStatusCode())
          .isEqualTo(HttpStatus.CREATED);
    }

    ResponseEntity<String> fourth = createSeries(token, Room.FOSSE, first, 2);

    assertThat(fourth.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(json(fourth).get("message").asText())
        .isEqualTo("You already have 3 recurring bookings. Cancel one to make another.");
    JsonNode limits = json(send(HttpMethod.GET, BASE + "/limits", token, null));
    assertThat(limits.get("maxDates").asInt()).isEqualTo(5);
    assertThat(limits.get("maxActive").asInt()).isEqualTo(3);
    assertThat(limits.get("activeCount").asInt()).isEqualTo(3);
  }

  @Test
  void aCancelledSeriesNoLongerCounts() throws Exception {
    ensureActivePrivateRate();
    User user = saveUser(Role.ROLE_USER);
    String token = jwtUtil.generateToken(user);
    LocalDate first = firstSaturdayOf(2042);
    for (int i = 0; i < 3; i++) {
      createSeries(token, Room.values()[i], first, 2);
    }
    JsonNode bookings = json(send(HttpMethod.GET, "/api/v1/bookings?size=50", token, null));
    for (JsonNode booking : bookings.get("content")) {
      if (booking.get("room").asText().equals("ASTAIRE")) {
        send(HttpMethod.DELETE, "/api/v1/bookings/" + booking.get("uid").asText(), token, null);
      }
    }

    assertThat(json(send(HttpMethod.GET, BASE + "/limits", token, null)).get("activeCount").asInt())
        .isEqualTo(2);
    assertThat(createSeries(token, Room.FOSSE, first, 2).getStatusCode())
        .isEqualTo(HttpStatus.CREATED);
  }

  @Test
  void twoCreatesAtOnceWithTwoActiveLetOnlyOneThrough() throws Exception {
    ensureActivePrivateRate();
    User user = saveUser(Role.ROLE_USER);
    String token = jwtUtil.generateToken(user);
    LocalDate first = firstSaturdayOf(2043);
    for (int i = 0; i < 2; i++) {
      assertThat(createSeries(token, Room.values()[i], first, 2).getStatusCode())
          .isEqualTo(HttpStatus.CREATED);
    }

    // Different rooms, so only the per-person lock can keep this to one.
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      List<Callable<HttpStatus>> calls =
          List.of(
              () -> {
                go.await();
                return HttpStatus.valueOf(
                    createSeries(token, Room.FOSSE, first.plusWeeks(10), 2)
                        .getStatusCode()
                        .value());
              },
              () -> {
                go.await();
                return HttpStatus.valueOf(
                    createSeries(token, Room.ALEX_MOORE, first.plusWeeks(10), 2)
                        .getStatusCode()
                        .value());
              });
      List<Future<HttpStatus>> futures = calls.stream().map(pool::submit).toList();
      go.countDown();
      List<HttpStatus> statuses = List.of(futures.get(0).get(), futures.get(1).get());

      assertThat(statuses).containsExactlyInAnyOrder(HttpStatus.CREATED, HttpStatus.BAD_REQUEST);
      assertThat(seriesCountFor(user)).isEqualTo(3);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void signedOutRequestsAreRefused() {
    assertThat(send(HttpMethod.GET, BASE + "/limits", null, null).getStatusCode().value())
        .isIn(401, 403);
  }
}
