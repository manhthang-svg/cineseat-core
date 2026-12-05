package com.manhthang.cineseat.dto.response;

import com.manhthang.cineseat.enums.BookingStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * A booking and the seats it holds.
 *
 * @param seatIds     ids of {@code seats}, in ascending order
 * @param totalAmount sum of the showtime prices of the seats
 * @param expiresAt   deadline to pay; the seats are released after it
 */
public record BookingResponse(
        Long bookingId,
        Long showtimeId,
        BookingStatus status,
        List<Long> seatIds,
        BigDecimal totalAmount,
        Instant expiresAt
) {
}
