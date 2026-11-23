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
import com.manhthang.cineseat.dto.request.HoldSeatRequest;
import com.manhthang.cineseat.entity.Showtime;
import com.manhthang.cineseat.entity.ShowtimeSeat;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.ShowtimeSeatStatus;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.ShowtimeRepository;
import com.manhthang.cineseat.repository.ShowtimeSeatRepository;
import com.manhthang.cineseat.security.user.CustomUserDetails;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ShowtimeSeatImplTest {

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

    private ShowtimeSeatImpl showtimeSeatService;

    @BeforeEach
    void setUp() {
        showtimeSeatService = new ShowtimeSeatImpl(
                stringRedisTemplate,
                releaseSeatHoldsScript,
                showtimeRepository,
                showtimeSeatRepository
        );

        Users user = Users.builder()
                .username("customer")
                .email("customer@example.com")
                .password("password")
                .build();
        user.setId(42L);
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
    void holdSeats_WhenOneLockFails_ReleasesOnlyAcquiredLocksWithTheirToken() {
        Showtime showtime = new Showtime();
        showtime.setId(7L);
        ShowtimeSeat firstSeat = availableSeat();
        ShowtimeSeat secondSeat = availableSeat();
        Set<Long> seatIds = new LinkedHashSet<>(List.of(11L, 12L));

        when(showtimeRepository.findByIdAndDeletedFalse(7L)).thenReturn(Optional.of(showtime));
        when(showtimeSeatRepository.findByShowtimeIdAndSeatIdInAndDeletedFalse(7L, seatIds))
                .thenReturn(List.of(firstSeat, secondSeat));
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(eq("seat:hold:{7}:11"), argThat(this::isUserToken), eq(Duration.ofMinutes(10))))
                .thenReturn(true);
        when(valueOperations.setIfAbsent(eq("seat:hold:{7}:12"), argThat(this::isUserToken), eq(Duration.ofMinutes(10))))
                .thenReturn(false);

        assertThatThrownBy(() -> showtimeSeatService.holdSeats(new HoldSeatRequest(7L, seatIds)))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.SEAT_ALREADY_BOOKED);

        verify(stringRedisTemplate).execute(
                eq(releaseSeatHoldsScript),
                eq(List.of("seat:hold:{7}:11")),
                argThat((Object argument) -> isUserToken(argument))
        );
        verify(stringRedisTemplate, never()).delete(List.of("seat:hold:{7}:11"));
    }

    private ShowtimeSeat availableSeat() {
        ShowtimeSeat seat = new ShowtimeSeat();
        seat.setStatus(ShowtimeSeatStatus.AVAILABLE);
        return seat;
    }

    private boolean isUserToken(Object value) {
        return value instanceof String token && token.endsWith(":42");
    }
}
