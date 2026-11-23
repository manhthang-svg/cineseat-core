package com.manhthang.cineseat.service.impl;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.manhthang.cineseat.dto.request.HoldSeatRequest;
import com.manhthang.cineseat.dto.response.HoldSeatResponse;
import com.manhthang.cineseat.entity.Showtime;
import com.manhthang.cineseat.entity.ShowtimeSeat;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.ShowtimeSeatStatus;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.ShowtimeRepository;
import com.manhthang.cineseat.repository.ShowtimeSeatRepository;
import com.manhthang.cineseat.service.ShowtimeSeatService;
import com.manhthang.cineseat.utils.SecurityUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ShowtimeSeatImpl implements ShowtimeSeatService {
    private static final Duration HOLD_TTL = Duration.ofMinutes(10);
    private static final String HOLD_KEY_PREFIX = "seat:hold:";

    private final StringRedisTemplate stringRedisTemplate;
    private final RedisScript<Long> releaseSeatHoldsScript;
    private final ShowtimeRepository showtimeRepository;
    private final ShowtimeSeatRepository showtimeSeatRepository;

    @Override
    public HoldSeatResponse holdSeats(HoldSeatRequest request) {
        Users currentUser = SecurityUtils.getRequiredCurrentUser();

        Showtime showtime = showtimeRepository.findByIdAndDeletedFalse(request.showtimeId())
                .orElseThrow(() -> new AppException(ErrorCode.SHOWTIME_NOT_FOUND));

        List<ShowtimeSeat> showtimeSeats = showtimeSeatRepository.findByShowtimeIdAndSeatIdInAndDeletedFalse(
                showtime.getId(), request.seatIds());

        if (showtimeSeats.size() != request.seatIds().size()) {
            throw new AppException(ErrorCode.SEAT_NOT_FOUND);
        }

        for (ShowtimeSeat showtimeSeat : showtimeSeats) {
            if (showtimeSeat.getStatus() != ShowtimeSeatStatus.AVAILABLE) {
                throw new AppException(ErrorCode.SEAT_ALREADY_BOOKED);
            }
        }

        String holdToken = UUID.randomUUID() + ":" + currentUser.getId();
        List<String> acquiredKeys = new ArrayList<>();
        try {
            for (Long seatId : request.seatIds()) {
                // The hash tag keeps all seats of one showtime in the same Redis
                // Cluster slot, so the multi-key release script remains valid.
                String redisKey = HOLD_KEY_PREFIX + "{" + showtime.getId() + "}:" + seatId;
                Boolean acquired = stringRedisTemplate.opsForValue()
                        .setIfAbsent(redisKey, holdToken, HOLD_TTL);
                if (!Boolean.TRUE.equals(acquired)) {
                    throw new AppException(ErrorCode.SEAT_ALREADY_BOOKED);
                }
                acquiredKeys.add(redisKey);
            }
            // Update database: chuyển trạng thái từ AVAILABLE sang HELD
            markSeatAsHeld(currentUser,showtimeSeats);
        } catch (Exception e) {
            if (!acquiredKeys.isEmpty()) {
                safelyRelease(acquiredKeys, holdToken, e);
            }
            throw e;
        }

        return new HoldSeatResponse();
    }
    @Transactional
     void markSeatAsHeld(Users currentUser, List<ShowtimeSeat> showtimeSeats){
        Instant expiresAt = Instant.now().plus(HOLD_TTL);
        for (ShowtimeSeat showtimeSeat : showtimeSeats) {
            showtimeSeatRepository.holdSeatIfAvailable(showtimeSeat.getId(),
                    showtimeSeat.getSeat().getId(),
                    SecurityUtils.getRequiredCurrentUser(),
                    ShowtimeSeatStatus.HELD,
                    ShowtimeSeatStatus.AVAILABLE,
                    Instant.now(),
                    expiresAt
            );
        }
    }
    private void safelyRelease(List<String> keys, String holdToken, Exception originalException) {
        try {
            stringRedisTemplate.execute(releaseSeatHoldsScript, keys, holdToken);
        } catch (Exception releaseException) {
            // Preserve the business/database failure that caused the rollback.
            // Redis TTL is the final fallback if cleanup itself is unavailable.
            originalException.addSuppressed(releaseException);
        }
    }
}


