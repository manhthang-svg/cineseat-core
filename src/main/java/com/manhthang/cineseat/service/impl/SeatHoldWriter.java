package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.entity.Booking;
import com.manhthang.cineseat.entity.BookingSeat;
import com.manhthang.cineseat.entity.Payment;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.BookingStatus;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.PaymentMethod;
import com.manhthang.cineseat.enums.PaymentStatus;
import com.manhthang.cineseat.enums.ShowtimeSeatStatus;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.BookingRepository;
import com.manhthang.cineseat.repository.BookingSeatRepository;
import com.manhthang.cineseat.repository.PaymentRepository;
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
import java.util.UUID;


@Component
@RequiredArgsConstructor
public class SeatHoldWriter {

    private final ShowtimeSeatRepository showtimeSeatRepository;
    private final BookingRepository bookingRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final ShowtimeRepository showtimeRepository;
    private final SeatRepository seatRepository;
    private final PaymentRepository paymentRepository;


    @Transactional
    public Booking createHeldBooking(Users user, Long showtimeId, Map<Long, BigDecimal> priceBySeatId,
                                     String holdToken, Instant now, Instant expiresAt) {
        Map<Long, BigDecimal> seats = new TreeMap<>(priceBySeatId);

        Booking booking = new Booking();
        booking.setStatus(BookingStatus.PENDING);
        booking.setUser(user);
        booking.setShowtime(showtimeRepository.getReferenceById(showtimeId));
        booking.setTotalAmount(seats.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add));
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

    @Transactional
    public boolean cancelPendingBooking(Long bookingId) {
        int updated = bookingRepository.updateStatusIf(bookingId, BookingStatus.PENDING, BookingStatus.CANCELLED);
        if (updated != 1) {
            return false;
        }
        showtimeSeatRepository.releaseSeatsOfBooking(bookingId, ShowtimeSeatStatus.HELD, ShowtimeSeatStatus.AVAILABLE);
        return true;
    }

    @Transactional
    public boolean confirmPaidBooking(Long bookingId, BigDecimal amount, PaymentMethod method, Instant now) {
        int updated = bookingRepository.confirmIfPending(bookingId, BookingStatus.PENDING, BookingStatus.CONFIRMED, now);
        if (updated != 1) {
            return false;
        }
        int sold = showtimeSeatRepository.sellSeatsOfBooking(bookingId, ShowtimeSeatStatus.HELD, ShowtimeSeatStatus.SOLD);
        if (sold != bookingSeatRepository.countByBookingIdAndDeletedFalse(bookingId)) {
            throw new AppException(ErrorCode.BOOKING_EXPIRED);
        }
        savePayment(bookingId, amount, method, PaymentStatus.SUCCESS, now);
        return true;
    }

    @Transactional
    public boolean expireOverdueBooking(Long bookingId, Instant now) {
        int updated = bookingRepository.expireIfOverdue(bookingId, BookingStatus.PENDING, BookingStatus.EXPIRED, now);
        if (updated != 1) {
            return false;
        }
        showtimeSeatRepository.releaseSeatsOfBooking(bookingId, ShowtimeSeatStatus.HELD, ShowtimeSeatStatus.AVAILABLE);
        return true;
    }

    @Transactional
    public void recordFailedPayment(Long bookingId, BigDecimal amount, PaymentMethod method) {
        savePayment(bookingId, amount, method, PaymentStatus.FAILED, null);
    }

    private void savePayment(Long bookingId, BigDecimal amount, PaymentMethod method, PaymentStatus status, Instant paidAt) {
        Payment payment = new Payment();
        payment.setBooking(bookingRepository.getReferenceById(bookingId));
        payment.setAmount(amount);
        payment.setPaymentMethod(method);
        payment.setStatus(status);
        payment.setTransactionId("MOCK-" + UUID.randomUUID());
        payment.setPaidAt(paidAt);
        paymentRepository.save(payment);
    }
}
