package com.acs.bookingsystem.booking.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.acs.bookingsystem.booking.BookingWithStatus;
import com.acs.bookingsystem.booking.entity.Booking;
import com.acs.bookingsystem.booking.enums.BookingStatusType;
import com.acs.bookingsystem.booking.enums.Room;
import com.acs.bookingsystem.booking.request.BookingRequest;
import com.acs.bookingsystem.booking.service.BookingService;
import com.acs.bookingsystem.booking.view.BookingViewFactory;
import com.acs.bookingsystem.booking.view.ViewType;
import com.acs.bookingsystem.booking.view.dto.BookingDetail;
import com.acs.bookingsystem.booking.view.dto.BookingSummary;
import com.acs.bookingsystem.common.exception.AuthorizationException;
import com.acs.bookingsystem.common.exception.RequestException;
import com.acs.bookingsystem.common.exception.model.ErrorCode;
import com.acs.bookingsystem.danceclass.enums.ClassType;
import com.acs.bookingsystem.security.config.SecurityConfig;
import com.acs.bookingsystem.security.util.JwtUtil;
import com.acs.bookingsystem.user.UserTestData;
import com.acs.bookingsystem.user.entity.User;
import com.acs.bookingsystem.user.enums.Role;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(BookingController.class)
@Import(SecurityConfig.class)
class BookingControllerTest {

  @Autowired private MockMvc mockMvc;

  @MockitoBean private BookingService bookingService;
  @MockitoBean private BookingViewFactory viewFactory;
  @MockitoBean private JwtUtil jwtUtil;
  @MockitoBean private AuthenticationProvider authenticationProvider;

  private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
  private final User user = UserTestData.user;
  private static final UUID BOOKING_UID = UUID.randomUUID();

  private final BookingWithStatus bookingWithStatus =
      new BookingWithStatus(new Booking(), BookingStatusType.BOOKED);

  private final BookingDetail bookingDetail =
      new BookingDetail(
          BOOKING_UID,
          UUID.randomUUID(),
          "Ginger",
          "Rogers",
          Room.ASTAIRE,
          BookingStatusType.BOOKED,
          false,
          ClassType.PRIVATE,
          OffsetDateTime.of(2025, 6, 2, 10, 0, 0, 0, ZoneOffset.UTC),
          OffsetDateTime.of(2025, 6, 2, 11, 0, 0, 0, ZoneOffset.UTC),
          BigDecimal.TEN,
          false,
          null,
          OffsetDateTime.of(2025, 6, 1, 10, 0, 0, 0, ZoneOffset.UTC));

  private final BookingSummary bookingSummary =
      new BookingSummary(
          BOOKING_UID,
          Room.ASTAIRE,
          ClassType.PRIVATE,
          BookingStatusType.BOOKED,
          false,
          OffsetDateTime.of(2025, 6, 2, 10, 0, 0, 0, ZoneOffset.UTC),
          OffsetDateTime.of(2025, 6, 2, 11, 0, 0, 0, ZoneOffset.UTC),
          false);

  @BeforeEach
  void setup() {
    Authentication auth =
        new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  @Test
  void givenValidRequest_whenCreateBooking_thenReturns201() throws Exception {
    BookingRequest request =
        new BookingRequest(
            Room.ASTAIRE,
            ClassType.PRIVATE,
            false,
            OffsetDateTime.of(2025, 6, 2, 10, 0, 0, 0, ZoneOffset.UTC),
            OffsetDateTime.of(2025, 6, 2, 11, 0, 0, 0, ZoneOffset.UTC));

    when(bookingService.createBooking(any(BookingRequest.class), any(User.class)))
        .thenReturn(bookingWithStatus);
    when(viewFactory.createView(any(BookingWithStatus.class), eq(ViewType.DETAIL)))
        .thenReturn(bookingDetail);

    mockMvc
        .perform(
            post("/api/v1/bookings")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.uid").value(BOOKING_UID.toString()));
  }

  @Test
  void givenGroupClass_whenCreateBooking_thenReturns400() throws Exception {
    when(bookingService.createBooking(any(BookingRequest.class), any(User.class)))
        .thenThrow(
            new RequestException(
                "Group classes are booked through timetables.", ErrorCode.INVALID_BOOKING_REQUEST));

    mockMvc
        .perform(
            post("/api/v1/bookings")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestOfType(ClassType.GROUP, false))))
        .andExpect(status().isBadRequest());
  }

