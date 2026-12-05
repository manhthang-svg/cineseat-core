package com.manhthang.cineseat.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;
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

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ShowtimeSeatImpl implements ShowtimeSeatService {
    static final Duration HOLD_TTL = Duration.ofMinutes(10);
    private static final String HOLD_KEY_PREFIX = "seat:hold:";

    private final StringRedisTemplate stringRedisTemplate;
    private final RedisScript<Long> releaseSeatHoldsScript;
    private final ShowtimeRepository showtimeRepository;
    private final ShowtimeSeatRepository showtimeSeatRepository;
    private final SeatHoldWriter seatHoldWriter;


    @Override
    public HoldSeatResponse holdSeats(Long showtimeId, Set<Long> seatIds) {
        Users currentUser = SecurityUtils.getRequiredCurrentUser();

        Showtime showtime = showtimeRepository.findByIdAndDeletedFalse(showtimeId)
                .orElseThrow(() -> new AppException(ErrorCode.SHOWTIME_NOT_FOUND));

        List<ShowtimeSeat> showtimeSeats = showtimeSeatRepository.findByShowtimeIdAndSeatIdInAndDeletedFalse(
                showtime.getId(), seatIds);

        if (showtimeSeats.size() != seatIds.size()) {
            throw new AppException(ErrorCode.SEAT_NOT_FOUND);
        }

        Instant now = Instant.now();
        // Cheap early rejection before touching Redis. It must accept exactly the
        // same states as the UPDATE in ShowtimeSeatRepository#holdSeatIfAvailable.
        for (ShowtimeSeat showtimeSeat : showtimeSeats) {
            if (!isHoldable(showtimeSeat, now)) {
                throw new AppException(ErrorCode.SEAT_ALREADY_BOOKED);
            }
        }

        Instant expiresAt = now.plus(HOLD_TTL);
        String holdToken = UUID.randomUUID() + ":" + currentUser.getId();
        // Every request locks seats in the same (ascending) order. Without it, requests for
        // overlapping seats can each lock one seat and wait for a neighbour's seat in a circle,
        // so all of them fail. Found by SeatHoldConcurrencyTest.
        List<Long> orderedSeatIds = seatIds.stream().sorted().toList();
        List<String> acquiredKeys = new ArrayList<>();
        try {
            for (Long seatId : orderedSeatIds) {
                String redisKey = holdKey(showtime.getId(), seatId);
                Boolean acquired = stringRedisTemplate.opsForValue()
                        .setIfAbsent(redisKey, holdToken, HOLD_TTL);
                if (!Boolean.TRUE.equals(acquired)) {
                    throw new AppException(ErrorCode.SEAT_ALREADY_BOOKED);
                }
                acquiredKeys.add(redisKey);
            }
            // Called through the injected bean (a Spring proxy), so @Transactional applies.
            seatHoldWriter.markSeatsAsHeld(currentUser, showtime.getId(), orderedSeatIds, holdToken, now, expiresAt);
        } catch (RuntimeException e) {
            if (!acquiredKeys.isEmpty()) {
                safelyRelease(acquiredKeys, holdToken, e);
            }
            throw e;
        }

        BigDecimal totalPrice = showtimeSeats.stream()
                .map(ShowtimeSeat::getPrice)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return new HoldSeatResponse(holdToken, showtime.getId(), orderedSeatIds, totalPrice, expiresAt);
    }


    @Override
    public void releaseHold(Long showtimeId, String holdToken) {
        Users currentUser = SecurityUtils.getRequiredCurrentUser();

        List<Long> seatIds = showtimeSeatRepository.findHeldSeatIds(
                showtimeId, holdToken, currentUser, ShowtimeSeatStatus.HELD);
        if (seatIds.isEmpty()) {
            return;
        }

        int released = seatHoldWriter.releaseSeats(currentUser, showtimeId, holdToken);

        List<String> keys = seatIds.stream()
                .map(seatId -> holdKey(showtimeId, seatId))
                .toList();
        try {
            stringRedisTemplate.execute(releaseSeatHoldsScript, keys, holdToken);
        } catch (RuntimeException e) {
            log.warn("Released {} seats of showtime {} in DB but Redis cleanup failed; locks expire by TTL",
                    released, showtimeId, e);
        }
    }

    private static String holdKey(Long showtimeId, Long seatId) {
        return HOLD_KEY_PREFIX + "{" + showtimeId + "}:" + seatId;
    }


    static boolean isHoldable(ShowtimeSeat seat, Instant now) {
        return switch (seat.getStatus()) {
            case AVAILABLE -> true;
            case HELD -> seat.getHoldExpiresAt() != null && !seat.getHoldExpiresAt().isAfter(now);
            case SOLD, BLOCKED -> false;
        };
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
