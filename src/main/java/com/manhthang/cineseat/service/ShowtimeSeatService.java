package com.manhthang.cineseat.service;

import com.manhthang.cineseat.dto.request.HoldSeatRequest;
import com.manhthang.cineseat.dto.response.HoldSeatResponse;

public interface ShowtimeSeatService {
    HoldSeatResponse holdSeats(HoldSeatRequest request);
}
