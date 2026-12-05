package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.enums.BookingStatus;
import com.manhthang.cineseat.repository.BookingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.PageRequest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingExpiryJobTest {

    private final Instant now = Instant.parse("2026-11-23T10:00:00Z");

    @Mock
    private BookingRepository bookingRepository;
    @Mock
    private SeatHoldWriter seatHoldWriter;

    private BookingExpiryJob job;

    @BeforeEach
    void setUp() {
        job = new BookingExpiryJob(bookingRepository, seatHoldWriter, Clock.fixed(now, ZoneOffset.UTC), 100);
    }

    @Test
    void expireOverdueBookings_ExpiresEachOverdueBookingInABatch() {
        when(bookingRepository.findOverdueIds(BookingStatus.PENDING, now, PageRequest.of(0, 100)))
                .thenReturn(List.of(1L, 2L));
        when(seatHoldWriter.expireOverdueBooking(1L, now)).thenReturn(true);
        when(seatHoldWriter.expireOverdueBooking(2L, now)).thenReturn(true);

        assertThat(job.expireOverdueBookings()).isEqualTo(2);
    }

    @Test
    void expireOverdueBookings_SkipsBookingsAlreadyHandledByAnotherRequest() {
        when(bookingRepository.findOverdueIds(BookingStatus.PENDING, now, PageRequest.of(0, 100)))
                .thenReturn(List.of(1L, 2L));
        when(seatHoldWriter.expireOverdueBooking(1L, now)).thenReturn(false);
        when(seatHoldWriter.expireOverdueBooking(2L, now)).thenReturn(true);

        assertThat(job.expireOverdueBookings()).isEqualTo(1);
    }

    @Test
    void expireOverdueBookings_OneFailureDoesNotStopTheRest() {
        when(bookingRepository.findOverdueIds(BookingStatus.PENDING, now, PageRequest.of(0, 100)))
                .thenReturn(List.of(1L, 2L));
        when(seatHoldWriter.expireOverdueBooking(1L, now)).thenThrow(new DataAccessResourceFailureException("db down"));
        when(seatHoldWriter.expireOverdueBooking(2L, now)).thenReturn(true);

        assertThat(job.expireOverdueBookings()).isEqualTo(1);
        verify(seatHoldWriter).expireOverdueBooking(2L, now);
    }

    @Test
    void expireOverdueBookings_NothingOverdue_DoesNothing() {
        when(bookingRepository.findOverdueIds(BookingStatus.PENDING, now, PageRequest.of(0, 100))).thenReturn(List.of());

        assertThat(job.expireOverdueBookings()).isZero();
        verifyNoInteractions(seatHoldWriter);
    }
}
