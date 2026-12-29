package com.acs.bookingsystem.invoice.repository;

import com.acs.bookingsystem.invoice.entity.Invoice;
import com.acs.bookingsystem.invoice.enums.InvoiceKind;
import java.time.LocalDate;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InvoiceRepository extends JpaRepository<Invoice, Long> {

  Optional<Invoice> findFirstByUserIdOrderByPeriodEndDesc(Long userId);

  boolean existsByUserIdAndPeriodStartAndKind(Long userId, LocalDate periodStart, InvoiceKind kind);
}
