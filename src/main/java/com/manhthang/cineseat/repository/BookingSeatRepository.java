package com.manhthang.cineseat.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import com.manhthang.cineseat.entity.BookingSeat;

import java.util.Collection;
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

    @Query("""
            SELECT bs
            FROM BookingSeat bs
            JOIN FETCH bs.seat s
            WHERE bs.booking.id IN :bookingIds
              AND bs.deleted = false
            ORDER BY s.rowLabel, s.seatNumber
            """)
    List<BookingSeat> findWithSeatByBookingIdIn(Collection<Long> bookingIds);
}
