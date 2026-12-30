package com.acs.bookingsystem.invoice.service;

import com.acs.bookingsystem.user.entity.User;
import com.acs.bookingsystem.user.repository.UserRepository;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@Slf4j
public class InvoiceBillingService {

  private final UserRepository userRepository;
  private final InvoiceService invoiceService;
  private final PlatformTransactionManager transactionManager;

  /**
   * Invoices everyone for the period ending the day before {@code until}. Each person gets their
   * own transaction so one failure leaves the others alone. A person who already has that period is
   * skipped, which also covers two instances running at once: the loser hits the unique constraint
   * and rolls back.
   *
   * @return how many invoices were made
   */
  public int run(LocalDate until) {
    TransactionTemplate transaction = new TransactionTemplate(transactionManager);
    int made = 0;
    for (User user : userRepository.findAll()) {
      try {
        Boolean issued =
            transaction.execute(
                status -> invoiceService.issueMonthlyInvoice(user, until).isPresent());
        if (Boolean.TRUE.equals(issued)) {
          made++;
        }
      } catch (RuntimeException e) {
        log.error("Could not make the invoice for user {}", user.getUid(), e);
      }
    }
    log.info("Made {} invoices for periods ending before {}", made, until);
    return made;
  }
}
