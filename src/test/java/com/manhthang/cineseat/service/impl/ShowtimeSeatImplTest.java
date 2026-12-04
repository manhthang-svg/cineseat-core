package com.manhthang.cineseat.service.impl;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import com.manhthang.cineseat.dto.response.HoldSeatResponse;
import com.manhthang.cineseat.entity.Showtime;
import com.manhthang.cineseat.entity.ShowtimeSeat;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.ShowtimeSeatStatus;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.ShowtimeRepository;
import com.manhthang.cineseat.repository.ShowtimeSeatRepository;
import com.manhthang.cineseat.security.user.CustomUserDetails;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ShowtimeSeatImplTest {

    private static final Long SHOWTIME_ID = 7L;
    private static final Long USER_ID = 42L;

    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private RedisScript<Long> releaseSeatHoldsScript;
    @Mock
    private ShowtimeRepository showtimeRepository;
    @Mock
    private ShowtimeSeatRepository showtimeSeatRepository;
    @Mock
    private SeatHoldWriter seatHoldWriter;

    private ShowtimeSeatImpl showtimeSeatService;
    private final Set<Long> seatIds = new LinkedHashSet<>(List.of(11L, 12L));

    @BeforeEach
    void setUp() {
        showtimeSeatService = new ShowtimeSeatImpl(
                stringRedisTemplate,
                releaseSeatHoldsScript,
                showtimeRepository,
                showtimeSeatRepository,
                seatHoldWriter
        );

        Users user = Users.builder()
                .username("customer")
                .email("customer@example.com")
                .password("password")
                .build();
        user.setId(USER_ID);
        CustomUserDetails principal = new CustomUserDetails(user);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities())
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void holdSeats_Success_LocksRedisMarksDbAndReturnsTotal() {
        givenShowtimeWithSeats(
                seat(ShowtimeSeatStatus.AVAILABLE, 90_000, null),
                seat(ShowtimeSeatStatus.AVAILABLE, 120_000, null));
        givenAllRedisLocksSucceed();

        HoldSeatResponse response = showtimeSeatService.holdSeats(SHOWTIME_ID, seatIds);

        assertThat(response.showtimeId()).isEqualTo(SHOWTIME_ID);
        assertThat(response.seatIds()).containsExactly(11L, 12L);
        assertThat(response.totalPrice()).isEqualByComparingTo("210000");
        assertThat(response.holdToken()).endsWith(":" + USER_ID);
        assertThat(response.expiresAt()).isAfter(Instant.now().plus(ShowtimeSeatImpl.HOLD_TTL).minusSeconds(5));

        // Bug #2: the showtime id (not the showtime_seats id) must reach the UPDATE.
        verify(seatHoldWriter).markSeatsAsHeld(
                argThat(user -> USER_ID.equals(user.getId())),
                eq(SHOWTIME_ID), eq(seatIds), any(Instant.class), eq(response.expiresAt()));
        verify(stringRedisTemplate, never()).execute(eq(releaseSeatHoldsScript), anyList(), any(Object[].class));
    }

    @Test
    void holdSeats_WhenOneLockFails_ReleasesOnlyAcquiredLocksWithTheirToken() {
        givenShowtimeWithSeats(
                seat(ShowtimeSeatStatus.AVAILABLE, 90_000, null),
                seat(ShowtimeSeatStatus.AVAILABLE, 90_000, null));
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(eq("seat:hold:{7}:11"), argThat(this::isUserToken), eq(ShowtimeSeatImpl.HOLD_TTL)))
                .thenReturn(true);
        when(valueOperations.setIfAbsent(eq("seat:hold:{7}:12"), argThat(this::isUserToken), eq(ShowtimeSeatImpl.HOLD_TTL)))
                .thenReturn(false);

        assertThatThrownBy(() -> showtimeSeatService.holdSeats(SHOWTIME_ID, seatIds))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.SEAT_ALREADY_BOOKED);

        verify(stringRedisTemplate).execute(
                eq(releaseSeatHoldsScript),
                eq(List.of("seat:hold:{7}:11")),
                argThat((Object argument) -> isUserToken(argument))
        );
        verify(stringRedisTemplate, never()).delete(List.of("seat:hold:{7}:11"));
        verifyNoInteractions(seatHoldWriter);
    }

    @Test
    void holdSeats_WhenDbUpdateFails_ReleasesAllRedisLocks() {
        givenShowtimeWithSeats(
                seat(ShowtimeSeatStatus.AVAILABLE, 90_000, null),
                seat(ShowtimeSeatStatus.AVAILABLE, 90_000, null));
        givenAllRedisLocksSucceed();
        // Bug #4: SeatHoldWriter throws when an UPDATE matched 0 rows.
        doThrow(new AppException(ErrorCode.SEAT_ALREADY_BOOKED))
                .when(seatHoldWriter).markSeatsAsHeld(any(), any(), any(), any(), any());

        assertThatThrownBy(() -> showtimeSeatService.holdSeats(SHOWTIME_ID, seatIds))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.SEAT_ALREADY_BOOKED);

        verify(stringRedisTemplate).execute(
                eq(releaseSeatHoldsScript),
                eq(List.of("seat:hold:{7}:11", "seat:hold:{7}:12")),
                argThat((Object argument) -> isUserToken(argument))
        );
    }

    @Test
    void holdSeats_WhenPreviousHoldExpired_AllowsTakeover() {
        // Bug #5: an expired HELD seat must not stay locked forever.
        givenShowtimeWithSeats(
                seat(ShowtimeSeatStatus.HELD, 90_000, Instant.now().minusSeconds(60)),
                seat(ShowtimeSeatStatus.AVAILABLE, 90_000, null));
        givenAllRedisLocksSucceed();

        HoldSeatResponse response = showtimeSeatService.holdSeats(SHOWTIME_ID, seatIds);

        assertThat(response.seatIds()).containsExactly(11L, 12L);
        verify(seatHoldWriter).markSeatsAsHeld(any(), eq(SHOWTIME_ID), eq(seatIds), any(), any());
    }

    @Test
    void holdSeats_WhenSeatHeldByActiveHold_RejectsWithoutTouchingRedis() {
        givenShowtimeWithSeats(
                seat(ShowtimeSeatStatus.HELD, 90_000, Instant.now().plusSeconds(300)),
                seat(ShowtimeSeatStatus.AVAILABLE, 90_000, null));

        assertThatThrownBy(() -> showtimeSeatService.holdSeats(SHOWTIME_ID, seatIds))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.SEAT_ALREADY_BOOKED);

        verifyNoInteractions(stringRedisTemplate, seatHoldWriter);
    }

    @Test
    void holdSeats_WhenSeatSold_RejectsWithoutTouchingRedis() {
        givenShowtimeWithSeats(
                seat(ShowtimeSeatStatus.AVAILABLE, 90_000, null),
                seat(ShowtimeSeatStatus.SOLD, 90_000, null));

        assertThatThrownBy(() -> showtimeSeatService.holdSeats(SHOWTIME_ID, seatIds))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.SEAT_ALREADY_BOOKED);

        verifyNoInteractions(stringRedisTemplate, seatHoldWriter);
    }

    @Test
    void holdSeats_WhenSeatNotInShowtime_ThrowsSeatNotFound() {
        givenShowtimeWithSeats(seat(ShowtimeSeatStatus.AVAILABLE, 90_000, null));

        assertThatThrownBy(() -> showtimeSeatService.holdSeats(SHOWTIME_ID, seatIds))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.SEAT_NOT_FOUND);

        verifyNoInteractions(stringRedisTemplate, seatHoldWriter);
    }

    @Test
    void holdSeats_WhenShowtimeMissing_ThrowsShowtimeNotFound() {
        when(showtimeRepository.findByIdAndDeletedFalse(SHOWTIME_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> showtimeSeatService.holdSeats(SHOWTIME_ID, seatIds))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.SHOWTIME_NOT_FOUND);
    }

    private void givenShowtimeWithSeats(ShowtimeSeat... seats) {
        Showtime showtime = new Showtime();
        showtime.setId(SHOWTIME_ID);
        when(showtimeRepository.findByIdAndDeletedFalse(SHOWTIME_ID)).thenReturn(Optional.of(showtime));
        when(showtimeSeatRepository.findByShowtimeIdAndSeatIdInAndDeletedFalse(SHOWTIME_ID, seatIds))
                .thenReturn(List.of(seats));
    }

    private void givenAllRedisLocksSucceed() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(anyString(), anyString(), eq(ShowtimeSeatImpl.HOLD_TTL))).thenReturn(true);
    }

    private ShowtimeSeat seat(ShowtimeSeatStatus status, long price, Instant holdExpiresAt) {
        ShowtimeSeat seat = new ShowtimeSeat();
        seat.setStatus(status);
        seat.setPrice(BigDecimal.valueOf(price));
        seat.setHoldExpiresAt(holdExpiresAt);
        return seat;
    }

    private boolean isUserToken(Object value) {
        return value instanceof String token && token.endsWith(":" + USER_ID);
    }
}
