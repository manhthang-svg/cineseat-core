package com.manhthang.cineseat.dto.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Result of a successful seat hold.
 *
 * @param holdToken  identifies this hold; needed later to create a booking or release the seats
 * @param showtimeId showtime the seats belong to
 * @param seatIds    held seat ids (ids of {@code seats}, not of {@code showtime_seats})
 * @param totalPrice sum of the showtime prices of the held seats
 * @param expiresAt  moment the hold is released if no booking is created
 */
public record HoldSeatResponse(
        String holdToken,
        Long showtimeId,
        List<Long> seatIds,
        BigDecimal totalPrice,
        Instant expiresAt
) {
}
