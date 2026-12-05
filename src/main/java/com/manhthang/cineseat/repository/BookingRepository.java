package com.manhthang.cineseat.repository;

import com.manhthang.cineseat.entity.Booking;
import com.manhthang.cineseat.enums.BookingStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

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
}
