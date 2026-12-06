package com.manhthang.cineseat.dto.response;

import com.manhthang.cineseat.enums.SeatType;

import java.math.BigDecimal;

public record BookedSeatResponse(
        Long seatId,
        String rowLabel,
        Integer seatNumber,
        SeatType seatType,
        BigDecimal price
) {
}
