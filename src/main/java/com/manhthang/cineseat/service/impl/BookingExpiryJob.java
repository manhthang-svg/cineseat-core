package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.enums.BookingStatus;
import com.manhthang.cineseat.repository.BookingRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

@Slf4j
@Component
public class BookingExpiryJob {
    private final BookingRepository bookingRepository;
    private final SeatHoldWriter seatHoldWriter;
    private final Clock clock;
    private final int batchSize;

    public BookingExpiryJob(BookingRepository bookingRepository, SeatHoldWriter seatHoldWriter, Clock clock,
                            @Value("${booking.expiry.batch-size:100}") int batchSize) {
        this.bookingRepository = bookingRepository;
        this.seatHoldWriter = seatHoldWriter;
        this.clock = clock;
        this.batchSize = batchSize;
    }

    @Scheduled(cron = "${booking.expiry.cron:*/30 * * * * *}", zone = "UTC")
    public int expireOverdueBookings() {
        Instant now = clock.instant();
        List<Long> overdueIds = bookingRepository.findOverdueIds(BookingStatus.PENDING, now, PageRequest.of(0, batchSize));
        int expired = 0;
        for (Long bookingId : overdueIds) {
            try {
                if (seatHoldWriter.expireOverdueBooking(bookingId, now)) {
                    expired++;
                }
            } catch (RuntimeException e) {
                log.warn("Could not expire booking {}; will retry on the next run", bookingId, e);
            }
        }
        if (expired > 0) {
            log.info("Expired {} overdue bookings", expired);
        }
        return expired;
    }
}
