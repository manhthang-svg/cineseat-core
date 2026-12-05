package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.entity.Booking;
import com.manhthang.cineseat.entity.BookingSeat;
import com.manhthang.cineseat.entity.Seat;
import com.manhthang.cineseat.entity.Showtime;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SeatHoldWriterTest {

    @Mock
    private ShowtimeSeatRepository showtimeSeatRepository;
    @Mock
    private BookingRepository bookingRepository;
    @Mock
    private BookingSeatRepository bookingSeatRepository;
    @Mock
    private ShowtimeRepository showtimeRepository;
    @Mock
    private SeatRepository seatRepository;

    @InjectMocks
    private SeatHoldWriter seatHoldWriter;

    private final Users user = new Users();
    private final Instant now = Instant.parse("2026-11-23T10:00:00Z");
    private final Instant expiresAt = now.plusSeconds(600);
    private final String token = "3f1c-uuid:42";

    // Insertion order 12 then 11, to check the writer sorts.
    private final Map<Long, BigDecimal> prices = new LinkedHashMap<>(Map.of(
            12L, BigDecimal.valueOf(120_000)));

    @BeforeEach
    void setUp() {
        prices.put(11L, BigDecimal.valueOf(90_000));
        when(showtimeRepository.getReferenceById(7L)).thenReturn(new Showtime());
        when(seatRepository.getReferenceById(any())).thenAnswer(inv -> {
            Seat seat = new Seat();
            seat.setId(inv.getArgument(0));
            return seat;
        });
    }

    @Test
    void createHeldBooking_WhenEverySeatIsFree_CreatesPendingBookingWithItsSeats() {
        when(showtimeSeatRepository.holdSeatIfAvailable(eq(7L), any(), eq(user), eq(token), any(Booking.class),
                eq(ShowtimeSeatStatus.HELD), eq(ShowtimeSeatStatus.AVAILABLE), eq(now), eq(expiresAt)))
                .thenReturn(1);

        Booking booking = seatHoldWriter.createHeldBooking(user, 7L, prices, token, now, expiresAt);

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING);
        assertThat(booking.getUser()).isSameAs(user);
        assertThat(booking.getTotalAmount()).isEqualByComparingTo("210000");
        assertThat(booking.getExpiresAt()).isEqualTo(expiresAt); // same deadline as the hold
        verify(bookingRepository).save(booking);

        // Each seat is held for this booking.
        verify(showtimeSeatRepository).holdSeatIfAvailable(7L, 11L, user, token, booking,
                ShowtimeSeatStatus.HELD, ShowtimeSeatStatus.AVAILABLE, now, expiresAt);
        verify(showtimeSeatRepository).holdSeatIfAvailable(7L, 12L, user, token, booking,
                ShowtimeSeatStatus.HELD, ShowtimeSeatStatus.AVAILABLE, now, expiresAt);

        // Booked seats keep the price at booking time.
        ArgumentCaptor<BookingSeat> saved = ArgumentCaptor.forClass(BookingSeat.class);
        verify(bookingSeatRepository, times(2)).save(saved.capture());
        assertThat(saved.getAllValues())
                .extracting(bs -> bs.getSeat().getId(), BookingSeat::getPrice, BookingSeat::getBooking)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(11L, BigDecimal.valueOf(90_000), booking),
                        org.assertj.core.groups.Tuple.tuple(12L, BigDecimal.valueOf(120_000), booking));
    }

    @Test
    void createHeldBooking_WhenASeatWasTaken_ThrowsSoTheWholeTransactionRollsBack() {
        when(showtimeSeatRepository.holdSeatIfAvailable(eq(7L), eq(11L), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);
        when(showtimeSeatRepository.holdSeatIfAvailable(eq(7L), eq(12L), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(0);

        assertThatThrownBy(() -> seatHoldWriter.createHeldBooking(user, 7L, prices, token, now, expiresAt))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.SEAT_ALREADY_BOOKED);

        verify(bookingSeatRepository, never()).save(any());
    }

    @Test
    void createHeldBooking_UpdatesSeatsInAscendingOrder() {
        when(showtimeSeatRepository.holdSeatIfAvailable(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);

        seatHoldWriter.createHeldBooking(user, 7L, prices, token, now, expiresAt);

        InOrder inOrder = inOrder(showtimeSeatRepository);
        inOrder.verify(showtimeSeatRepository).holdSeatIfAvailable(eq(7L), eq(11L), any(), any(), any(), any(), any(), any(), any());
        inOrder.verify(showtimeSeatRepository).holdSeatIfAvailable(eq(7L), eq(12L), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void cancelPendingBooking_WhenStillPending_CancelsAndFreesSeats() {
        when(bookingRepository.updateStatusIf(5L, BookingStatus.PENDING, BookingStatus.CANCELLED)).thenReturn(1);

        assertThat(seatHoldWriter.cancelPendingBooking(5L)).isTrue();

        verify(showtimeSeatRepository).releaseSeatsOfBooking(5L, ShowtimeSeatStatus.HELD, ShowtimeSeatStatus.AVAILABLE);
    }

    @Test
    void cancelPendingBooking_WhenNoLongerPending_LeavesSeatsAlone() {
        when(bookingRepository.updateStatusIf(5L, BookingStatus.PENDING, BookingStatus.CANCELLED)).thenReturn(0);

        assertThat(seatHoldWriter.cancelPendingBooking(5L)).isFalse();

        verify(showtimeSeatRepository, never()).releaseSeatsOfBooking(any(), any(), any());
    }
}
