package com.manhthang.cineseat.dto.response;

import com.manhthang.cineseat.enums.BookingStatus;
import com.manhthang.cineseat.enums.PaymentMethod;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record BookingDetailResponse(
        Long bookingId,
        BookingStatus status,
        BigDecimal totalAmount,
        Instant createdAt,
        Instant expiresAt,
        Long showtimeId,
        Instant startTime,
        Instant endTime,
        Long movieId,
        String movieTitle,
        String moviePosterUrl,
        String cinemaName,
        String cinemaAddress,
        String roomName,
        List<BookedSeatResponse> seats,
        PaymentMethod paymentMethod,
        Instant paidAt
) {
}
