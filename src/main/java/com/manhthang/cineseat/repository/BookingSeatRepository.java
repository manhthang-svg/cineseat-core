package com.manhthang.cineseat.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import com.manhthang.cineseat.entity.BookingSeat;

import java.util.List;

@Repository
public interface BookingSeatRepository extends JpaRepository<BookingSeat, Long> {
    boolean existsBySeatIdAndDeletedFalse(Long seatId);

    long countByBookingIdAndDeletedFalse(Long bookingId);

    @Query("""
            SELECT bs.seat.id
            FROM BookingSeat bs
            WHERE bs.booking.id = :bookingId
              AND bs.deleted = false
            ORDER BY bs.seat.id
            """)
    List<Long> findSeatIdsByBookingId(Long bookingId);
}
