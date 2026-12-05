package com.manhthang.cineseat.service.impl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.ShowtimeSeatStatus;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.ShowtimeSeatRepository;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeatHoldWriterTest {

    @Mock
    private ShowtimeSeatRepository showtimeSeatRepository;

    @InjectMocks
    private SeatHoldWriter seatHoldWriter;

    private final Users user = new Users();
    private final Instant now = Instant.parse("2026-11-23T10:00:00Z");
    private final Instant expiresAt = now.plusSeconds(600);

    private final String token = "3f1c-uuid:42";

    @Test
    void markSeatsAsHeld_WhenEveryUpdateHitsOneRow_HoldsAllSeats() {
        when(showtimeSeatRepository.holdSeatIfAvailable(eq(7L), any(), eq(user), eq(token),
                eq(ShowtimeSeatStatus.HELD), eq(ShowtimeSeatStatus.AVAILABLE), eq(now), eq(expiresAt)))
                .thenReturn(1);

        seatHoldWriter.markSeatsAsHeld(user, 7L, List.of(11L, 12L), token, now, expiresAt);

        verify(showtimeSeatRepository).holdSeatIfAvailable(7L, 11L, user, token,
                ShowtimeSeatStatus.HELD, ShowtimeSeatStatus.AVAILABLE, now, expiresAt);
        verify(showtimeSeatRepository).holdSeatIfAvailable(7L, 12L, user, token,
                ShowtimeSeatStatus.HELD, ShowtimeSeatStatus.AVAILABLE, now, expiresAt);
    }

    @Test
    void markSeatsAsHeld_WhenAnUpdateHitsNoRow_ThrowsSoTransactionRollsBack() {
        when(showtimeSeatRepository.holdSeatIfAvailable(eq(7L), eq(11L), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);
        when(showtimeSeatRepository.holdSeatIfAvailable(eq(7L), eq(12L), any(), any(), any(), any(), any(), any()))
                .thenReturn(0);

        assertThatThrownBy(() -> seatHoldWriter.markSeatsAsHeld(user, 7L, List.of(11L, 12L), token, now, expiresAt))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.SEAT_ALREADY_BOOKED);
    }

    @Test
    void markSeatsAsHeld_UpdatesRowsInAscendingSeatOrder() {
        when(showtimeSeatRepository.holdSeatIfAvailable(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);

        seatHoldWriter.markSeatsAsHeld(user, 7L, List.of(12L, 11L), token, now, expiresAt);

        InOrder inOrder = inOrder(showtimeSeatRepository);
        inOrder.verify(showtimeSeatRepository).holdSeatIfAvailable(eq(7L), eq(11L), any(), any(), any(), any(), any(), any());
        inOrder.verify(showtimeSeatRepository).holdSeatIfAvailable(eq(7L), eq(12L), any(), any(), any(), any(), any(), any());
    }

    @Test
    void releaseSeats_ReleasesOnlyHeldSeatsOfThisUserAndToken() {
        when(showtimeSeatRepository.releaseHeldSeats(7L, token, user,
                ShowtimeSeatStatus.HELD, ShowtimeSeatStatus.AVAILABLE))
                .thenReturn(2);

        int released = seatHoldWriter.releaseSeats(user, 7L, token);

        assertThat(released).isEqualTo(2);
    }
}
