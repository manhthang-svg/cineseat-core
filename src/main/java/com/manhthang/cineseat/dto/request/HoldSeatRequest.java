package com.manhthang.cineseat.dto.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.util.Set;

public record HoldSeatRequest(
        @NotNull
        @Positive
        Long showtimeId,

        @NotEmpty
        Set<@NotNull @Positive Long> seatIds
) {
}