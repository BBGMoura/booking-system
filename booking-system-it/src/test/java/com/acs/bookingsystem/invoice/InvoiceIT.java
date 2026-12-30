package com.acs.bookingsystem.invoice;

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
import com.acs.bookingsystem.invoice.entity.Invoice;
import com.acs.bookingsystem.invoice.enums.InvoiceKind;
import com.acs.bookingsystem.invoice.repository.InvoiceRepository;
import com.acs.bookingsystem.invoice.service.InvoiceBillingService;
import com.acs.bookingsystem.invoice.service.InvoiceService;
import com.acs.bookingsystem.user.entity.User;
import com.acs.bookingsystem.user.enums.Role;
import com.acs.bookingsystem.user.repository.UserRepository;
import com.acs.bookingsystem.user.service.UserService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Bookings here are in January 2026, which is always before the billing run's date, so the tests
 * don't depend on when they run. Every test uses its own people because the database is shared.
 */
class InvoiceIT extends BaseIntegrationTest {

  private static final LocalDate AFTER_JANUARY = LocalDate.of(2026, 2, 1);

  @Autowired private UserRepository userRepository;
  @Autowired private UserService userService;
  @Autowired private BookingRepository bookingRepository;
  @Autowired private BookingStatusRepository bookingStatusRepository;
  @Autowired private DanceClassRepository danceClassRepository;
  @Autowired private InvoiceRepository invoiceRepository;
  @Autowired private InvoiceBillingService billingService;
  @Autowired private InvoiceService invoiceService;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private TransactionTemplate transactionTemplate;

  private User saveUser(Role role) {
    return userRepository.save(
        User.builder()
            .uid(UUID.randomUUID())
            .email(UUID.randomUUID() + "@test.com")
            .role(role)
            .firstName("Fred")
            .lastName("Astaire")
            .locked(false)
            .enabled(true)
            .build());
  }

