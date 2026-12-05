package com.manhthang.cineseat.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.ShowtimeSeatStatus;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.ShowtimeSeatRepository;

import java.time.Instant;
import java.util.Collection;


@Component
@RequiredArgsConstructor
public class SeatHoldWriter {

    private final ShowtimeSeatRepository showtimeSeatRepository;


    @Transactional
    public void markSeatsAsHeld(Users user, Long showtimeId, Collection<Long> seatIds,
                                String holdToken, Instant now, Instant expiresAt) {
        // Ascending order: concurrent transactions lock the same rows in the same order,
        // so MySQL cannot deadlock between them (it would surface as a 500 instead of a 409).
        for (Long seatId : seatIds.stream().sorted().toList()) {
            int updated = showtimeSeatRepository.holdSeatIfAvailable(
                    showtimeId,
                    seatId,
                    user,
                    holdToken,
                    ShowtimeSeatStatus.HELD,
                    ShowtimeSeatStatus.AVAILABLE,
                    now,
                    expiresAt
            );
            // 0 rows means another request changed the seat after our read:
            // the conditional UPDATE is the final guard against double booking.
            if (updated != 1) {
                throw new AppException(ErrorCode.SEAT_ALREADY_BOOKED);
            }
        }
    }


    @Transactional
    public int releaseSeats(Users user, Long showtimeId, String holdToken) {
        return showtimeSeatRepository.releaseHeldSeats(
                showtimeId,
                holdToken,
                user,
                ShowtimeSeatStatus.HELD,
                ShowtimeSeatStatus.AVAILABLE
        );
    }
}
