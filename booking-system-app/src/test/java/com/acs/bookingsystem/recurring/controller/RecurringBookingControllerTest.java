package com.acs.bookingsystem.recurring.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.acs.bookingsystem.booking.enums.Room;
import com.acs.bookingsystem.common.exception.AuthorizationException;
import com.acs.bookingsystem.common.exception.RequestException;
import com.acs.bookingsystem.common.exception.model.ErrorCode;
import com.acs.bookingsystem.danceclass.enums.ClassType;
import com.acs.bookingsystem.recurring.enums.Frequency;
import com.acs.bookingsystem.recurring.request.RecurringBookingRequest;
import com.acs.bookingsystem.recurring.response.DateState;
import com.acs.bookingsystem.recurring.response.PreviewDate;
import com.acs.bookingsystem.recurring.response.RecurringBookingDTO;
import com.acs.bookingsystem.recurring.response.RecurringBookingPreview;
import com.acs.bookingsystem.recurring.response.RecurringBookingResponse;
import com.acs.bookingsystem.recurring.response.RecurringBookingResponse.BookedDate;
import com.acs.bookingsystem.recurring.response.RecurringBookingResponse.SkippedDate;
import com.acs.bookingsystem.recurring.response.RecurringLimits;
import com.acs.bookingsystem.recurring.service.RecurringBookingService;
import com.acs.bookingsystem.security.config.SecurityConfig;
import com.acs.bookingsystem.security.util.JwtUtil;
import com.acs.bookingsystem.user.UserTestData;
import com.acs.bookingsystem.user.entity.User;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Month;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(RecurringBookingController.class)
@Import(SecurityConfig.class)
class RecurringBookingControllerTest {

  private static final String BASE = "/api/v1/recurring-bookings";

  @Autowired private MockMvc mockMvc;

  @MockitoBean private RecurringBookingService recurringBookingService;
  @MockitoBean private JwtUtil jwtUtil;
  @MockitoBean private AuthenticationProvider authenticationProvider;

  private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
  private final User user = UserTestData.user;

  private final LocalDate saturday = LocalDate.of(2027, Month.MARCH, 6);

