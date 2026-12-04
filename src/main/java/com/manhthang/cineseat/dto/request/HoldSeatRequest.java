package com.manhthang.cineseat.dto.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.Set;

/**
 * Body of {@code POST /api/showtimes/{showtimeId}/holds}.
 * The showtime id comes from the URL, so only the seats are sent here.
 */
public record HoldSeatRequest(
        @NotEmpty
        @Size(max = HoldSeatRequest.MAX_SEATS_PER_HOLD)
        Set<@NotNull @Positive Long> seatIds
) {
    public static final int MAX_SEATS_PER_HOLD = 8;
}