  @Test
  void givenSharedClosed_whenCreateBooking_thenReturns400() throws Exception {
    when(bookingService.createBooking(any(BookingRequest.class), any(User.class)))
        .thenThrow(
            new RequestException("Closed can't be shared.", ErrorCode.INVALID_BOOKING_REQUEST));

    mockMvc
        .perform(
            post("/api/v1/bookings")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(requestOfType(ClassType.UNAVAILABLE, true))))
        .andExpect(status().isBadRequest());
  }

  @Test
  void givenUserAndClosed_whenCreateBooking_thenReturns403() throws Exception {
    when(bookingService.createBooking(any(BookingRequest.class), any(User.class)))
        .thenThrow(
            new AuthorizationException(
                "Only admins can book the studio as Closed.", ErrorCode.INVALID_BOOKING_REQUEST));

    mockMvc
        .perform(
            post("/api/v1/bookings")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(requestOfType(ClassType.UNAVAILABLE, false))))
        .andExpect(status().isForbidden());
  }

  @Test
  void givenStudioBooking_whenGetBookings_thenForStudioIsTrueWithNoPerson() throws Exception {
    BookingDetail studioDetail =
        new BookingDetail(
            BOOKING_UID,
            null,
            null,
            null,
            Room.ASTAIRE,
            BookingStatusType.BOOKED,
            false,
            ClassType.UNAVAILABLE,
            OffsetDateTime.of(2025, 6, 2, 10, 0, 0, 0, ZoneOffset.UTC),
            OffsetDateTime.of(2025, 6, 2, 11, 0, 0, 0, ZoneOffset.UTC),
            BigDecimal.ZERO,
            true,
            null,
            null);
    when(bookingService.getBookingByUidAndUser(BOOKING_UID, user.getId()))
        .thenReturn(bookingWithStatus);
    when(viewFactory.createView(any(BookingWithStatus.class), eq(ViewType.DETAIL)))
        .thenReturn(studioDetail);

    mockMvc
        .perform(get("/api/v1/bookings/{uid}", BOOKING_UID))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.forStudio").value(true))
        .andExpect(jsonPath("$.userUid").doesNotExist())
        .andExpect(jsonPath("$.cancelFreeUntil").doesNotExist())
        .andExpect(jsonPath("$.classType").value("UNAVAILABLE"));
  }

  @Test
  void givenStudioBooking_whenGetSchedule_thenSummaryHasForStudio() throws Exception {
    BookingSummary studioSummary =
        new BookingSummary(
            BOOKING_UID,
            Room.ASTAIRE,
            ClassType.UNAVAILABLE,
            BookingStatusType.BOOKED,
            false,
            OffsetDateTime.of(2025, 6, 2, 10, 0, 0, 0, ZoneOffset.UTC),
            OffsetDateTime.of(2025, 6, 2, 11, 0, 0, 0, ZoneOffset.UTC),
            true);
    when(bookingService.getBookingsByRoomAndDates(any(), any(), any()))
        .thenReturn(List.of(bookingWithStatus));
    when(viewFactory.createViews(anyList(), any(Role.class))).thenReturn(List.of(studioSummary));

    mockMvc
        .perform(
            get("/api/v1/bookings/schedule")
                .param("room", "ASTAIRE")
                .param("dateFrom", "2025-06-02T00:00:00Z")
                .param("dateTo", "2025-06-03T00:00:00Z"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].forStudio").value(true));
  }

  private static BookingRequest requestOfType(ClassType type, boolean shareable) {
    return new BookingRequest(
        Room.ASTAIRE,
        type,
        shareable,
        OffsetDateTime.of(2025, 6, 2, 10, 0, 0, 0, ZoneOffset.UTC),
        OffsetDateTime.of(2025, 6, 2, 11, 0, 0, 0, ZoneOffset.UTC));
  }

  @Test
  void givenValidRequest_whenValidateBooking_thenReturns204() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/bookings/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(validRequest())))
        .andExpect(status().isNoContent());

    verify(bookingService).validateBooking(any(BookingRequest.class), any(User.class));
  }

  @Test
  void givenRuleBroken_whenValidateBooking_thenReturnsSame400AsCreate() throws Exception {
    doThrow(new RequestException("Conflict", ErrorCode.BOOKING_CONFLICT))
        .when(bookingService)
        .validateBooking(any(BookingRequest.class), any(User.class));

    mockMvc
        .perform(
            post("/api/v1/bookings/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(validRequest())))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("BOOKING_CONFLICT"));
  }

  private BookingRequest validRequest() {
    return new BookingRequest(
        Room.ASTAIRE,
        ClassType.PRIVATE,
        false,
        OffsetDateTime.of(2025, 6, 2, 10, 0, 0, 0, ZoneOffset.UTC),
        OffsetDateTime.of(2025, 6, 2, 11, 0, 0, 0, ZoneOffset.UTC));
  }

  @Test
  void givenValidBookingUid_whenGetOwnBooking_thenReturns200() throws Exception {
    when(bookingService.getBookingByUidAndUser(eq(BOOKING_UID), any(Long.class)))
        .thenReturn(bookingWithStatus);
    when(viewFactory.createView(any(BookingWithStatus.class), eq(ViewType.DETAIL)))
        .thenReturn(bookingDetail);

    mockMvc
        .perform(get("/api/v1/bookings/{bookingUid}", BOOKING_UID))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.uid").value(BOOKING_UID.toString()))
        .andExpect(jsonPath("$.firstName").value("Ginger"))
        .andExpect(jsonPath("$.lastName").value("Rogers"));
  }

  @Test
  void givenAdmin_whenGetBookingSchedule_thenReturnsDetailWithBookerName() throws Exception {
    User admin = UserTestData.adminUser;
    SecurityContextHolder.getContext()
        .setAuthentication(
            new UsernamePasswordAuthenticationToken(admin, null, admin.getAuthorities()));
    when(bookingService.getBookingsByRoomAndDates(eq(Room.ASTAIRE), any(), any()))
        .thenReturn(List.of(bookingWithStatus));
    when(viewFactory.createViews(anyList(), eq(Role.ROLE_ADMIN)))
        .thenReturn(List.of(bookingDetail));

    mockMvc
        .perform(
            get("/api/v1/bookings/schedule")
                .param("room", "ASTAIRE")
                .param("dateFrom", "2025-06-02T00:00:00Z")
                .param("dateTo", "2025-06-03T00:00:00Z"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].uid").value(BOOKING_UID.toString()))
        .andExpect(jsonPath("$[0].firstName").value("Ginger"))
        .andExpect(jsonPath("$[0].lastName").value("Rogers"));
  }

  @Test
  void givenUser_whenGetBookingSchedule_thenReturnsSummaryWithoutBookerName() throws Exception {
    when(bookingService.getBookingsByRoomAndDates(eq(Room.ASTAIRE), any(), any()))
        .thenReturn(List.of(bookingWithStatus));
    when(viewFactory.createViews(anyList(), eq(Role.ROLE_USER)))
        .thenReturn(List.of(bookingSummary));

    mockMvc
        .perform(
            get("/api/v1/bookings/schedule")
                .param("room", "ASTAIRE")
                .param("dateFrom", "2025-06-02T00:00:00Z")
                .param("dateTo", "2025-06-03T00:00:00Z"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].uid").value(BOOKING_UID.toString()))
        .andExpect(jsonPath("$[0].userUid").doesNotExist())
        .andExpect(jsonPath("$[0].firstName").doesNotExist())
        .andExpect(jsonPath("$[0].lastName").doesNotExist());
  }

  @Test
  void givenValidRequest_whenGetBookings_thenReturns200() throws Exception {
    when(bookingService.getAllBookingsByUserId(
            any(Long.class), any(int.class), any(int.class), any(), any(), any(), any()))
        .thenReturn(new PageImpl<>(List.of(bookingWithStatus)));
    when(viewFactory.createViews(any(Page.class), eq(ViewType.DETAIL)))
        .thenReturn(new PageImpl<>(List.of(bookingSummary)));

    mockMvc
        .perform(get("/api/v1/bookings"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content").isArray());
  }

  @Test
  void givenNoFilters_whenGetBookings_thenCallsServiceWithNullFilters() throws Exception {
    when(bookingService.getAllBookingsByUserId(
            any(Long.class), any(int.class), any(int.class), any(), any(), any(), any()))
        .thenReturn(new PageImpl<>(List.of(bookingWithStatus)));
    when(viewFactory.createViews(any(Page.class), eq(ViewType.DETAIL)))
        .thenReturn(new PageImpl<>(List.of(bookingSummary)));

    mockMvc.perform(get("/api/v1/bookings")).andExpect(status().isOk());

    verify(bookingService)
        .getAllBookingsByUserId(
            any(Long.class), eq(0), eq(5), eq(null), eq(null), eq(null), eq(null));
  }

  @Test
  void givenStatus_whenGetBookings_thenPassesStatusToService() throws Exception {
    when(bookingService.getAllBookingsByUserId(
            any(Long.class), any(int.class), any(int.class), any(), any(), any(), any()))
        .thenReturn(new PageImpl<>(List.of(bookingWithStatus)));
    when(viewFactory.createViews(any(Page.class), eq(ViewType.DETAIL)))
        .thenReturn(new PageImpl<>(List.of(bookingSummary)));

    mockMvc.perform(get("/api/v1/bookings").param("status", "BOOKED")).andExpect(status().isOk());

    verify(bookingService)
        .getAllBookingsByUserId(
            any(Long.class),
            eq(0),
            eq(5),
            eq(BookingStatusType.BOOKED),
            eq(null),
            eq(null),
            eq(null));
  }

  @Test
  void givenInvalidStatus_whenGetBookings_thenReturns400() throws Exception {
    mockMvc
        .perform(get("/api/v1/bookings").param("status", "NOT_A_REAL_STATUS"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void givenDateFromAndDateTo_whenGetBookings_thenPassesDatesToService() throws Exception {
    when(bookingService.getAllBookingsByUserId(
            any(Long.class), any(int.class), any(int.class), any(), any(), any(), any()))
        .thenReturn(new PageImpl<>(List.of(bookingWithStatus)));
    when(viewFactory.createViews(any(Page.class), eq(ViewType.DETAIL)))
        .thenReturn(new PageImpl<>(List.of(bookingSummary)));

    OffsetDateTime dateFrom = OffsetDateTime.of(2025, 6, 2, 0, 0, 0, 0, ZoneOffset.UTC);
    OffsetDateTime dateTo = OffsetDateTime.of(2025, 6, 9, 0, 0, 0, 0, ZoneOffset.UTC);

    mockMvc
        .perform(
            get("/api/v1/bookings")
                .param("dateFrom", dateFrom.toString())
                .param("dateTo", dateTo.toString()))
        .andExpect(status().isOk());

    verify(bookingService)
        .getAllBookingsByUserId(
            any(Long.class), eq(0), eq(5), eq(null), eq(dateFrom), eq(dateTo), eq(null));
  }

  @Test
  void givenOrder_whenGetBookings_thenPassesOrderToService() throws Exception {
    when(bookingService.getAllBookingsByUserId(
            any(Long.class), any(int.class), any(int.class), any(), any(), any(), any()))
        .thenReturn(new PageImpl<>(List.of(bookingWithStatus)));
    when(viewFactory.createViews(any(Page.class), eq(ViewType.DETAIL)))
        .thenReturn(new PageImpl<>(List.of(bookingSummary)));

    mockMvc.perform(get("/api/v1/bookings").param("order", "ASC")).andExpect(status().isOk());

    verify(bookingService)
        .getAllBookingsByUserId(
            any(Long.class), eq(0), eq(5), eq(null), eq(null), eq(null), eq(Sort.Direction.ASC));
  }

  @Test
  void givenInvalidOrder_whenGetBookings_thenReturns400() throws Exception {
    mockMvc
        .perform(get("/api/v1/bookings").param("order", "sideways"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void givenValidBookingUid_whenCancelBooking_thenReturnsChargedFalse() throws Exception {
    when(bookingService.cancelBookingByUserId(eq(BOOKING_UID), any(Long.class))).thenReturn(false);

    mockMvc
        .perform(delete("/api/v1/bookings/{bookingUid}", BOOKING_UID))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.charged").value(false));

    verify(bookingService).cancelBookingByUserId(eq(BOOKING_UID), any(Long.class));
  }

  @Test
  void givenLateCancellation_whenCancelBooking_thenReturnsChargedTrue() throws Exception {
    when(bookingService.cancelBookingByUserId(eq(BOOKING_UID), any(Long.class))).thenReturn(true);

    mockMvc
        .perform(delete("/api/v1/bookings/{bookingUid}", BOOKING_UID))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.charged").value(true));
  }

  @Test
  void givenAlreadyCancelled_whenCancelBooking_thenReturns400() throws Exception {
    when(bookingService.cancelBookingByUserId(eq(BOOKING_UID), any(Long.class)))
        .thenThrow(
            new RequestException(
                "This booking is already cancelled.", ErrorCode.INVALID_BOOKING_REQUEST));

    mockMvc
        .perform(delete("/api/v1/bookings/{bookingUid}", BOOKING_UID))
        .andExpect(status().isBadRequest());
  }

  @Test
  void givenBookingForAPerson_whenGetBooking_thenReturnsCancelFreeUntil() throws Exception {
    when(bookingService.getBookingByUidAndUser(BOOKING_UID, user.getId()))
        .thenReturn(bookingWithStatus);
    when(viewFactory.createView(any(BookingWithStatus.class), eq(ViewType.DETAIL)))
        .thenReturn(bookingDetail);

    mockMvc
        .perform(get("/api/v1/bookings/{uid}", BOOKING_UID))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.cancelFreeUntil").value("2025-06-01T10:00:00Z"));
  }

  @Test
  void givenUnauthenticated_whenGetBookings_thenReturns403() throws Exception {
    SecurityContextHolder.clearContext();

    mockMvc.perform(get("/api/v1/bookings")).andExpect(status().isForbidden());
  }
}
