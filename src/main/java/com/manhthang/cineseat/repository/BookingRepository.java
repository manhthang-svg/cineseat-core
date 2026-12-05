package com.manhthang.cineseat.repository;

import com.manhthang.cineseat.entity.Booking;
import com.manhthang.cineseat.enums.BookingStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface BookingRepository extends JpaRepository<Booking, Long> {

    /** A booking of this user. Another user's booking is "not found", so ids leak nothing. */
    Optional<Booking> findByIdAndUserIdAndDeletedFalse(Long id, Long userId);

    /**
     * Moves a booking from one status to another only if it is still in {@code from}.
     * Returns 0 when someone else changed it first (pay vs cancel vs expiry job): only one wins.
     */
    @Modifying
    @Query("""
            UPDATE Booking b
            SET b.status = :to
            WHERE b.id = :id
              AND b.status = :from
              AND b.deleted = false
            """)
    int updateStatusIf(Long id, BookingStatus from, BookingStatus to);

    @Modifying
    @Query("""
            UPDATE Booking b
            SET b.status = :confirmed
            WHERE b.id = :id
              AND b.status = :pending
              AND b.expiresAt > :now
              AND b.deleted = false
            """)
    int confirmIfPending(Long id, BookingStatus pending, BookingStatus confirmed, Instant now);

    @Query("""
            SELECT b.id
            FROM Booking b
            WHERE b.status = :status
              AND b.expiresAt <= :now
              AND b.deleted = false
            ORDER BY b.expiresAt
            """)
    List<Long> findOverdueIds(BookingStatus status, Instant now, Pageable pageable);

    @Modifying
    @Query("""
            UPDATE Booking b
            SET b.status = :expired
            WHERE b.id = :id
              AND b.status = :pending
              AND b.expiresAt <= :now
              AND b.deleted = false
            """)
    int expireIfOverdue(Long id, BookingStatus pending, BookingStatus expired, Instant now);

    @Query(value = """
            SELECT b
            FROM Booking b
            JOIN FETCH b.showtime st
            JOIN FETCH st.movie
            JOIN FETCH st.room r
            JOIN FETCH r.cinema
            WHERE b.user.id = :userId
              AND b.deleted = false
            """,
            countQuery = "SELECT COUNT(b) FROM Booking b WHERE b.user.id = :userId AND b.deleted = false")
    Page<Booking> findPageWithShowtimeByUserId(Long userId, Pageable pageable);

    @Query("""
            SELECT b
            FROM Booking b
            JOIN FETCH b.showtime st
            JOIN FETCH st.movie
            JOIN FETCH st.room r
            JOIN FETCH r.cinema
            WHERE b.id = :id
              AND b.user.id = :userId
              AND b.deleted = false
            """)
    Optional<Booking> findDetailByIdAndUserId(Long id, Long userId);
}
