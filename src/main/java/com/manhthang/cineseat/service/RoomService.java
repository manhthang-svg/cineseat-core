package com.manhthang.cineseat.service;

import com.manhthang.cineseat.dto.request.CreateRoomRequest;
import com.manhthang.cineseat.dto.request.UpdateRoomRequest;
import com.manhthang.cineseat.dto.response.RoomResponse;

public interface RoomService {
    java.util.List<RoomResponse> getRoomsByCinemaId(Long cinemaId);

    RoomResponse createRoom(Long cinemaId, CreateRoomRequest request);

    RoomResponse updateRoom(Long id, UpdateRoomRequest request);

    void deleteRoom(Long id);
}
