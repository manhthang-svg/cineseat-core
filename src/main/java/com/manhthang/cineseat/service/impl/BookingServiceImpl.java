package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.dto.response.BookingResponse;
import com.manhthang.cineseat.entity.Booking;
import com.manhthang.cineseat.entity.Showtime;
import com.manhthang.cineseat.entity.ShowtimeSeat;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.BookingStatus;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.ShowtimeSeatStatus;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.BookingRepository;
import com.manhthang.cineseat.repository.ShowtimeRepository;
import com.manhthang.cineseat.repository.ShowtimeSeatRepository;
import com.manhthang.cineseat.service.BookingService;
import com.manhthang.cineseat.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class BookingServiceImpl implements BookingService {
    static final Duration HOLD_TTL = Duration.ofMinutes(10);
    private static final String HOLD_KEY_PREFIX = "seat:hold:";

    private final StringRedisTemplate stringRedisTemplate;
    private final RedisScript<Long> releaseSeatHoldsScript;
    private final ShowtimeRepository showtimeRepository;
    private final ShowtimeSeatRepository showtimeSeatRepository;
    private final BookingRepository bookingRepository;
    private final SeatHoldWriter seatHoldWriter;

    /**
     * Holds the seats in two layers, then creates the booking with them:
     * <ol>
     *   <li>Redis SETNX per seat: fast rejection when users click the same seat at once.</li>
     *   <li>One DB transaction (see {@link SeatHoldWriter}): booking + conditional UPDATE of
     *       every seat, the source of truth.</li>
     * </ol>
     * If any step fails, the Redis locks taken by this request are released.
     *
     * <p>Intentionally not {@code @Transactional}: the DB transaction must commit
     * inside the try block, so that a commit failure still releases the Redis locks.
     */
    @Override
    public BookingResponse createBooking(Long showtimeId, Set<Long> seatIds) {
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
        Map<Long, BigDecimal> priceBySeatId = new HashMap<>();
        for (ShowtimeSeat showtimeSeat : showtimeSeats) {
            if (!isHoldable(showtimeSeat, now)) {
                throw new AppException(ErrorCode.SEAT_ALREADY_BOOKED);
            }
            priceBySeatId.put(showtimeSeat.getSeat().getId(), showtimeSeat.getPrice());
        }

        Instant expiresAt = now.plus(HOLD_TTL);
        // Value of the Redis locks: lets a request release only the locks it owns.
        String holdToken = UUID.randomUUID() + ":" + currentUser.getId();
        // Every request locks seats in the same (ascending) order. Without it, requests for
        // overlapping seats can each lock one seat and wait for a neighbour's seat in a circle,
        // so all of them fail. Found by SeatHoldConcurrencyTest.
        List<Long> orderedSeatIds = seatIds.stream().sorted().toList();
        List<String> acquiredKeys = new ArrayList<>();
        Booking booking;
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
            booking = seatHoldWriter.createHeldBooking(
                    currentUser, showtime.getId(), priceBySeatId, holdToken, now, expiresAt);
        } catch (RuntimeException e) {
            if (!acquiredKeys.isEmpty()) {
                safelyRelease(acquiredKeys, holdToken, e);
            }
            throw e;
        }

        return new BookingResponse(booking.getId(), showtime.getId(), booking.getStatus(),
                orderedSeatIds, booking.getTotalAmount(), booking.getExpiresAt());
    }

    /**
     * Cancels in the same order of trust as holding: the database first (source of
     * truth), then the Redis locks with the token-checked Lua script, so a lock that
     * expired and was taken by another user in the meantime is never deleted.
     */
    @Override
    public void cancelBooking(Long bookingId) {
        Users currentUser = SecurityUtils.getRequiredCurrentUser();
        Booking booking = bookingRepository.findByIdAndUserIdAndDeletedFalse(bookingId, currentUser.getId())
                .orElseThrow(() -> new AppException(ErrorCode.BOOKING_NOT_FOUND));

        switch (booking.getStatus()) {
            case CONFIRMED -> throw new AppException(ErrorCode.BOOKING_NOT_PENDING);
            case CANCELLED, EXPIRED -> {
                return; // already over: idempotent no-op
            }
            case PENDING -> {
                // continue below
            }
        }

        // Read before the update clears hold_token: needed to build and check the Redis locks.
        List<ShowtimeSeat> heldSeats = showtimeSeatRepository.findByBookingIdAndStatusAndDeletedFalse(
                bookingId, ShowtimeSeatStatus.HELD);

        if (!seatHoldWriter.cancelPendingBooking(bookingId)) {
            // Status changed between our read and the update (paid, or expired by the job).
            BookingStatus current = bookingRepository.findById(bookingId)
                    .map(Booking::getStatus)
                    .orElse(BookingStatus.CANCELLED);
            if (current == BookingStatus.CONFIRMED) {
                throw new AppException(ErrorCode.BOOKING_NOT_PENDING);
            }
            return;
        }

        releaseRedisLocks(booking.getShowtime().getId(), heldSeats);
    }

    private void releaseRedisLocks(Long showtimeId, List<ShowtimeSeat> seats) {
        Map<String, List<String>> keysByToken = seats.stream()
                .filter(seat -> seat.getHoldToken() != null)
                .collect(Collectors.groupingBy(ShowtimeSeat::getHoldToken,
                        Collectors.mapping(seat -> holdKey(showtimeId, seat.getSeat().getId()), Collectors.toList())));
        keysByToken.forEach((token, keys) -> {
            try {
                stringRedisTemplate.execute(releaseSeatHoldsScript, keys, token);
            } catch (RuntimeException e) {
                // The seats are already free in the DB; the leftover locks only delay
                // other users until their TTL ends. Never a double booking.
                log.warn("Seats of showtime {} freed in DB but Redis cleanup failed; locks expire by TTL",
                        showtimeId, e);
            }
        });
    }

    /**
     * The hash tag {showtimeId} keeps all seats of one showtime in the same Redis
     * Cluster slot, so the multi-key release script remains valid.
     */
    private static String holdKey(Long showtimeId, Long seatId) {
        return HOLD_KEY_PREFIX + "{" + showtimeId + "}:" + seatId;
    }

    /**
     * AVAILABLE seats can be held. A HELD seat whose hold has already expired can be
     * taken over too: a safety net until the expiry job has freed it.
     * SOLD and BLOCKED seats can never be held.
     */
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
