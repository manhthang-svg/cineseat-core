package com.manhthang.cineseat.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.manhthang.cineseat.dto.request.CreateRoomRequest;
import com.manhthang.cineseat.dto.request.UpdateRoomRequest;
import com.manhthang.cineseat.dto.response.RoomResponse;
import com.manhthang.cineseat.entity.Cinema;
import com.manhthang.cineseat.entity.Room;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.mapper.RoomMapper;
import com.manhthang.cineseat.repository.CinemaRepository;
import com.manhthang.cineseat.repository.RoomRepository;
import com.manhthang.cineseat.repository.SeatRepository;
import com.manhthang.cineseat.repository.ShowtimeRepository;
import com.manhthang.cineseat.service.RoomService;

@Service
@RequiredArgsConstructor
public class RoomServiceImpl implements RoomService {

    private final CinemaRepository cinemaRepository;
    private final RoomRepository roomRepository;
    private final SeatRepository seatRepository;
    private final ShowtimeRepository showtimeRepository;
    private final RoomMapper roomMapper;

    @Override
    @Transactional(readOnly = true)
    public java.util.List<RoomResponse> getRoomsByCinemaId(Long cinemaId) {
        if (!cinemaRepository.existsById(cinemaId)) {
            throw new AppException(ErrorCode.CINEMA_NOT_FOUND);
        }
        return roomRepository.findAllByCinemaIdAndDeletedFalse(cinemaId)
                .stream()
                .map(roomMapper::toResponse)
                .toList();
    }

    @Override
    @Transactional
    public RoomResponse createRoom(Long cinemaId, CreateRoomRequest request) {
        Cinema cinema = cinemaRepository.findByIdAndDeletedFalse(cinemaId)
                .orElseThrow(() -> new AppException(ErrorCode.CINEMA_NOT_FOUND));

        String normalizedName = request.getName().trim();
        if (roomRepository.existsByCinemaIdAndNameIgnoreCaseAndDeletedFalse(cinemaId, normalizedName)) {
            throw new AppException(ErrorCode.ROOM_ALREADY_EXISTS);
        }

        Room room = roomMapper.toEntity(request);
        room.setName(normalizedName);
        room.setCinema(cinema);
        Room savedRoom = roomRepository.save(room);

        return roomMapper.toResponse(savedRoom);
    }

    @Override
    @Transactional
    public RoomResponse updateRoom(Long id, UpdateRoomRequest request) {
        Room room = roomRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.ROOM_NOT_FOUND));

        String normalizedName = request.getName().trim();
        Long cinemaId = room.getCinema().getId();
        if (roomRepository.existsByCinemaIdAndNameIgnoreCaseAndDeletedFalseAndIdNot(cinemaId, normalizedName, id)) {
            throw new AppException(ErrorCode.ROOM_ALREADY_EXISTS);
        }

        roomMapper.updateEntityFromDto(request, room);
        room.setName(normalizedName);
        Room updatedRoom = roomRepository.save(room);

        return roomMapper.toResponse(updatedRoom);
    }

    @Override
    @Transactional
    public void deleteRoom(Long id) {
        Room room = roomRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.ROOM_NOT_FOUND));

        if (seatRepository.existsByRoomIdAndDeletedFalse(id)) {
            throw new AppException(ErrorCode.ROOM_HAS_SEATS);
        }

        if (showtimeRepository.existsByRoomIdAndDeletedFalse(id)) {
            throw new AppException(ErrorCode.ROOM_HAS_SHOWTIMES);
        }

        room.setDeleted(true);
        roomRepository.save(room);
    }
}
