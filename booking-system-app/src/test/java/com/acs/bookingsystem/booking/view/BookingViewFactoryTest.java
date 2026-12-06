package com.acs.bookingsystem.booking.view;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.acs.bookingsystem.booking.BookingWithStatus;
import com.acs.bookingsystem.booking.entity.Booking;
import com.acs.bookingsystem.booking.enums.BookingStatusType;
import com.acs.bookingsystem.booking.view.dto.BookingDetail;
import com.acs.bookingsystem.booking.view.dto.BookingSummary;
import com.acs.bookingsystem.booking.view.dto.BookingView;
import com.acs.bookingsystem.settings.entity.StudioSettings;
import com.acs.bookingsystem.settings.service.StudioSettingsService;
import com.acs.bookingsystem.user.enums.Role;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;

@ExtendWith(MockitoExtension.class)
class BookingViewFactoryTest {

  private static final int WINDOW_HOURS = 24;

  @Mock private BookingMapper mapper;
  @Mock private StudioSettingsService settingsService;
  @Mock private BookingDetail bookingDetail;
  @Mock private BookingSummary bookingSummary;

  private BookingViewFactory factory;

  private BookingWithStatus bookingWithStatus;

  @BeforeEach
  void setup() {
    factory = new BookingViewFactory(mapper, settingsService);
    bookingWithStatus = new BookingWithStatus(new Booking(), BookingStatusType.BOOKED);
  }

  private void givenWindowHours() {
    StudioSettings settings = new StudioSettings();
    settings.setCancellationWindowHours(WINDOW_HOURS);
    when(settingsService.getSettings()).thenReturn(settings);
  }

  @Test
  void givenViewTypeDetail_whenCreateView_thenDelegatesToMapDetail() {
    givenWindowHours();
    when(mapper.mapDetail(any(Booking.class), eq(BookingStatusType.BOOKED), eq(WINDOW_HOURS)))
        .thenReturn(bookingDetail);

    var result = factory.createView(bookingWithStatus, ViewType.DETAIL);

    assertThat(result).isEqualTo(bookingDetail);
    verify(mapper).mapDetail(any(Booking.class), eq(BookingStatusType.BOOKED), eq(WINDOW_HOURS));
  }

  @Test
  void givenViewTypeSummary_whenCreateView_thenDelegatesToMapSummary() {
    when(mapper.mapSummary(any(Booking.class), eq(BookingStatusType.BOOKED)))
        .thenReturn(bookingSummary);

    var result = factory.createView(bookingWithStatus, ViewType.SUMMARY);

    assertThat(result).isEqualTo(bookingSummary);
    verify(mapper).mapSummary(any(Booking.class), eq(BookingStatusType.BOOKED));
  }

  @Test
  void givenRoleAdmin_whenCreateView_thenProducesDetail() {
    givenWindowHours();
    when(mapper.mapDetail(any(Booking.class), eq(BookingStatusType.BOOKED), eq(WINDOW_HOURS)))
        .thenReturn(bookingDetail);

    var result = factory.createView(bookingWithStatus, Role.ROLE_ADMIN);

    assertThat(result).isEqualTo(bookingDetail);
    verify(mapper).mapDetail(any(Booking.class), eq(BookingStatusType.BOOKED), eq(WINDOW_HOURS));
  }

  @Test
  void givenRoleUser_whenCreateView_thenProducesSummary() {
    when(mapper.mapSummary(any(Booking.class), eq(BookingStatusType.BOOKED)))
        .thenReturn(bookingSummary);

    var result = factory.createView(bookingWithStatus, Role.ROLE_USER);

    assertThat(result).isEqualTo(bookingSummary);
    verify(mapper).mapSummary(any(Booking.class), eq(BookingStatusType.BOOKED));
  }

  @Test
  void givenPageOfDetails_whenCreateViews_thenReadsSettingsOnce() {
    givenWindowHours();
    when(mapper.mapDetail(any(Booking.class), eq(BookingStatusType.BOOKED), eq(WINDOW_HOURS)))
        .thenReturn(bookingDetail);
    Page<BookingWithStatus> page =
        new PageImpl<>(List.of(bookingWithStatus, bookingWithStatus, bookingWithStatus));

    Page<BookingView> result = factory.createViews(page, ViewType.DETAIL);

    assertThat(result.getContent()).containsExactly(bookingDetail, bookingDetail, bookingDetail);
    verify(settingsService, times(1)).getSettings();
  }

  @Test
  void givenListForAdmin_whenCreateViews_thenReadsSettingsOnce() {
    givenWindowHours();
    when(mapper.mapDetail(any(Booking.class), eq(BookingStatusType.BOOKED), eq(WINDOW_HOURS)))
        .thenReturn(bookingDetail);

    List<BookingView> result =
        factory.createViews(List.of(bookingWithStatus, bookingWithStatus), Role.ROLE_ADMIN);

    assertThat(result).containsExactly(bookingDetail, bookingDetail);
    verify(settingsService, times(1)).getSettings();
  }

  @Test
  void givenSummaries_whenCreateViews_thenDoesNotReadSettings() {
    when(mapper.mapSummary(any(Booking.class), eq(BookingStatusType.BOOKED)))
        .thenReturn(bookingSummary);

    List<BookingView> result =
        factory.createViews(List.of(bookingWithStatus, bookingWithStatus), Role.ROLE_USER);

    assertThat(result).containsExactly(bookingSummary, bookingSummary);
    verifyNoInteractions(settingsService);
  }
}
