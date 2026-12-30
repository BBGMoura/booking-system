package com.acs.bookingsystem.invoice.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.acs.bookingsystem.booking.entity.Booking;
import com.acs.bookingsystem.booking.entity.BookingStatus;
import com.acs.bookingsystem.booking.enums.BookingStatusType;
import com.acs.bookingsystem.booking.repository.BookingRepository;
import com.acs.bookingsystem.booking.repository.BookingStatusRepository;
import com.acs.bookingsystem.invoice.entity.Invoice;
import com.acs.bookingsystem.invoice.entity.InvoiceCharge;
import com.acs.bookingsystem.invoice.enums.InvoiceChargeKind;
import com.acs.bookingsystem.invoice.enums.InvoiceKind;
import com.acs.bookingsystem.invoice.event.InvoiceIssuedEvent;
import com.acs.bookingsystem.invoice.repository.InvoiceChargeRepository;
import com.acs.bookingsystem.invoice.repository.InvoiceNumberRepository;
import com.acs.bookingsystem.invoice.repository.InvoiceRepository;
import com.acs.bookingsystem.settings.entity.StudioSettings;
import com.acs.bookingsystem.settings.service.StudioSettingsService;
import com.acs.bookingsystem.user.entity.User;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class InvoiceServiceTest {

  private static final Instant NOW = Instant.parse("2027-02-01T02:00:00Z");

  @Mock private InvoiceRepository invoiceRepository;
  @Mock private InvoiceChargeRepository invoiceChargeRepository;
  @Mock private InvoiceNumberRepository invoiceNumberRepository;
  @Mock private BookingRepository bookingRepository;
  @Mock private BookingStatusRepository bookingStatusRepository;
  @Mock private StudioSettingsService settingsService;
  @Mock private ApplicationEventPublisher eventPublisher;

  private InvoiceService service;
  private final User user = User.builder().id(7L).uid(UUID.randomUUID()).build();

  @BeforeEach
  void setUp() {
    StudioSettings settings = new StudioSettings();
    settings.setCancellationWindowHours(24);
    settings.setPaymentDueDays(14);
    settings.setInvoicePrefix("ACS");
    org.mockito.Mockito.lenient().when(settingsService.getSettings()).thenReturn(settings);
    org.mockito.Mockito.lenient()
        .when(invoiceRepository.save(any(Invoice.class)))
        .thenAnswer(i -> i.getArgument(0));
    org.mockito.Mockito.lenient().when(invoiceNumberRepository.next(2027)).thenReturn(1);
    service =
        new InvoiceService(
            invoiceRepository,
            invoiceChargeRepository,
            invoiceNumberRepository,
            bookingRepository,
            bookingStatusRepository,
            settingsService,
            eventPublisher,
            Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private Booking booking(long id, String bookedFrom, String price) {
    OffsetDateTime from = OffsetDateTime.parse(bookedFrom);
    return Booking.builder()
        .id(id)
        .bookedFor(user)
        .bookedFrom(from)
        .bookedTo(from.plusHours(1))
        .totalPrice(new BigDecimal(price))
        .build();
  }

  private void status(Booking booking, BookingStatusType type, String createdOn) {
    when(bookingStatusRepository.findLatestByBookingId(booking.getId()))
        .thenReturn(
            Optional.of(
                BookingStatus.builder()
                    .booking(booking)
                    .status(type)
                    .createdOn(Instant.parse(createdOn))
                    .build()));
  }

  private void bookingsInPeriod(Booking... bookings) {
    when(bookingRepository.findUnchargedStartingBefore(eq(7L), any()))
        .thenReturn(List.of(bookings));
  }

  @SuppressWarnings("unchecked")
  private List<InvoiceCharge> savedCharges() {
    ArgumentCaptor<List<InvoiceCharge>> captor = ArgumentCaptor.forClass(List.class);
    verify(invoiceChargeRepository).saveAll(captor.capture());
    return captor.getValue();
  }

  @Test
  void aBookingAt2330OnThe31stIsLookedUpInJanuary() {
    bookingsInPeriod();

    service.buildInvoice(user, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 31));

    verify(bookingRepository)
        .findUnchargedStartingBefore(7L, OffsetDateTime.parse("2027-02-01T00:00:00Z"));
  }

  @Test
  void theStudiosDayFollowsLocalTimeInSummer() {
    bookingsInPeriod();

    service.buildInvoice(user, LocalDate.of(2027, 6, 1), LocalDate.of(2027, 6, 30));

    verify(bookingRepository)
        .findUnchargedStartingBefore(
            eq(7L), argThat(t -> t.toInstant().equals(Instant.parse("2027-06-30T23:00:00Z"))));
  }

  @Test
  void aBookingThatWasNotCancelledIsASessionCharge() {
    Booking b = booking(1, "2027-01-31T23:30:00Z", "20.00");
    bookingsInPeriod(b);
    status(b, BookingStatusType.BOOKED, "2027-01-01T10:00:00Z");

    Optional<Invoice> invoice =
        service.buildInvoice(user, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 31));

    assertThat(invoice).isPresent();
    assertThat(savedCharges())
        .singleElement()
        .satisfies(
            c -> {
              assertThat(c.getKind()).isEqualTo(InvoiceChargeKind.SESSION);
              assertThat(c.getAmount()).isEqualByComparingTo("20.00");
            });
  }

  @Test
  void aBookingCancelledInTimeIsNotCharged() {
    Booking b = booking(1, "2027-01-20T10:00:00Z", "20.00");
    bookingsInPeriod(b);
    status(b, BookingStatusType.CANCELLED, "2027-01-10T10:00:00Z");

    Optional<Invoice> invoice =
        service.buildInvoice(user, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 31));

    assertThat(invoice).isEmpty();
    verify(invoiceRepository, org.mockito.Mockito.never()).save(any());
  }

  @Test
  void aLateCancellationIsCharged() {
    Booking b = booking(1, "2027-01-20T10:00:00Z", "20.00");
    bookingsInPeriod(b);
    status(b, BookingStatusType.CANCELLED, "2027-01-20T01:00:00Z");

    service.buildInvoice(user, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 31));

    assertThat(savedCharges())
        .singleElement()
        .satisfies(c -> assertThat(c.getKind()).isEqualTo(InvoiceChargeKind.LATE_CANCELLATION));
  }

  @Test
  void theTotalIsTheSumOfTheChargesAndTheInvoiceDetailsAreFilledIn() {
    Booking a = booking(1, "2027-01-05T10:00:00Z", "20.00");
    Booking b = booking(2, "2027-01-06T10:00:00Z", "12.50");
    Booking late = booking(3, "2027-01-07T10:00:00Z", "30.25");
    Booking free = booking(4, "2027-01-08T10:00:00Z", "5.00");
    bookingsInPeriod(a, b, late, free);
    status(a, BookingStatusType.BOOKED, "2027-01-01T10:00:00Z");
    status(b, BookingStatusType.BOOKED, "2027-01-01T10:00:00Z");
    status(late, BookingStatusType.CANCELLED, "2027-01-07T08:00:00Z");
    status(free, BookingStatusType.CANCELLED, "2027-01-01T10:00:00Z");

    Invoice invoice =
        service.buildInvoice(user, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 31)).get();

    assertThat(savedCharges()).hasSize(3);
    assertThat(invoice.getTotal()).isEqualByComparingTo("62.75");
    assertThat(invoice.getNumber()).isEqualTo("ACS-2027-0001");
    assertThat(invoice.getKind()).isEqualTo(InvoiceKind.MONTHLY);
    assertThat(invoice.getDueDate()).isEqualTo(LocalDate.of(2027, 2, 15));
    assertThat(invoice.getPeriodStart()).isEqualTo(LocalDate.of(2027, 1, 1));
    assertThat(invoice.getPeriodEnd()).isEqualTo(LocalDate.of(2027, 1, 31));
    verify(eventPublisher).publishEvent(any(InvoiceIssuedEvent.class));
  }

  @Test
  void theNumberRestartsAtOneInANewYear() {
    Booking b = booking(1, "2027-12-05T10:00:00Z", "20.00");
    bookingsInPeriod(b);
    status(b, BookingStatusType.BOOKED, "2027-12-01T10:00:00Z");
    when(invoiceNumberRepository.next(2028)).thenReturn(1);
    service =
        new InvoiceService(
            invoiceRepository,
            invoiceChargeRepository,
            invoiceNumberRepository,
            bookingRepository,
            bookingStatusRepository,
            settingsService,
            eventPublisher,
            Clock.fixed(Instant.parse("2028-01-01T02:00:00Z"), ZoneOffset.UTC));

    Invoice invoice =
        service.buildInvoice(user, LocalDate.of(2027, 12, 1), LocalDate.of(2027, 12, 31)).get();

    assertThat(invoice.getNumber()).isEqualTo("ACS-2028-0001");
  }

  @Test
  void theMonthlyPeriodStartsTheDayAfterTheLastInvoiceAndEndsTheDayBeforeBillingDay() {
    lastInvoice(LocalDate.of(2027, 1, 14), "2027-01-15T02:00:00Z");
    Booking b = booking(1, "2027-01-20T10:00:00Z", "20.00");
    bookingsInPeriod(b);
    status(b, BookingStatusType.BOOKED, "2027-01-01T10:00:00Z");

    Invoice invoice = service.issueMonthlyInvoice(user, LocalDate.of(2027, 2, 15)).get();

    verify(bookingRepository)
        .findUnchargedStartingBefore(7L, OffsetDateTime.parse("2027-02-15T00:00:00Z"));
    assertThat(invoice.getPeriodStart()).isEqualTo(LocalDate.of(2027, 1, 15));
    assertThat(invoice.getPeriodEnd()).isEqualTo(LocalDate.of(2027, 2, 14));
  }

  @Test
  void aFirstInvoiceStartsOnTheDayOfTheFirstBooking() {
    when(invoiceRepository.findFirstByUserIdOrderByPeriodEndDesc(7L)).thenReturn(Optional.empty());
    when(bookingRepository.findFirstBookedFrom(7L))
        .thenReturn(Optional.of(OffsetDateTime.parse("2027-01-10T18:00:00Z")));
    Booking b = booking(1, "2027-01-10T18:00:00Z", "20.00");
    bookingsInPeriod(b);
    status(b, BookingStatusType.BOOKED, "2027-01-01T10:00:00Z");

    Invoice invoice = service.issueMonthlyInvoice(user, LocalDate.of(2027, 2, 15)).get();

    verify(bookingRepository)
        .findUnchargedStartingBefore(7L, OffsetDateTime.parse("2027-02-15T00:00:00Z"));
    assertThat(invoice.getPeriodStart()).isEqualTo(LocalDate.of(2027, 1, 10));
    assertThat(invoice.getPeriodEnd()).isEqualTo(LocalDate.of(2027, 2, 14));
  }

  @Test
  void nothingIsMadeWhenThePeriodIsAlreadyInvoiced() {
    Invoice last = Invoice.builder().periodEnd(LocalDate.of(2027, 1, 31)).build();
    when(invoiceRepository.findFirstByUserIdOrderByPeriodEndDesc(7L)).thenReturn(Optional.of(last));

    assertThat(service.issueMonthlyInvoice(user, LocalDate.of(2027, 2, 1))).isEmpty();

    verify(bookingRepository, org.mockito.Mockito.never())
        .findUnchargedStartingBefore(any(), any());
  }

  @Test
  void nothingIsMadeForSomeoneWithNoBookings() {
    when(invoiceRepository.findFirstByUserIdOrderByPeriodEndDesc(7L)).thenReturn(Optional.empty());
    when(bookingRepository.findFirstBookedFrom(7L)).thenReturn(Optional.empty());

    assertThat(service.issueMonthlyInvoice(user, LocalDate.of(2027, 2, 1))).isEmpty();
    assertThat(service.issueFinalInvoice(user)).isEmpty();
  }

  @Test
  void theFinalInvoiceRunsToTodayAndIncludesLaterBookingsThatWereCancelledLate() {
    lastInvoice(LocalDate.of(2027, 1, 14), "2027-01-15T02:00:00Z");
    Booking upcoming = booking(1, "2027-02-01T12:00:00Z", "20.00");
    when(bookingRepository.findUncharged(7L)).thenReturn(List.of(upcoming));
    status(upcoming, BookingStatusType.CANCELLED, "2027-02-01T02:00:00Z");

    Invoice invoice = service.issueFinalInvoice(user).get();

    assertThat(invoice.getKind()).isEqualTo(InvoiceKind.FINAL);
    assertThat(invoice.getPeriodStart()).isEqualTo(LocalDate.of(2027, 1, 15));
    assertThat(invoice.getPeriodEnd()).isEqualTo(LocalDate.of(2027, 2, 1));
    assertThat(invoice.getTotal()).isEqualByComparingTo("20.00");
  }

  @Test
  void aFinalInvoiceIsNotMadeTwiceForTheSamePeriodStart() {
    lastInvoice(LocalDate.of(2027, 1, 14), "2027-01-15T02:00:00Z");
    when(invoiceRepository.existsByUserIdAndPeriodStartAndKind(
            7L, LocalDate.of(2027, 1, 15), InvoiceKind.FINAL))
        .thenReturn(true);

    assertThat(service.issueFinalInvoice(user)).isEmpty();
  }

  private void lastInvoice(LocalDate periodEnd, String issuedAt) {
    when(invoiceRepository.findFirstByUserIdOrderByPeriodEndDesc(7L))
        .thenReturn(
            Optional.of(
                Invoice.builder()
                    .periodEnd(periodEnd)
                    .issuedAt(OffsetDateTime.parse(issuedAt))
                    .build()));
  }

  @Test
  void aSessionFromBeforeThePeriodThatWasNeverChargedIsPickedUp() {
    lastInvoice(LocalDate.of(2026, 12, 31), "2027-01-01T02:00:00Z");
    Booking backdated = booking(1, "2026-12-20T10:00:00Z", "20.00");
    bookingsInPeriod(backdated);
    status(backdated, BookingStatusType.BOOKED, "2027-01-05T10:00:00Z");

    Invoice invoice = service.issueMonthlyInvoice(user, LocalDate.of(2027, 2, 1)).get();

    assertThat(savedCharges())
        .singleElement()
        .satisfies(c -> assertThat(c.getKind()).isEqualTo(InvoiceChargeKind.SESSION));
    assertThat(invoice.getPeriodStart()).isEqualTo(LocalDate.of(2027, 1, 1));
  }

  @Test
  void raisingTheWindowDoesNotChargeACancellationAnEarlierInvoiceLetGo() {
    settingsService.getSettings().setCancellationWindowHours(48);
    lastInvoice(LocalDate.of(2026, 12, 31), "2027-01-01T02:00:00Z");
    Booking old = booking(1, "2026-12-20T10:00:00Z", "20.00");
    bookingsInPeriod(old);
    status(old, BookingStatusType.CANCELLED, "2026-12-18T22:00:00Z");

    assertThat(service.issueMonthlyInvoice(user, LocalDate.of(2027, 2, 1))).isEmpty();
  }

  @Test
  void aLateCancellationMadeAfterAFinalInvoiceOnTheSameDayIsPickedUp() {
    lastInvoice(LocalDate.of(2027, 1, 15), "2027-01-15T10:00:00Z");
    Booking rebooked = booking(1, "2027-01-15T18:00:00Z", "20.00");
    bookingsInPeriod(rebooked);
    status(rebooked, BookingStatusType.CANCELLED, "2027-01-15T12:00:00Z");

    service.issueMonthlyInvoice(user, LocalDate.of(2027, 2, 1));

    assertThat(savedCharges())
        .singleElement()
        .satisfies(c -> assertThat(c.getKind()).isEqualTo(InvoiceChargeKind.LATE_CANCELLATION));
  }
}
