package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.dto.response.BookingResponse;
import com.manhthang.cineseat.entity.Booking;
import com.manhthang.cineseat.entity.Showtime;
import com.manhthang.cineseat.entity.ShowtimeSeat;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.BookingStatus;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.PaymentMethod;
import com.manhthang.cineseat.enums.ShowtimeSeatStatus;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.BookingRepository;
import com.manhthang.cineseat.repository.BookingSeatRepository;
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
    private final BookingSeatRepository bookingSeatRepository;
    private final SeatHoldWriter seatHoldWriter;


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
        String holdToken = UUID.randomUUID() + ":" + currentUser.getId();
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

    @Override
    public BookingResponse payBooking(Long bookingId, PaymentMethod method, boolean simulateFailure) {
        Users currentUser = SecurityUtils.getRequiredCurrentUser();
        Booking booking = bookingRepository.findByIdAndUserIdAndDeletedFalse(bookingId, currentUser.getId())
                .orElseThrow(() -> new AppException(ErrorCode.BOOKING_NOT_FOUND));
        Instant now = Instant.now();

        switch (booking.getStatus()) {
            case CONFIRMED -> {
                return toResponse(booking);
            }
            case CANCELLED -> throw new AppException(ErrorCode.BOOKING_NOT_PENDING);
            case EXPIRED -> throw new AppException(ErrorCode.BOOKING_EXPIRED);
            case PENDING -> {
                if (!booking.getExpiresAt().isAfter(now)) {
                    throw new AppException(ErrorCode.BOOKING_EXPIRED);
                }
            }
        }

        if (simulateFailure) {
            seatHoldWriter.recordFailedPayment(bookingId, booking.getTotalAmount(), method);
            throw new AppException(ErrorCode.PAYMENT_FAILED);
        }

        if (!seatHoldWriter.confirmPaidBooking(bookingId, booking.getTotalAmount(), method, now)) {
            Booking current = bookingRepository.findById(bookingId)
                    .orElseThrow(() -> new AppException(ErrorCode.BOOKING_NOT_FOUND));
            return switch (current.getStatus()) {
                case CONFIRMED -> toResponse(current);
                case CANCELLED -> throw new AppException(ErrorCode.BOOKING_NOT_PENDING);
                case PENDING, EXPIRED -> throw new AppException(ErrorCode.BOOKING_EXPIRED);
            };
        }

        booking.setStatus(BookingStatus.CONFIRMED);
        return toResponse(booking);
    }

    private BookingResponse toResponse(Booking booking) {
        return new BookingResponse(booking.getId(), booking.getShowtime().getId(), booking.getStatus(),
                bookingSeatRepository.findSeatIdsByBookingId(booking.getId()),
                booking.getTotalAmount(), booking.getExpiresAt());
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
            originalException.addSuppressed(releaseException);
        }
    }
}
