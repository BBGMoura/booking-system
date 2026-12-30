package com.acs.bookingsystem.invoice.service;

import com.acs.bookingsystem.booking.LateCancellationRule;
import com.acs.bookingsystem.booking.entity.Booking;
import com.acs.bookingsystem.booking.entity.BookingStatus;
import com.acs.bookingsystem.booking.enums.BookingStatusType;
import com.acs.bookingsystem.booking.repository.BookingRepository;
import com.acs.bookingsystem.booking.repository.BookingStatusRepository;
import com.acs.bookingsystem.common.config.StudioTime;
import com.acs.bookingsystem.invoice.entity.Invoice;
import com.acs.bookingsystem.invoice.entity.InvoiceCharge;
import com.acs.bookingsystem.invoice.enums.InvoiceChargeKind;
import com.acs.bookingsystem.invoice.enums.InvoiceKind;
import com.acs.bookingsystem.invoice.enums.InvoiceStatus;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@RequiredArgsConstructor
public class InvoiceService {

  private final InvoiceRepository invoiceRepository;
  private final InvoiceChargeRepository invoiceChargeRepository;
  private final InvoiceNumberRepository invoiceNumberRepository;
  private final BookingRepository bookingRepository;
  private final BookingStatusRepository bookingStatusRepository;
  private final StudioSettingsService settingsService;
  private final ApplicationEventPublisher eventPublisher;
  private final Clock clock;

  /**
   * Bills a person's monthly invoice for the period that ends the day before {@code until}, or
   * nothing if no period is due or nothing is owed.
   */
  @Transactional
  public Optional<Invoice> issueMonthlyInvoice(User user, LocalDate until) {
    LocalDate periodEnd = until.minusDays(1);
    return nextPeriodStart(user)
        .filter(start -> !start.isAfter(periodEnd))
        .flatMap(start -> buildInvoice(user, start, periodEnd));
  }

  /** Bills everything not yet invoiced when an account is disabled. */
  @Transactional
  public Optional<Invoice> issueFinalInvoice(User user) {
    LocalDate today = LocalDate.now(clock.withZone(StudioTime.ZONE));
    // A booking can start after today (it was cancelled late), and a first booking can be in the
    // future, so the period is allowed to start no later than today.
    LocalDate start = nextPeriodStart(user).map(s -> s.isAfter(today) ? today : s).orElse(null);
    if (start == null
        || invoiceRepository.existsByUserIdAndPeriodStartAndKind(
            user.getId(), start, InvoiceKind.FINAL)) {
      return Optional.empty();
    }
    return createInvoice(
        user, start, today, InvoiceKind.FINAL, bookingRepository.findUncharged(user.getId()));
  }

  /**
   * Makes one monthly charge for every booking for {@code user} that started by the end of the
   * period and is not already charged. That includes bookings from before the period that no
   * earlier invoice could have seen, such as one added after its month was invoiced. Returns empty
   * when nothing is owed.
   */
  @Transactional
  public Optional<Invoice> buildInvoice(User user, LocalDate periodStart, LocalDate periodEnd) {
    List<Booking> bookings =
        bookingRepository.findUnchargedStartingBefore(
            user.getId(), startOfDay(periodEnd.plusDays(1)));
    return createInvoice(user, periodStart, periodEnd, InvoiceKind.MONTHLY, bookings);
  }

  /** The day after the last invoice, or the day of the first booking if there is none. */
  Optional<LocalDate> nextPeriodStart(User user) {
    return invoiceRepository
        .findFirstByUserIdOrderByPeriodEndDesc(user.getId())
        .map(last -> last.getPeriodEnd().plusDays(1))
        .or(
            () ->
                bookingRepository
                    .findFirstBookedFrom(user.getId())
                    .map(first -> first.atZoneSameInstant(StudioTime.ZONE).toLocalDate()));
  }

  private Optional<Invoice> createInvoice(
      User user,
      LocalDate periodStart,
      LocalDate periodEnd,
      InvoiceKind kind,
      List<Booking> bookings) {
    StudioSettings settings = settingsService.getSettings();
    OffsetDateTime periodStartsAt = startOfDay(periodStart);
    Instant lastIssuedAt =
        invoiceRepository
            .findFirstByUserIdOrderByPeriodEndDesc(user.getId())
            .map(last -> last.getIssuedAt().toInstant())
            .orElse(Instant.MIN);
    List<InvoiceCharge> charges = new ArrayList<>();
    for (Booking booking : bookings) {
      Instant alreadyJudgedUntil =
          booking.getBookedFrom().isBefore(periodStartsAt) ? lastIssuedAt : Instant.MIN;
      chargeKind(booking, settings.getCancellationWindowHours(), alreadyJudgedUntil)
          .ifPresent(
              chargeKind ->
                  charges.add(
                      InvoiceCharge.builder()
                          .booking(booking)
                          .kind(chargeKind)
                          .amount(booking.getTotalPrice())
                          .build()));
    }
    if (charges.isEmpty()) {
      return Optional.empty();
    }

    OffsetDateTime issuedAt = OffsetDateTime.now(clock);
    LocalDate issueDate = issuedAt.atZoneSameInstant(StudioTime.ZONE).toLocalDate();
    BigDecimal total =
        charges.stream().map(InvoiceCharge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    Invoice invoice =
        invoiceRepository.save(
            Invoice.builder()
                .number(nextNumber(settings.getInvoicePrefix(), issueDate.getYear()))
                .user(user)
                .periodStart(periodStart)
                .periodEnd(periodEnd)
                .kind(kind)
                .total(total)
                .issuedAt(issuedAt)
                .dueDate(issueDate.plusDays(settings.getPaymentDueDays()))
                .status(InvoiceStatus.OUTSTANDING)
                .build());
    charges.forEach(charge -> charge.setInvoice(invoice));
    invoiceChargeRepository.saveAll(charges);
    publishAfterCommit(invoice);
    return Optional.of(invoice);
  }

  /**
   * @param alreadyJudgedUntil cancellations up to this moment were weighed by an earlier invoice.
   *     They stay free even if the window has been made longer since.
   */
  private Optional<InvoiceChargeKind> chargeKind(
      Booking booking, int windowHours, Instant alreadyJudgedUntil) {
    Optional<BookingStatus> latest = bookingStatusRepository.findLatestByBookingId(booking.getId());
    if (latest.isEmpty() || latest.get().getStatus() != BookingStatusType.CANCELLED) {
      return Optional.of(InvoiceChargeKind.SESSION);
    }
    // The cancellation time is the CANCELLED row's, as it was when the cancel was made.
    Instant cancelledAt = latest.get().getCreatedOn();
    boolean late =
        cancelledAt.isAfter(alreadyJudgedUntil)
            && LateCancellationRule.isLate(
                booking.getBookedFrom().toInstant(), cancelledAt, windowHours);
    return late ? Optional.of(InvoiceChargeKind.LATE_CANCELLATION) : Optional.empty();
  }

  private String nextNumber(String prefix, int year) {
    return "%s-%d-%04d".formatted(prefix, year, invoiceNumberRepository.next(year));
  }

  private static OffsetDateTime startOfDay(LocalDate date) {
    return date.atStartOfDay(StudioTime.ZONE).toOffsetDateTime();
  }

  private void publishAfterCommit(Invoice invoice) {
    InvoiceIssuedEvent event =
        new InvoiceIssuedEvent(this, invoice.getUid(), invoice.getUser().getUid());
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      eventPublisher.publishEvent(event);
      return;
    }
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            eventPublisher.publishEvent(event);
          }
        });
  }
}
