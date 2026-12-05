package com.manhthang.cineseat.service;

import com.manhthang.cineseat.dto.response.BookingResponse;
import com.manhthang.cineseat.enums.PaymentMethod;

import java.util.Set;

public interface BookingService {

    /** Holds the seats for 10 minutes and creates a PENDING booking with the same deadline. */
    BookingResponse createBooking(Long showtimeId, Set<Long> seatIds);

    /**
     * Cancels a PENDING booking of the current user and frees its seats.
     * Idempotent: an already CANCELLED or EXPIRED booking is left as is.
     */
    void cancelBooking(Long bookingId);

    BookingResponse payBooking(Long bookingId, PaymentMethod method, boolean simulateFailure);
}
