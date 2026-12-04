package com.manhthang.cineseat.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.manhthang.cineseat.dto.request.CreateSeatRequest;
import com.manhthang.cineseat.dto.request.UpdateSeatRequest;
import com.manhthang.cineseat.dto.response.SeatResponse;
import com.manhthang.cineseat.entity.Room;
import com.manhthang.cineseat.entity.Seat;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.mapper.SeatMapper;
import com.manhthang.cineseat.repository.BookingSeatRepository;
import com.manhthang.cineseat.repository.RoomRepository;
import com.manhthang.cineseat.repository.SeatRepository;
import com.manhthang.cineseat.service.SeatService;

import java.util.Locale;

@Service
@RequiredArgsConstructor
public class SeatServiceImpl implements SeatService {

    private final RoomRepository roomRepository;
    private final SeatRepository seatRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final SeatMapper seatMapper;

    @Override
    @Transactional(readOnly = true)
    public java.util.List<SeatResponse> getSeatsByRoomId(Long roomId) {
        if (!roomRepository.existsById(roomId)) {
            throw new AppException(ErrorCode.ROOM_NOT_FOUND);
        }
        return seatRepository.findAllByRoomIdAndDeletedFalse(roomId)
                .stream()
                .map(seatMapper::toResponse)
                .toList();
    }

    @Override
    @Transactional
    public SeatResponse createSeat(Long roomId, CreateSeatRequest request) {
        Room room = roomRepository.findByIdAndDeletedFalse(roomId)
                .orElseThrow(() -> new AppException(ErrorCode.ROOM_NOT_FOUND));

        String normalizedRowLabel = request.getRowLabel().trim().toUpperCase(Locale.ROOT);
        if (seatRepository.existsByRoomIdAndRowLabelIgnoreCaseAndSeatNumberAndDeletedFalse(
                roomId, normalizedRowLabel, request.getSeatNumber())) {
            throw new AppException(ErrorCode.SEAT_ALREADY_EXISTS);
        }

        Seat seat = seatMapper.toEntity(request);
        seat.setRowLabel(normalizedRowLabel);
        seat.setRoom(room);
        Seat savedSeat = seatRepository.save(seat);

        return seatMapper.toResponse(savedSeat);
    }

    @Override
    @Transactional
    public SeatResponse updateSeat(Long id, UpdateSeatRequest request) {
        Seat seat = seatRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.SEAT_NOT_FOUND));

        String normalizedRowLabel = request.getRowLabel().trim().toUpperCase(Locale.ROOT);
        Long roomId = seat.getRoom().getId();
        if (seatRepository.existsByRoomIdAndRowLabelIgnoreCaseAndSeatNumberAndDeletedFalseAndIdNot(
                roomId, normalizedRowLabel, request.getSeatNumber(), id)) {
            throw new AppException(ErrorCode.SEAT_ALREADY_EXISTS);
        }

        seatMapper.updateEntityFromDto(request, seat);
        seat.setRowLabel(normalizedRowLabel);
        Seat updatedSeat = seatRepository.save(seat);

        return seatMapper.toResponse(updatedSeat);
    }

    @Override
    @Transactional
    public void deleteSeat(Long id) {
        Seat seat = seatRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new AppException(ErrorCode.SEAT_NOT_FOUND));

        if (bookingSeatRepository.existsBySeatIdAndDeletedFalse(id)) {
            throw new AppException(ErrorCode.SEAT_HAS_BOOKINGS);
        }

        seat.setDeleted(true);
        seatRepository.save(seat);
    }
}
