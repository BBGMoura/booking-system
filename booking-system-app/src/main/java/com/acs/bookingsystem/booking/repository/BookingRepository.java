package com.acs.bookingsystem.booking.repository;

import com.acs.bookingsystem.booking.entity.Booking;
import com.acs.bookingsystem.booking.enums.Room;
import jakarta.persistence.LockModeType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BookingRepository
    extends JpaRepository<Booking, Long>, JpaSpecificationExecutor<Booking> {

  // A room's schedule spans many bookers and the detail view reads each booker's name, so the user
  // is fetched here rather than with a follow-up select per booker. It is a LEFT JOIN because
  // bookings for the studio have no person and must still block the room.
  @Query(
      "SELECT b FROM Booking b "
          + "LEFT JOIN FETCH b.bookedFor "
          + "LEFT JOIN FETCH b.recurringBooking "
          + "WHERE b.room = :room "
          + "AND (:shareable IS NULL OR b.shareable = :shareable) "
          + "AND (SELECT bs.status FROM BookingStatus bs WHERE bs.booking = b ORDER BY bs.createdOn DESC LIMIT 1) = 'BOOKED' "
          + "AND (b.bookedFrom < :dateTo AND b.bookedTo > :dateFrom) "
          + "ORDER BY b.bookedFrom ASC")
  List<Booking> findActiveBookingsForRoomAndTimeRange(
      @Param("room") Room room,
      @Param("shareable") Boolean shareable,
      @Param("dateFrom") OffsetDateTime dateFrom,
      @Param("dateTo") OffsetDateTime dateTo);

  Optional<Booking> findByUid(UUID uid);

  Optional<Booking> findByUidAndBookedForId(UUID uid, Long userId);

  // Cancelling locks the booking's row so that two cancels of the same booking run one after the
  // other: the second then sees CANCELLED and is refused, rather than both writing a CANCELLED row.
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT b FROM Booking b WHERE b.uid = :uid")
  Optional<Booking> findByUidForUpdate(@Param("uid") UUID uid);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT b FROM Booking b WHERE b.uid = :uid AND b.bookedFor.id = :userId")
  Optional<Booking> findByUidAndBookedForIdForUpdate(
      @Param("uid") UUID uid, @Param("userId") Long userId);

  // A booking in progress is not upcoming: the person is using the room, so it still counts.
  @Query(
      "SELECT b FROM Booking b "
          + "WHERE b.bookedFor.id = :userId "
          + "AND b.bookedFrom > CURRENT_TIMESTAMP "
          + "AND (SELECT bs.status FROM BookingStatus bs WHERE bs.booking = b ORDER BY bs.createdOn DESC LIMIT 1) = 'BOOKED'")
  List<Booking> findUpcomingBookingsByUserId(@Param("userId") Long userId);

  // Invoicing reads the status itself so it can tell when a cancellation happened. A booking
  // already on an invoice is skipped, and free ones are left out because they never produce a
  // charge. There is no lower bound, so a booking added to a period that was already invoiced is
  // still found.
  @Query(
      "SELECT b FROM Booking b "
          + "WHERE b.bookedFor.id = :userId "
          + "AND b.bookedFrom < :to "
          + "AND b.totalPrice > 0 "
          + "AND NOT EXISTS (SELECT 1 FROM InvoiceCharge c WHERE c.booking = b) "
          + "ORDER BY b.bookedFrom ASC")
  List<Booking> findUnchargedStartingBefore(
      @Param("userId") Long userId, @Param("to") OffsetDateTime to);

  @Query(
      "SELECT b FROM Booking b "
          + "WHERE b.bookedFor.id = :userId "
          + "AND b.totalPrice > 0 "
          + "AND NOT EXISTS (SELECT 1 FROM InvoiceCharge c WHERE c.booking = b) "
          + "ORDER BY b.bookedFrom ASC")
  List<Booking> findUncharged(@Param("userId") Long userId);

  @Query("SELECT MIN(b.bookedFrom) FROM Booking b WHERE b.bookedFor.id = :userId")
  Optional<OffsetDateTime> findFirstBookedFrom(@Param("userId") Long userId);
}
