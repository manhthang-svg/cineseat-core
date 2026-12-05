package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.entity.Booking;
import com.manhthang.cineseat.entity.BookingSeat;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.BookingStatus;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.ShowtimeSeatStatus;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.BookingRepository;
import com.manhthang.cineseat.repository.BookingSeatRepository;
import com.manhthang.cineseat.repository.SeatRepository;
import com.manhthang.cineseat.repository.ShowtimeRepository;
import com.manhthang.cineseat.repository.ShowtimeSeatRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;

/**
 * Database side of bookings, in its own bean so that {@code @Transactional} goes
 * through the Spring proxy when {@link BookingServiceImpl} calls it.
 */
@Component
@RequiredArgsConstructor
public class SeatHoldWriter {

    private final ShowtimeSeatRepository showtimeSeatRepository;
    private final BookingRepository bookingRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final ShowtimeRepository showtimeRepository;
    private final SeatRepository seatRepository;

    /**
     * In one transaction: creates a PENDING booking, marks every seat HELD for it and
     * records the booked seats. Any seat taken meanwhile rolls everything back,
     * the booking included, so there is never a booking without its seats.
     *
     * @param priceBySeatId showtime price of each seat, keyed by seat id
     * @throws AppException SEAT_ALREADY_BOOKED if a seat was taken after the early check
     */
    @Transactional
    public Booking createHeldBooking(Users user, Long showtimeId, Map<Long, BigDecimal> priceBySeatId,
                                     String holdToken, Instant now, Instant expiresAt) {
        // Ascending order: concurrent transactions lock the same rows in the same order,
        // so MySQL cannot deadlock between them (it would surface as a 500 instead of a 409).
        Map<Long, BigDecimal> seats = new TreeMap<>(priceBySeatId);

        Booking booking = new Booking();
        booking.setStatus(BookingStatus.PENDING);
        booking.setUser(user);
        booking.setShowtime(showtimeRepository.getReferenceById(showtimeId));
        booking.setTotalAmount(seats.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add));
        // One deadline for everything: booking, DB hold and Redis lock expire together.
        booking.setExpiresAt(expiresAt);
        bookingRepository.save(booking);

        for (Long seatId : seats.keySet()) {
            int updated = showtimeSeatRepository.holdSeatIfAvailable(
                    showtimeId,
                    seatId,
                    user,
                    holdToken,
                    booking,
                    ShowtimeSeatStatus.HELD,
                    ShowtimeSeatStatus.AVAILABLE,
                    now,
                    expiresAt
            );
            // 0 rows means another request changed the seat after our read:
            // the conditional UPDATE is the final guard against double booking.
            if (updated != 1) {
                throw new AppException(ErrorCode.SEAT_ALREADY_BOOKED);
            }
        }

        seats.forEach((seatId, price) -> {
            BookingSeat bookingSeat = new BookingSeat();
            bookingSeat.setBooking(booking);
            bookingSeat.setSeat(seatRepository.getReferenceById(seatId));
            bookingSeat.setPrice(price);
            bookingSeatRepository.save(bookingSeat);
        });
        return booking;
    }

    /**
     * Cancels a PENDING booking and gives its seats back, in one transaction.
     *
     * @return false if the booking was no longer PENDING (paid, cancelled or expired meanwhile)
     */
    @Transactional
    public boolean cancelPendingBooking(Long bookingId) {
        int updated = bookingRepository.updateStatusIf(bookingId, BookingStatus.PENDING, BookingStatus.CANCELLED);
        if (updated != 1) {
            return false;
        }
        showtimeSeatRepository.releaseSeatsOfBooking(bookingId, ShowtimeSeatStatus.HELD, ShowtimeSeatStatus.AVAILABLE);
        return true;
    }
}
