package com.acs.bookingsystem.invoice.repository;

import com.acs.bookingsystem.invoice.entity.InvoiceCharge;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InvoiceChargeRepository extends JpaRepository<InvoiceCharge, Long> {}
