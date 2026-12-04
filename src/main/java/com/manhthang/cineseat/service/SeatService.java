package com.manhthang.cineseat.service;

import com.manhthang.cineseat.dto.request.CreateSeatRequest;
import com.manhthang.cineseat.dto.request.UpdateSeatRequest;
import com.manhthang.cineseat.dto.response.SeatResponse;

public interface SeatService {
    java.util.List<SeatResponse> getSeatsByRoomId(Long roomId);

    SeatResponse createSeat(Long roomId, CreateSeatRequest request);

    SeatResponse updateSeat(Long id, UpdateSeatRequest request);

    void deleteSeat(Long id);
}