  private Booking saveBooking(
      User bookedFor, User createdBy, OffsetDateTime from, String price, String cancelledAt) {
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
                .totalPrice(new BigDecimal(price))
                .build());
    status(booking, createdBy, BookingStatusType.BOOKED, from.minusDays(30).toInstant());
    if (cancelledAt != null) {
      status(booking, createdBy, BookingStatusType.CANCELLED, Instant.parse(cancelledAt));
    }
    return booking;
  }

  private void status(Booking booking, User by, BookingStatusType type, Instant createdOn) {
    bookingStatusRepository.save(
        BookingStatus.builder()
            .booking(booking)
            .status(type)
            .createdBy(by)
            .createdOn(createdOn)
            .build());
  }

  private static OffsetDateTime january(int day, int hour) {
    return OffsetDateTime.of(2026, 1, day, hour, 0, 0, 0, ZoneOffset.UTC);
  }

  private List<Invoice> invoicesOf(User user) {
    return invoiceRepository.findAll().stream()
        .filter(i -> i.getUser().getId().equals(user.getId()))
        .toList();
  }

  private int chargeCount(Invoice invoice) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM invoice_charge WHERE invoice_id = ?", Integer.class, invoice.getId());
  }

  @Test
  void aFullMonthMakesOneInvoiceWithTheRightCharges() {
    User fred = saveUser(Role.ROLE_USER);
    User admin = saveUser(Role.ROLE_ADMIN);
    saveBooking(fred, fred, january(5, 10), "20.00", null);
    saveBooking(fred, fred, january(31, 23), "15.50", null);
    saveBooking(fred, fred, january(10, 10), "20.00", "2026-01-10T08:00:00Z");
    saveBooking(fred, fred, january(12, 10), "20.00", "2026-01-01T08:00:00Z");
    saveBooking(fred, fred, january(14, 10), "0.00", null);
    saveBooking(null, admin, january(6, 10), "0.00", null);
    User quiet = saveUser(Role.ROLE_USER);

    billingService.run(AFTER_JANUARY);

    List<Invoice> invoices = invoicesOf(fred);
    assertThat(invoices).hasSize(1);
    Invoice invoice = invoices.getFirst();
    assertThat(invoice.getKind()).isEqualTo(InvoiceKind.MONTHLY);
    assertThat(invoice.getPeriodStart()).isEqualTo(LocalDate.of(2026, 1, 5));
    assertThat(invoice.getPeriodEnd()).isEqualTo(LocalDate.of(2026, 1, 31));
    assertThat(chargeCount(invoice)).isEqualTo(3);
    assertThat(invoice.getTotal()).isEqualByComparingTo("55.50");
    assertThat(invoice.getNumber()).matches("ACS-\\d{4}-\\d{4}");
    assertThat(invoice.getDueDate()).isEqualTo(invoice.getIssuedAt().toLocalDate().plusDays(14));
    assertThat(invoicesOf(admin)).isEmpty();
    assertThat(invoicesOf(quiet)).isEmpty();
  }

  @Test
  void runningTwiceDoesNotMakeASecondInvoice() {
    User fred = saveUser(Role.ROLE_USER);
    saveBooking(fred, fred, january(5, 10), "20.00", null);

    billingService.run(AFTER_JANUARY);
    int secondRun = billingService.run(AFTER_JANUARY);

    assertThat(invoicesOf(fred)).hasSize(1);
    assertThat(secondRun).isZero();
  }

  @Test
  void disablingMakesAFinalInvoiceThatTheNextMonthlyRunDoesNotRepeat() {
    User fred = saveUser(Role.ROLE_USER);
    saveBooking(fred, fred, january(5, 10), "20.00", null);
    OffsetDateTime soon =
        OffsetDateTime.now(ZoneOffset.UTC).plusHours(2).truncatedTo(ChronoUnit.MINUTES);
    Booking late = saveBooking(fred, fred, soon, "30.00", null);
    OffsetDateTime later = soon.plusDays(5);
    saveBooking(fred, fred, later, "40.00", null);

    userService.disableUser(fred);

    List<Invoice> invoices = invoicesOf(fred);
    assertThat(invoices).hasSize(1);
    Invoice fin = invoices.getFirst();
    assertThat(fin.getKind()).isEqualTo(InvoiceKind.FINAL);
    assertThat(fin.getPeriodStart()).isEqualTo(LocalDate.of(2026, 1, 5));
    assertThat(chargeCount(fin)).isEqualTo(2);
    assertThat(fin.getTotal()).isEqualByComparingTo("50.00");
    assertThat(
            jdbc.queryForObject(
                "SELECT kind FROM invoice_charge WHERE booking_id = ?", String.class, late.getId()))
        .isEqualTo("LATE_CANCELLATION");

    billingService.run(fin.getPeriodEnd().plusDays(1));

    assertThat(invoicesOf(fred)).hasSize(1);
  }

  @Test
  void disablingSomeoneWhoOwesNothingMakesNoInvoice() {
    User fred = saveUser(Role.ROLE_USER);
    saveBooking(fred, fred, OffsetDateTime.now(ZoneOffset.UTC).plusDays(5), "20.00", null);

    userService.disableUser(fred);

    assertThat(invoicesOf(fred)).isEmpty();
    assertThat(userRepository.findById(fred.getId()).orElseThrow().isEnabled()).isFalse();
  }

  @Test
  void aBookingCanOnlyBeChargedOnce() {
    User fred = saveUser(Role.ROLE_USER);
    Booking booking = saveBooking(fred, fred, january(5, 10), "20.00", null);
    billingService.run(AFTER_JANUARY);
    Long invoiceId = invoicesOf(fred).getFirst().getId();

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                transactionTemplate.executeWithoutResult(
                    s ->
                        jdbc.update(
                            "INSERT INTO invoice_charge (invoice_id, booking_id, kind, amount) "
                                + "VALUES (?, ?, 'SESSION', 1)",
                            invoiceId,
                            booking.getId())))
        .hasMessageContaining("uq_invoice_charge_booking");
  }

  @Test
  void concurrentInvoicesGetDistinctNumbersWithNoGaps() throws Exception {
    int people = 8;
    List<User> users = new ArrayList<>();
    for (int i = 0; i < people; i++) {
      User fred = saveUser(Role.ROLE_USER);
      saveBooking(fred, fred, january(5, 10), "20.00", null);
      users.add(fred);
    }
    ExecutorService pool = Executors.newFixedThreadPool(people);
    try {
      CountDownLatch start = new CountDownLatch(1);
      List<Future<Boolean>> results = new ArrayList<>();
      for (User fred : users) {
        results.add(
            pool.submit(
                () -> {
                  start.await();
                  return transactionTemplate.execute(
                      s -> invoiceService.issueMonthlyInvoice(fred, AFTER_JANUARY).isPresent());
                }));
      }
      start.countDown();
      for (Future<Boolean> result : results) {
        assertThat(result.get()).isTrue();
      }
    } finally {
      pool.shutdownNow();
    }

    List<Integer> numbers =
        users.stream()
            .map(u -> invoicesOf(u).getFirst().getNumber())
            .map(n -> Integer.parseInt(n.substring(n.lastIndexOf('-') + 1)))
            .sorted()
            .toList();
    assertThat(numbers).doesNotHaveDuplicates();
    assertThat(numbers.getLast() - numbers.getFirst()).isEqualTo(people - 1);
  }

  @Test
  void aBookingAddedToAnInvoicedMonthGoesOnTheNextInvoice() {
    User fred = saveUser(Role.ROLE_USER);
    saveBooking(fred, fred, january(5, 10), "20.00", null);
    saveBooking(fred, fred, january(12, 10), "20.00", "2026-01-01T08:00:00Z");
    billingService.run(AFTER_JANUARY);
    saveBooking(fred, fred, january(20, 10), "15.00", null);

    billingService.run(LocalDate.of(2026, 3, 1));
    billingService.run(LocalDate.of(2026, 4, 1));

    List<Invoice> invoices = invoicesOf(fred);
    assertThat(invoices)
        .extracting(i -> i.getTotal().toPlainString())
        .containsExactlyInAnyOrder("20.00", "15.00");
  }

  @Test
  void aBookingMadeAfterReenablingOnTheSameDayGoesOnTheNextInvoice() {
    User fred = saveUser(Role.ROLE_USER);
    saveBooking(fred, fred, january(5, 10), "20.00", null);
    userService.disableUser(fred);
    Invoice fin = invoicesOf(fred).getFirst();
    OffsetDateTime sameDay = fin.getPeriodEnd().atTime(12, 0).atOffset(ZoneOffset.UTC);
    saveBooking(fred, fred, sameDay, "15.00", null);

    billingService.run(fin.getPeriodEnd().plusDays(2));

    assertThat(invoicesOf(fred))
        .extracting(i -> i.getKind() + " " + i.getTotal().toPlainString())
        .containsExactlyInAnyOrder("FINAL 20.00", "MONTHLY 15.00");
  }

  @Test
  void disablingDuringASessionKeepsTheSessionAndChargesIt() {
    User fred = saveUser(Role.ROLE_USER);
    OffsetDateTime started =
        OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(30).truncatedTo(ChronoUnit.MINUTES);
    Booking inProgress = saveBooking(fred, fred, started, "20.00", null);

    userService.disableUser(fred);

    assertThat(bookingStatusRepository.findLatestStatusByBookingId(inProgress.getId()))
        .contains(BookingStatusType.BOOKED);
    assertThat(invoicesOf(fred))
        .singleElement()
        .satisfies(
            i -> {
              assertThat(i.getKind()).isEqualTo(InvoiceKind.FINAL);
              assertThat(i.getTotal()).isEqualByComparingTo("20.00");
            });
  }
}
