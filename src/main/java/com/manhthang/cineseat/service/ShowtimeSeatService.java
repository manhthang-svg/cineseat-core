package com.manhthang.cineseat.service;

import com.manhthang.cineseat.dto.response.HoldSeatResponse;

import java.util.Set;

public interface ShowtimeSeatService {
    HoldSeatResponse holdSeats(Long showtimeId, Set<Long> seatIds);
}
