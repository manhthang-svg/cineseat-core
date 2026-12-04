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

/**
 * Database part of a seat hold, kept in its own bean on purpose.
 *
 * <p>{@code @Transactional} only works when the call goes through the Spring proxy.
 * {@link ShowtimeSeatImpl} calls this bean through an injected field (the proxy),
 * so a transaction is opened here. A self call inside ShowtimeSeatImpl would
 * bypass the proxy and run every UPDATE without a transaction.
 */
@Component
@RequiredArgsConstructor
public class SeatHoldWriter {

    private final ShowtimeSeatRepository showtimeSeatRepository;

    /**
     * Marks all seats as HELD in one transaction: either every seat is held or none is.
     *
     * @throws AppException SEAT_ALREADY_BOOKED if any seat was taken meanwhile;
     *                      the exception rolls back the seats already updated
     */
    @Transactional
    public void markSeatsAsHeld(Users user, Long showtimeId, Collection<Long> seatIds,
                                Instant now, Instant expiresAt) {
        for (Long seatId : seatIds) {
            int updated = showtimeSeatRepository.holdSeatIfAvailable(
                    showtimeId,
                    seatId,
                    user,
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
}
