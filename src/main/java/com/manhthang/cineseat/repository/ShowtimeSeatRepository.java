package com.manhthang.cineseat.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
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
        s.holdToken = :holdToken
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
            ShowtimeSeatStatus heldStatus,
            ShowtimeSeatStatus availableStatus,
            Instant now,
            Instant expiresAt
    );


    @Query("""
    SELECT s.seat.id
    FROM ShowtimeSeat s
    WHERE s.showtime.id = :showtimeId
      AND s.holdToken = :holdToken
      AND s.holdBy = :user
      AND s.status = :heldStatus
      AND s.deleted = false
    """)
    List<Long> findHeldSeatIds(
            Long showtimeId,
            String holdToken,
            Users user,
            ShowtimeSeatStatus heldStatus
    );


    @Modifying
    @Query("""
    UPDATE ShowtimeSeat s
    SET s.status = :availableStatus,
        s.holdBy = null,
        s.holdExpiresAt = null,
        s.holdToken = null
    WHERE s.showtime.id = :showtimeId
      AND s.holdToken = :holdToken
      AND s.holdBy = :user
      AND s.status = :heldStatus
      AND s.deleted = false
    """)
    int releaseHeldSeats(
            Long showtimeId,
            String holdToken,
            Users user,
            ShowtimeSeatStatus heldStatus,
            ShowtimeSeatStatus availableStatus
    );
}