  @BeforeEach
  void signIn() {
    SecurityContextHolder.getContext()
        .setAuthentication(
            new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
  }

  @AfterEach
  void signOut() {
    SecurityContextHolder.clearContext();
  }

  private RecurringBookingRequest request(String name) {
    return new RecurringBookingRequest(
        name,
        Room.ASTAIRE,
        ClassType.PRACTICE,
        false,
        Frequency.WEEKLY,
        saturday,
        saturday.plusWeeks(2),
        LocalTime.of(10, 0),
        LocalTime.of(11, 0),
        null);
  }

  private String body(RecurringBookingRequest request) throws Exception {
    return objectMapper.writeValueAsString(request);
  }

  @Test
  void preview_returnsEveryDateWithItsStateAndTheTotal() throws Exception {
    when(recurringBookingService.preview(any(), any()))
        .thenReturn(
            new RecurringBookingPreview(
                List.of(
                    new PreviewDate(saturday, DateState.FREE, new BigDecimal("10.00"), null, null),
                    new PreviewDate(
                        saturday.plusWeeks(1),
                        DateState.TAKEN,
                        null,
                        "Booking timeslot is unavailable.",
                        ErrorCode.BOOKING_CONFLICT)),
                1,
                new BigDecimal("10.00")));

    mockMvc
        .perform(
            post(BASE + "/preview")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(request("Practice"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.dates[0].date").value("2027-03-06"))
        .andExpect(jsonPath("$.dates[0].state").value("FREE"))
        .andExpect(jsonPath("$.dates[0].price").value(10.00))
        .andExpect(jsonPath("$.dates[1].state").value("TAKEN"))
        .andExpect(jsonPath("$.dates[1].message").value("Booking timeslot is unavailable."))
        .andExpect(jsonPath("$.dates[1].code").value("BOOKING_CONFLICT"))
        .andExpect(jsonPath("$.bookableCount").value(1))
        .andExpect(jsonPath("$.total").value(10.00));
  }

  @Test
  void limits_returnsTheLimitsAndTheActiveCount() throws Exception {
    when(recurringBookingService.getLimits(any())).thenReturn(new RecurringLimits(5, 3, 2));

    mockMvc
        .perform(get(BASE + "/limits"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.maxDates").value(5))
        .andExpect(jsonPath("$.maxActive").value(3))
        .andExpect(jsonPath("$.activeCount").value(2));
  }

  @Test
  void create_returns201WithTheSeriesBookedSkippedAndExcluded() throws Exception {
    UUID seriesUid = UUID.randomUUID();
    UUID bookingUid = UUID.randomUUID();
    when(recurringBookingService.create(any(), any()))
        .thenReturn(
            new RecurringBookingResponse(
                new RecurringBookingDTO(
                    seriesUid,
                    "Practice",
                    Room.ASTAIRE,
                    ClassType.PRACTICE,
                    false,
                    Frequency.WEEKLY,
                    saturday,
                    saturday.plusWeeks(2),
                    LocalTime.of(10, 0),
                    LocalTime.of(11, 0),
                    List.of(saturday.plusWeeks(2)),
                    false),
                List.of(new BookedDate(saturday, bookingUid)),
                List.of(
                    new SkippedDate(
                        saturday.plusWeeks(1),
                        "Booking timeslot is unavailable.",
                        ErrorCode.BOOKING_CONFLICT)),
                List.of(saturday.plusWeeks(2))));

    mockMvc
        .perform(
            post(BASE).contentType(MediaType.APPLICATION_JSON).content(body(request("Practice"))))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.series.uid").value(seriesUid.toString()))
        .andExpect(jsonPath("$.series.frequency").value("WEEKLY"))
        .andExpect(jsonPath("$.series.startTime").value("10:00:00"))
        .andExpect(jsonPath("$.booked[0].date").value("2027-03-06"))
        .andExpect(jsonPath("$.booked[0].bookingUid").value(bookingUid.toString()))
        .andExpect(jsonPath("$.skipped[0].date").value("2027-03-13"))
        .andExpect(jsonPath("$.skipped[0].code").value("BOOKING_CONFLICT"))
        .andExpect(jsonPath("$.excluded[0]").value("2027-03-20"));
  }

  @Test
  void create_withABlankName_returns400AndNeverReachesTheService() throws Exception {
    mockMvc
        .perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(body(request("  "))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.details[0].field").value("name"));

    verifyNoInteractions(recurringBookingService);
  }

  @Test
  void create_withANameOver100Characters_returns400() throws Exception {
    mockMvc
        .perform(
            post(BASE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(request("a".repeat(101)))))
        .andExpect(status().isBadRequest());
  }

  @Test
  void create_withAMissingField_returns400() throws Exception {
    mockMvc
        .perform(
            post(BASE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Practice\",\"room\":\"ASTAIRE\"}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void create_whenARuleIsBroken_returns400WithTheMessageAndCode() throws Exception {
    when(recurringBookingService.create(any(), any()))
        .thenThrow(
            new RequestException(
                "A recurring booking can have up to 5 dates. The last one can be Sat 3 Apr.",
                ErrorCode.INVALID_RECURRING_BOOKING_REQUEST));

    mockMvc
        .perform(
            post(BASE).contentType(MediaType.APPLICATION_JSON).content(body(request("Practice"))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("INVALID_RECURRING_BOOKING_REQUEST"))
        .andExpect(
            jsonPath("$.message")
                .value(
                    "A recurring booking can have up to 5 dates. The last one can be Sat 3 Apr."));
  }

  @Test
  void preview_whenARuleIsBroken_returns400() throws Exception {
    when(recurringBookingService.preview(any(), any()))
        .thenThrow(
            new RequestException(
                "You already have 3 recurring bookings. Cancel one to make another.",
                ErrorCode.INVALID_RECURRING_BOOKING_REQUEST));

    mockMvc
        .perform(
            post(BASE + "/preview")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(request("Practice"))))
        .andExpect(status().isBadRequest());
  }

  @Test
  void create_whenAUserAsksForClosed_returns403() throws Exception {
    when(recurringBookingService.create(any(), any()))
        .thenThrow(
            new AuthorizationException(
                "Only admins can book the studio as Closed.", ErrorCode.INVALID_BOOKING_REQUEST));

    mockMvc
        .perform(
            post(BASE).contentType(MediaType.APPLICATION_JSON).content(body(request("Practice"))))
        .andExpect(status().isForbidden());
  }

  // Signed-out requests get 403 from this API's authentication entry point, as for every endpoint.
  @Test
  void signedOut_everyEndpointIsRefusedAndNothingRuns() throws Exception {
    SecurityContextHolder.clearContext();

    mockMvc
        .perform(
            post(BASE).contentType(MediaType.APPLICATION_JSON).content(body(request("Practice"))))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(
            post(BASE + "/preview")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(request("Practice"))))
        .andExpect(status().isForbidden());
    mockMvc.perform(get(BASE + "/limits")).andExpect(status().isForbidden());

    verifyNoInteractions(recurringBookingService);
  }
}
