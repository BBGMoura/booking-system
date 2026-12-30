package com.acs.bookingsystem.recurring.repository;

import com.acs.bookingsystem.recurring.entity.RecurringBooking;
import java.time.OffsetDateTime;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RecurringBookingRepository extends JpaRepository<RecurringBooking, Long> {

  /**
   * Counts recurring bookings with at least one booking that is still to come and not cancelled.
   */
  @Query(
      "SELECT COUNT(rb) FROM RecurringBooking rb "
          + "WHERE rb.bookedFor.id = :userId "
          + "AND EXISTS (SELECT b FROM Booking b WHERE b.recurringBooking = rb "
          + "AND b.bookedTo > :now "
          + "AND (SELECT bs.status FROM BookingStatus bs WHERE bs.booking = b ORDER BY bs.createdOn DESC LIMIT 1) = 'BOOKED')")
  long countActiveByBookedForId(@Param("userId") Long userId, @Param("now") OffsetDateTime now);
}
