package com.manhthang.cineseat.dto.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.Set;

/**
 * Body of {@code POST /api/bookings}: holds the seats and creates a PENDING booking.
 *
 * @param seatIds ids of {@code seats} (ShowtimeSeat.seatId), not of {@code showtime_seats}
 */
public record CreateBookingRequest(
        @NotNull
        @Positive
        Long showtimeId,

        @NotEmpty
        @Size(max = CreateBookingRequest.MAX_SEATS_PER_BOOKING)
        Set<@NotNull @Positive Long> seatIds
) {
    public static final int MAX_SEATS_PER_BOOKING = 8;
}
