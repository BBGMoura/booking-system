package com.acs.bookingsystem.invoice.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class InvoiceNumberRepository {

  @PersistenceContext private EntityManager entityManager;

  /**
   * Takes the next number for the year. The upsert locks the year's row until the caller's
   * transaction ends, so concurrent invoices queue up, and a rollback hands the number back.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public int next(int year) {
    Number next =
        (Number)
            entityManager
                .createNativeQuery(
                    "INSERT INTO invoice_number_sequence (year, last_number) VALUES (:year, 1) "
                        + "ON CONFLICT (year) DO UPDATE "
                        + "SET last_number = invoice_number_sequence.last_number + 1 "
                        + "RETURNING last_number")
                .setParameter("year", year)
                .getSingleResult();
    return next.intValue();
  }
}
