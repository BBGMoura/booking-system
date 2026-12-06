package com.acs.bookingsystem.booking.view;

import static com.acs.bookingsystem.booking.view.ViewType.DETAIL;
import static com.acs.bookingsystem.booking.view.ViewType.SUMMARY;
import static com.acs.bookingsystem.user.enums.Role.ROLE_ADMIN;
import static com.acs.bookingsystem.user.enums.Role.ROLE_USER;

import com.acs.bookingsystem.booking.BookingWithStatus;
import com.acs.bookingsystem.booking.view.dto.BookingView;
import com.acs.bookingsystem.settings.service.StudioSettingsService;
import com.acs.bookingsystem.user.enums.Role;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class BookingViewFactory {

  private final BookingMapper mapper;
  private final StudioSettingsService settingsService;
  private final Map<Role, ViewType> roleViewTypes =
      new EnumMap<>(Map.of(ROLE_USER, SUMMARY, ROLE_ADMIN, DETAIL));

  public BookingView createView(BookingWithStatus bookingWithStatus, ViewType viewType) {
    return createView(bookingWithStatus, viewType, windowHoursFor(viewType));
  }

  public BookingView createView(BookingWithStatus bookingWithStatus, Role role) {
    return createView(bookingWithStatus, roleViewTypes.get(role));
  }

  /** Reads the settings at most once for the whole page. */
  public Page<BookingView> createViews(Page<BookingWithStatus> bookings, ViewType viewType) {
    int windowHours = windowHoursFor(viewType);
    return bookings.map(b -> createView(b, viewType, windowHours));
  }

  /** Reads the settings at most once for the whole list. */
  public List<BookingView> createViews(List<BookingWithStatus> bookings, Role role) {
    ViewType viewType = roleViewTypes.get(role);
    int windowHours = windowHoursFor(viewType);
    return bookings.stream().map(b -> createView(b, viewType, windowHours)).toList();
  }

  private BookingView createView(
      BookingWithStatus bookingWithStatus, ViewType viewType, int windowHours) {
    return switch (viewType) {
      case DETAIL ->
          mapper.mapDetail(bookingWithStatus.booking(), bookingWithStatus.status(), windowHours);
      case SUMMARY -> mapper.mapSummary(bookingWithStatus.booking(), bookingWithStatus.status());
    };
  }

  /** Summaries don't show the window, so they don't need the settings read at all. */
  private int windowHoursFor(ViewType viewType) {
    return viewType == DETAIL ? settingsService.getSettings().getCancellationWindowHours() : 0;
  }
}
