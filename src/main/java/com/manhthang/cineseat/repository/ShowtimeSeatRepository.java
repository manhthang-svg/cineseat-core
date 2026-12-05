package com.manhthang.cineseat.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import com.manhthang.cineseat.entity.Booking;
import com.manhthang.cineseat.entity.ShowtimeSeat;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.ShowtimeSeatStatus;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

@Repository
public interface ShowtimeSeatRepository extends JpaRepository<ShowtimeSeat, Long> {

    List<ShowtimeSeat> findByShowtimeIdAndSeatIdInAndDeletedFalse(Long showtimeId, Collection<Long> seatIds);

    @Query("""
            SELECT ss
            FROM ShowtimeSeat ss
            JOIN FETCH ss.seat s
            WHERE ss.showtime.id = :showtimeId
              AND ss.deleted = false
              AND s.deleted = false
            ORDER BY s.rowLabel ASC, s.seatNumber ASC
            """)
    List<ShowtimeSeat> findByShowtimeIdWithSeatOrderByPosition(@Param("showtimeId") Long showtimeId);
    @Modifying
    @Query("""
    UPDATE ShowtimeSeat s
    SET s.status = :heldStatus,
        s.holdBy = :user,
        s.holdExpiresAt = :expiresAt,
        s.holdToken = :holdToken,
        s.booking = :booking
    WHERE s.showtime.id = :showtimeId
      AND s.seat.id = :seatId
      AND s.deleted = false
      AND (
          s.status = :availableStatus
          OR (
              s.status = :heldStatus
              AND s.holdExpiresAt <= :now
          )
      )
    """)
    int holdSeatIfAvailable(
            Long showtimeId,
            Long seatId,
            Users user,
            String holdToken,
            Booking booking,
            ShowtimeSeatStatus heldStatus,
            ShowtimeSeatStatus availableStatus,
            Instant now,
            Instant expiresAt
    );

    /** Seats a booking still holds (used to build the Redis keys to release). */
    List<ShowtimeSeat> findByBookingIdAndStatusAndDeletedFalse(Long bookingId, ShowtimeSeatStatus status);

    /**
     * Gives the seats of a booking back. {@code status = HELD} keeps SOLD seats, and
     * {@code booking.id} keeps seats that another booking took over after this one expired.
     */
    @Modifying
    @Query("""
    UPDATE ShowtimeSeat s
    SET s.status = :availableStatus,
        s.holdBy = null,
        s.holdExpiresAt = null,
        s.holdToken = null,
        s.booking = null
    WHERE s.booking.id = :bookingId
      AND s.status = :heldStatus
      AND s.deleted = false
    """)
    int releaseSeatsOfBooking(
            Long bookingId,
            ShowtimeSeatStatus heldStatus,
            ShowtimeSeatStatus availableStatus
    );

    @Modifying
    @Query("""
    UPDATE ShowtimeSeat s
    SET s.status = :soldStatus,
        s.holdBy = null,
        s.holdExpiresAt = null,
        s.holdToken = null
    WHERE s.booking.id = :bookingId
      AND s.status = :heldStatus
      AND s.deleted = false
    """)
    int sellSeatsOfBooking(
            Long bookingId,
            ShowtimeSeatStatus heldStatus,
            ShowtimeSeatStatus soldStatus
    );
}
