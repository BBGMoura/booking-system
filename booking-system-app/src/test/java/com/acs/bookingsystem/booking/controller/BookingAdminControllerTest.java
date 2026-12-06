package com.acs.bookingsystem.booking.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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
import com.acs.bookingsystem.danceclass.enums.ClassType;
import com.acs.bookingsystem.security.config.SecurityConfig;
import com.acs.bookingsystem.security.util.JwtUtil;
import com.acs.bookingsystem.user.UserTestData;
import com.acs.bookingsystem.user.entity.User;
import com.acs.bookingsystem.user.enums.Role;
import com.acs.bookingsystem.user.service.UserService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(BookingAdminController.class)
@Import(SecurityConfig.class)
class BookingAdminControllerTest {

  @Autowired private MockMvc mockMvc;

  @MockitoBean private BookingService bookingService;
  @MockitoBean private BookingViewFactory viewFactory;
  @MockitoBean private UserService userService;
  @MockitoBean private JwtUtil jwtUtil;
  @MockitoBean private AuthenticationProvider authenticationProvider;

  private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

  private static final UUID BOOKING_UID = UUID.randomUUID();
  private static final UUID USER_UID = UserTestData.ADMIN_UUID;

  private final User adminUser = UserTestData.adminUser;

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
          OffsetDateTime.of(2025, 6, 1, 10, 0, 0, 0, ZoneOffset.UTC));

  @BeforeEach
  void setup() {
    Authentication auth =
        new UsernamePasswordAuthenticationToken(adminUser, null, adminUser.getAuthorities());
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  @AfterEach
  void teardown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void givenNoAuth_whenAccessAdminEndpoint_thenReturns403() throws Exception {
    SecurityContextHolder.clearContext();

    mockMvc
        .perform(get("/api/v1/admin/bookings/{bookingUid}", BOOKING_UID))
        .andExpect(status().isForbidden());
  }

  @Test
  void givenAdmin_whenGetBookingByUid_thenReturns200() throws Exception {
    when(bookingService.getBookingByUid(BOOKING_UID)).thenReturn(bookingWithStatus);
    when(viewFactory.createView(any(BookingWithStatus.class), eq(Role.ROLE_ADMIN)))
        .thenReturn(bookingDetail);

    mockMvc
        .perform(get("/api/v1/admin/bookings/{bookingUid}", BOOKING_UID))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.uid").value(BOOKING_UID.toString()))
        .andExpect(jsonPath("$.firstName").value("Ginger"))
        .andExpect(jsonPath("$.lastName").value("Rogers"));
  }

  @Test
  void givenAdmin_whenGetBookingsByUserUid_thenReturns200() throws Exception {
    stubUserBookings();
    when(viewFactory.createView(any(BookingWithStatus.class), eq(ViewType.DETAIL)))
        .thenReturn(bookingDetail);

    mockMvc
        .perform(get("/api/v1/admin/bookings/user/{userUid}", USER_UID))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content").isArray())
        .andExpect(jsonPath("$.content[0].firstName").value("Ginger"))
        .andExpect(jsonPath("$.content[0].lastName").value("Rogers"));
  }

  private void stubUserBookings() {
    when(bookingService.getAllBookingsByUserUid(
            eq(USER_UID), any(int.class), any(int.class), any(), any(), any(), any()))
        .thenReturn(new PageImpl<>(List.of(bookingWithStatus)));
    when(viewFactory.createView(any(BookingWithStatus.class), eq(ViewType.DETAIL)))
        .thenReturn(bookingDetail);
  }

  @Test
  void givenNoFilters_whenGetBookingsByUserUid_thenUsesPageSize10AndNullFilters() throws Exception {
    stubUserBookings();

    mockMvc
        .perform(get("/api/v1/admin/bookings/user/{userUid}", USER_UID))
        .andExpect(status().isOk());

    verify(bookingService)
        .getAllBookingsByUserUid(
            eq(USER_UID), eq(0), eq(10), eq(null), eq(null), eq(null), eq(null));
  }

  @Test
  void givenStatus_whenGetBookingsByUserUid_thenPassesStatusToService() throws Exception {
    stubUserBookings();

    mockMvc
        .perform(get("/api/v1/admin/bookings/user/{userUid}", USER_UID).param("status", "BOOKED"))
        .andExpect(status().isOk());

    verify(bookingService)
        .getAllBookingsByUserUid(
            eq(USER_UID),
            eq(0),
            eq(10),
            eq(BookingStatusType.BOOKED),
            eq(null),
            eq(null),
            eq(null));
  }

  @Test
  void givenInvalidStatus_whenGetBookingsByUserUid_thenReturns400() throws Exception {
    mockMvc
        .perform(get("/api/v1/admin/bookings/user/{userUid}", USER_UID).param("status", "NOPE"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void givenDateFromAndDateTo_whenGetBookingsByUserUid_thenPassesDatesToService() throws Exception {
    stubUserBookings();
    OffsetDateTime dateFrom = OffsetDateTime.of(2025, 6, 2, 0, 0, 0, 0, ZoneOffset.UTC);
    OffsetDateTime dateTo = OffsetDateTime.of(2025, 6, 9, 0, 0, 0, 0, ZoneOffset.UTC);

    mockMvc
        .perform(
            get("/api/v1/admin/bookings/user/{userUid}", USER_UID)
                .param("dateFrom", dateFrom.toString())
                .param("dateTo", dateTo.toString()))
        .andExpect(status().isOk());

    verify(bookingService)
        .getAllBookingsByUserUid(
            eq(USER_UID), eq(0), eq(10), eq(null), eq(dateFrom), eq(dateTo), eq(null));
  }

  @Test
  void givenOrder_whenGetBookingsByUserUid_thenPassesOrderToService() throws Exception {
    stubUserBookings();

    mockMvc
        .perform(get("/api/v1/admin/bookings/user/{userUid}", USER_UID).param("order", "ASC"))
        .andExpect(status().isOk());

    verify(bookingService)
        .getAllBookingsByUserUid(
            eq(USER_UID), eq(0), eq(10), eq(null), eq(null), eq(null), eq(Sort.Direction.ASC));
  }

  @Test
  void givenLowercaseOrder_whenGetBookingsByUserUid_thenReturns400() throws Exception {
    mockMvc
        .perform(get("/api/v1/admin/bookings/user/{userUid}", USER_UID).param("order", "asc"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void givenAdmin_whenCreateBooking_thenReturns201() throws Exception {
    BookingRequest request =
        new BookingRequest(
            Room.ASTAIRE,
            ClassType.PRIVATE,
            false,
            OffsetDateTime.of(2025, 6, 2, 10, 0, 0, 0, ZoneOffset.UTC),
            OffsetDateTime.of(2025, 6, 2, 11, 0, 0, 0, ZoneOffset.UTC));
    when(userService.getUserByUid(USER_UID)).thenReturn(adminUser);
    when(bookingService.createBooking(any(BookingRequest.class), any(User.class), any(User.class)))
        .thenReturn(bookingWithStatus);
    when(viewFactory.createView(any(BookingWithStatus.class), eq(ViewType.DETAIL)))
        .thenReturn(bookingDetail);

    mockMvc
        .perform(
            post("/api/v1/admin/bookings")
                .param("userUid", USER_UID.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.firstName").value("Ginger"))
        .andExpect(jsonPath("$.lastName").value("Rogers"));
  }

  @Test
  void givenAdmin_whenCancelBooking_thenReturnsChargedFalse() throws Exception {
    when(bookingService.cancelBooking(BOOKING_UID, adminUser)).thenReturn(false);

    mockMvc
        .perform(delete("/api/v1/admin/bookings/{bookingUid}", BOOKING_UID))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.charged").value(false));

    verify(bookingService).cancelBooking(BOOKING_UID, adminUser);
  }

  @Test
  void givenLateCancellation_whenAdminCancelsBooking_thenReturnsChargedTrue() throws Exception {
    when(bookingService.cancelBooking(BOOKING_UID, adminUser)).thenReturn(true);

    mockMvc
        .perform(delete("/api/v1/admin/bookings/{bookingUid}", BOOKING_UID))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.charged").value(true));
  }
}
