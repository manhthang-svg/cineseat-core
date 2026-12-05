package com.manhthang.cineseat.service;

import com.manhthang.cineseat.dto.response.HoldSeatResponse;

import java.util.Set;

public interface ShowtimeSeatService {
    HoldSeatResponse holdSeats(Long showtimeId, Set<Long> seatIds);

    /**
     * Releases a hold of the current user before it expires. Idempotent: releasing a
     * hold that no longer exists (already released, expired and taken over) does nothing.
     */
    void releaseHold(Long showtimeId, String holdToken);
}
