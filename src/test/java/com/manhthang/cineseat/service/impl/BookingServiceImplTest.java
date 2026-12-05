package com.manhthang.cineseat.service.impl;

import com.manhthang.cineseat.dto.response.BookingResponse;
import com.manhthang.cineseat.entity.Booking;
import com.manhthang.cineseat.entity.Seat;
import com.manhthang.cineseat.entity.Showtime;
import com.manhthang.cineseat.entity.ShowtimeSeat;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.BookingStatus;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.PaymentMethod;
import com.manhthang.cineseat.enums.ShowtimeSeatStatus;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.BookingRepository;
import com.manhthang.cineseat.repository.BookingSeatRepository;
import com.manhthang.cineseat.repository.ShowtimeRepository;
import com.manhthang.cineseat.repository.ShowtimeSeatRepository;
import com.manhthang.cineseat.security.user.CustomUserDetails;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingServiceImplTest {

    private static final Long SHOWTIME_ID = 7L;
    private static final Long USER_ID = 42L;
    private static final Long BOOKING_ID = 5L;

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
    private BookingRepository bookingRepository;
    @Mock
    private BookingSeatRepository bookingSeatRepository;
    @Mock
    private SeatHoldWriter seatHoldWriter;

    private BookingServiceImpl bookingService;
    private final Set<Long> seatIds = new LinkedHashSet<>(List.of(11L, 12L));

    @BeforeEach
    void setUp() {
        bookingService = new BookingServiceImpl(
                stringRedisTemplate,
                releaseSeatHoldsScript,
                showtimeRepository,
                showtimeSeatRepository,
                bookingRepository,
                bookingSeatRepository,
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

    // ---------- createBooking ----------

    @Test
    void createBooking_Success_LocksRedisCreatesBookingAndReturnsIt() {
        givenShowtimeWithSeats(
                seat(11L, ShowtimeSeatStatus.AVAILABLE, 90_000, null),
                seat(12L, ShowtimeSeatStatus.AVAILABLE, 120_000, null));
        givenAllRedisLocksSucceed();
        givenWriterCreatesBooking();

        BookingResponse response = bookingService.createBooking(SHOWTIME_ID, seatIds);

        assertThat(response.bookingId()).isEqualTo(BOOKING_ID);
        assertThat(response.showtimeId()).isEqualTo(SHOWTIME_ID);
        assertThat(response.status()).isEqualTo(BookingStatus.PENDING);
        assertThat(response.seatIds()).containsExactly(11L, 12L);
        assertThat(response.totalAmount()).isEqualByComparingTo("210000");
        assertThat(response.expiresAt()).isAfter(Instant.now().plus(BookingServiceImpl.HOLD_TTL).minusSeconds(5));

        // The showtime id (not the showtime_seats id) and the price of each seat reach the writer.
        verify(seatHoldWriter).createHeldBooking(
                argThat(user -> USER_ID.equals(user.getId())),
                eq(SHOWTIME_ID),
                eq(Map.of(11L, BigDecimal.valueOf(90_000), 12L, BigDecimal.valueOf(120_000))),
                argThat(this::isUserToken), any(Instant.class), eq(response.expiresAt()));
        verify(stringRedisTemplate, never()).execute(eq(releaseSeatHoldsScript), anyList(), any(Object[].class));
    }

    @Test
    void createBooking_WhenOneLockFails_ReleasesOnlyAcquiredLocksWithTheirToken() {
        givenShowtimeWithSeats(
                seat(11L, ShowtimeSeatStatus.AVAILABLE, 90_000, null),
                seat(12L, ShowtimeSeatStatus.AVAILABLE, 90_000, null));
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(eq("seat:hold:{7}:11"), argThat(this::isUserToken), eq(BookingServiceImpl.HOLD_TTL)))
                .thenReturn(true);
        when(valueOperations.setIfAbsent(eq("seat:hold:{7}:12"), argThat(this::isUserToken), eq(BookingServiceImpl.HOLD_TTL)))
                .thenReturn(false);

        assertThatThrownBy(() -> bookingService.createBooking(SHOWTIME_ID, seatIds))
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
    void createBooking_WhenDbFails_ReleasesAllRedisLocks() {
        givenShowtimeWithSeats(
                seat(11L, ShowtimeSeatStatus.AVAILABLE, 90_000, null),
                seat(12L, ShowtimeSeatStatus.AVAILABLE, 90_000, null));
        givenAllRedisLocksSucceed();
        doThrow(new AppException(ErrorCode.SEAT_ALREADY_BOOKED))
                .when(seatHoldWriter).createHeldBooking(any(), any(), anyMap(), any(), any(), any());

        assertThatThrownBy(() -> bookingService.createBooking(SHOWTIME_ID, seatIds))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.SEAT_ALREADY_BOOKED);

        verify(stringRedisTemplate).execute(
                eq(releaseSeatHoldsScript),
                eq(List.of("seat:hold:{7}:11", "seat:hold:{7}:12")),
                argThat((Object argument) -> isUserToken(argument))
        );
    }

    @Test
    void createBooking_LocksSeatsInAscendingOrderWhateverTheRequestOrder() {
        Set<Long> unordered = new LinkedHashSet<>(List.of(12L, 11L));
        Showtime showtime = new Showtime();
        showtime.setId(SHOWTIME_ID);
        when(showtimeRepository.findByIdAndDeletedFalse(SHOWTIME_ID)).thenReturn(Optional.of(showtime));
        when(showtimeSeatRepository.findByShowtimeIdAndSeatIdInAndDeletedFalse(SHOWTIME_ID, unordered))
                .thenReturn(List.of(seat(12L, ShowtimeSeatStatus.AVAILABLE, 90_000, null),
                        seat(11L, ShowtimeSeatStatus.AVAILABLE, 90_000, null)));
        givenAllRedisLocksSucceed();
        givenWriterCreatesBooking();

        BookingResponse response = bookingService.createBooking(SHOWTIME_ID, unordered);

        InOrder inOrder = inOrder(valueOperations);
        inOrder.verify(valueOperations).setIfAbsent(eq("seat:hold:{7}:11"), anyString(), any());
        inOrder.verify(valueOperations).setIfAbsent(eq("seat:hold:{7}:12"), anyString(), any());
        assertThat(response.seatIds()).containsExactly(11L, 12L);
    }

    @Test
    void createBooking_WhenPreviousHoldExpired_AllowsTakeover() {
        givenShowtimeWithSeats(
                seat(11L, ShowtimeSeatStatus.HELD, 90_000, Instant.now().minusSeconds(60)),
                seat(12L, ShowtimeSeatStatus.AVAILABLE, 90_000, null));
        givenAllRedisLocksSucceed();
        givenWriterCreatesBooking();

        BookingResponse response = bookingService.createBooking(SHOWTIME_ID, seatIds);

        assertThat(response.seatIds()).containsExactly(11L, 12L);
    }

    @Test
    void createBooking_WhenSeatHeldByActiveHold_RejectsWithoutTouchingRedis() {
        givenShowtimeWithSeats(
                seat(11L, ShowtimeSeatStatus.HELD, 90_000, Instant.now().plusSeconds(300)),
                seat(12L, ShowtimeSeatStatus.AVAILABLE, 90_000, null));

        assertThatThrownBy(() -> bookingService.createBooking(SHOWTIME_ID, seatIds))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.SEAT_ALREADY_BOOKED);

        verifyNoInteractions(stringRedisTemplate, seatHoldWriter);
    }

    @Test
    void createBooking_WhenSeatSold_RejectsWithoutTouchingRedis() {
        givenShowtimeWithSeats(
                seat(11L, ShowtimeSeatStatus.AVAILABLE, 90_000, null),
                seat(12L, ShowtimeSeatStatus.SOLD, 90_000, null));

        assertThatThrownBy(() -> bookingService.createBooking(SHOWTIME_ID, seatIds))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.SEAT_ALREADY_BOOKED);

        verifyNoInteractions(stringRedisTemplate, seatHoldWriter);
    }

    @Test
    void createBooking_WhenSeatNotInShowtime_ThrowsSeatNotFound() {
        givenShowtimeWithSeats(seat(11L, ShowtimeSeatStatus.AVAILABLE, 90_000, null));

        assertThatThrownBy(() -> bookingService.createBooking(SHOWTIME_ID, seatIds))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.SEAT_NOT_FOUND);

        verifyNoInteractions(stringRedisTemplate, seatHoldWriter);
    }

    @Test
    void createBooking_WhenShowtimeMissing_ThrowsShowtimeNotFound() {
        when(showtimeRepository.findByIdAndDeletedFalse(SHOWTIME_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingService.createBooking(SHOWTIME_ID, seatIds))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.SHOWTIME_NOT_FOUND);
    }

    // ---------- cancelBooking ----------

    private static final String HOLD_TOKEN = "3f1c-uuid:" + USER_ID;

    @Test
    void cancelBooking_Pending_CancelsInDbFirstThenReleasesRedisLocksWithToken() {
        givenOwnBooking(BookingStatus.PENDING);
        givenHeldSeats(heldSeat(11L), heldSeat(12L));
        when(seatHoldWriter.cancelPendingBooking(BOOKING_ID)).thenReturn(true);

        bookingService.cancelBooking(BOOKING_ID);

        InOrder inOrder = inOrder(seatHoldWriter, stringRedisTemplate);
        inOrder.verify(seatHoldWriter).cancelPendingBooking(BOOKING_ID);
        // Token-checked Lua script, never a plain DEL.
        inOrder.verify(stringRedisTemplate).execute(
                eq(releaseSeatHoldsScript),
                eq(List.of("seat:hold:{7}:11", "seat:hold:{7}:12")),
                eq(HOLD_TOKEN));
        verify(stringRedisTemplate, never()).delete(anyList());
    }

    @Test
    void cancelBooking_OfAnotherUser_IsNotFound() {
        when(bookingRepository.findByIdAndUserIdAndDeletedFalse(BOOKING_ID, USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingService.cancelBooking(BOOKING_ID))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.BOOKING_NOT_FOUND);

        verifyNoInteractions(seatHoldWriter, stringRedisTemplate);
    }

    @Test
    void cancelBooking_Confirmed_IsRejected() {
        givenOwnBooking(BookingStatus.CONFIRMED);

        assertThatThrownBy(() -> bookingService.cancelBooking(BOOKING_ID))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.BOOKING_NOT_PENDING);

        verifyNoInteractions(seatHoldWriter, stringRedisTemplate);
    }

    @Test
    void cancelBooking_AlreadyCancelledOrExpired_IsANoOp() {
        givenOwnBooking(BookingStatus.EXPIRED);

        bookingService.cancelBooking(BOOKING_ID);

        verifyNoInteractions(seatHoldWriter, stringRedisTemplate);
    }

    @Test
    void cancelBooking_WhenPaidMeanwhile_IsRejectedAndRedisUntouched() {
        givenOwnBooking(BookingStatus.PENDING);
        givenHeldSeats(heldSeat(11L));
        when(seatHoldWriter.cancelPendingBooking(BOOKING_ID)).thenReturn(false);
        Booking paid = booking(BookingStatus.CONFIRMED);
        when(bookingRepository.findById(BOOKING_ID)).thenReturn(Optional.of(paid));

        assertThatThrownBy(() -> bookingService.cancelBooking(BOOKING_ID))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.BOOKING_NOT_PENDING);

        verifyNoInteractions(stringRedisTemplate);
    }

    @Test
    void cancelBooking_WhenRedisFails_StillSucceedsBecauseDbIsReleased() {
        givenOwnBooking(BookingStatus.PENDING);
        givenHeldSeats(heldSeat(11L));
        when(seatHoldWriter.cancelPendingBooking(BOOKING_ID)).thenReturn(true);
        when(stringRedisTemplate.execute(eq(releaseSeatHoldsScript), anyList(), any(Object[].class)))
                .thenThrow(new RedisConnectionFailureException("redis down"));

        assertThatCode(() -> bookingService.cancelBooking(BOOKING_ID)).doesNotThrowAnyException();
    }

    @Test
    void cancelBooking_WhenDbFails_DoesNotTouchRedis() {
        givenOwnBooking(BookingStatus.PENDING);
        givenHeldSeats(heldSeat(11L));
        when(seatHoldWriter.cancelPendingBooking(BOOKING_ID))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        assertThatThrownBy(() -> bookingService.cancelBooking(BOOKING_ID))
                .isInstanceOf(DataAccessResourceFailureException.class);

        verifyNoInteractions(stringRedisTemplate);
    }

    // ---------- payBooking ----------

    @Test
    void payBooking_Pending_ConfirmsAndReturnsConfirmedBooking() {
        givenOwnPendingBooking(Instant.now().plusSeconds(300));
        when(seatHoldWriter.confirmPaidBooking(eq(BOOKING_ID), eq(BigDecimal.valueOf(180_000)),
                eq(PaymentMethod.E_WALLET), any(Instant.class))).thenReturn(true);
        when(bookingSeatRepository.findSeatIdsByBookingId(BOOKING_ID)).thenReturn(List.of(11L, 12L));

        BookingResponse response = bookingService.payBooking(BOOKING_ID, PaymentMethod.E_WALLET, false);

        assertThat(response.status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(response.seatIds()).containsExactly(11L, 12L);
        assertThat(response.totalAmount()).isEqualByComparingTo("180000");
        verify(seatHoldWriter, never()).recordFailedPayment(any(), any(), any());
        verifyNoInteractions(stringRedisTemplate);
    }

    @Test
    void payBooking_AlreadyConfirmed_ReturnsItWithoutPayingAgain() {
        givenOwnBooking(BookingStatus.CONFIRMED);

        BookingResponse response = bookingService.payBooking(BOOKING_ID, PaymentMethod.E_WALLET, false);

        assertThat(response.status()).isEqualTo(BookingStatus.CONFIRMED);
        verifyNoInteractions(seatHoldWriter);
    }

    @Test
    void payBooking_OfAnotherUser_IsNotFound() {
        when(bookingRepository.findByIdAndUserIdAndDeletedFalse(BOOKING_ID, USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingService.payBooking(BOOKING_ID, PaymentMethod.E_WALLET, false))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.BOOKING_NOT_FOUND);
        verifyNoInteractions(seatHoldWriter);
    }

    @Test
    void payBooking_Cancelled_IsRejected() {
        givenOwnBooking(BookingStatus.CANCELLED);

        assertThatThrownBy(() -> bookingService.payBooking(BOOKING_ID, PaymentMethod.E_WALLET, false))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.BOOKING_NOT_PENDING);
        verifyNoInteractions(seatHoldWriter);
    }

    @Test
    void payBooking_PendingButPastDeadline_IsExpired() {
        givenOwnPendingBooking(Instant.now().minusSeconds(1));

        assertThatThrownBy(() -> bookingService.payBooking(BOOKING_ID, PaymentMethod.E_WALLET, false))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.BOOKING_EXPIRED);
        verifyNoInteractions(seatHoldWriter);
    }

    @Test
    void payBooking_SimulatedFailure_RecordsFailedPaymentAndKeepsBookingPending() {
        givenOwnPendingBooking(Instant.now().plusSeconds(300));

        assertThatThrownBy(() -> bookingService.payBooking(BOOKING_ID, PaymentMethod.CREDIT_CARD, true))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.PAYMENT_FAILED);

        verify(seatHoldWriter).recordFailedPayment(BOOKING_ID, BigDecimal.valueOf(180_000), PaymentMethod.CREDIT_CARD);
        verify(seatHoldWriter, never()).confirmPaidBooking(any(), any(), any(), any());
    }

    @Test
    void payBooking_WhenAnotherRequestPaidFirst_ReturnsConfirmed() {
        givenOwnPendingBooking(Instant.now().plusSeconds(300));
        when(seatHoldWriter.confirmPaidBooking(any(), any(), any(), any())).thenReturn(false);
        when(bookingRepository.findById(BOOKING_ID)).thenReturn(Optional.of(booking(BookingStatus.CONFIRMED)));

        BookingResponse response = bookingService.payBooking(BOOKING_ID, PaymentMethod.E_WALLET, false);

        assertThat(response.status()).isEqualTo(BookingStatus.CONFIRMED);
    }

    @Test
    void payBooking_WhenCancelledMeanwhile_IsRejected() {
        givenOwnPendingBooking(Instant.now().plusSeconds(300));
        when(seatHoldWriter.confirmPaidBooking(any(), any(), any(), any())).thenReturn(false);
        when(bookingRepository.findById(BOOKING_ID)).thenReturn(Optional.of(booking(BookingStatus.CANCELLED)));

        assertThatThrownBy(() -> bookingService.payBooking(BOOKING_ID, PaymentMethod.E_WALLET, false))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.BOOKING_NOT_PENDING);
    }

    @Test
    void payBooking_WhenDeadlinePassedMeanwhile_IsExpired() {
        givenOwnPendingBooking(Instant.now().plusSeconds(300));
        when(seatHoldWriter.confirmPaidBooking(any(), any(), any(), any())).thenReturn(false);
        when(bookingRepository.findById(BOOKING_ID)).thenReturn(Optional.of(booking(BookingStatus.PENDING)));

        assertThatThrownBy(() -> bookingService.payBooking(BOOKING_ID, PaymentMethod.E_WALLET, false))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.BOOKING_EXPIRED);
    }

    private void givenOwnPendingBooking(Instant expiresAt) {
        Booking booking = booking(BookingStatus.PENDING);
        booking.setTotalAmount(BigDecimal.valueOf(180_000));
        booking.setExpiresAt(expiresAt);
        when(bookingRepository.findByIdAndUserIdAndDeletedFalse(BOOKING_ID, USER_ID)).thenReturn(Optional.of(booking));
    }

    // ---------- helpers ----------

    private void givenShowtimeWithSeats(ShowtimeSeat... seats) {
        Showtime showtime = new Showtime();
        showtime.setId(SHOWTIME_ID);
        when(showtimeRepository.findByIdAndDeletedFalse(SHOWTIME_ID)).thenReturn(Optional.of(showtime));
        when(showtimeSeatRepository.findByShowtimeIdAndSeatIdInAndDeletedFalse(SHOWTIME_ID, seatIds))
                .thenReturn(List.of(seats));
    }

    private void givenAllRedisLocksSucceed() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(anyString(), anyString(), eq(BookingServiceImpl.HOLD_TTL))).thenReturn(true);
    }

    /** The writer returns a saved booking built from what it receives, like the real one. */
    private void givenWriterCreatesBooking() {
        when(seatHoldWriter.createHeldBooking(any(), any(), anyMap(), anyString(), any(), any()))
                .thenAnswer(inv -> {
                    Map<Long, BigDecimal> prices = inv.getArgument(2);
                    Booking booking = booking(BookingStatus.PENDING);
                    booking.setTotalAmount(prices.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add));
                    booking.setExpiresAt(inv.getArgument(5));
                    return booking;
                });
    }

    private void givenOwnBooking(BookingStatus status) {
        when(bookingRepository.findByIdAndUserIdAndDeletedFalse(BOOKING_ID, USER_ID))
                .thenReturn(Optional.of(booking(status)));
    }

    private void givenHeldSeats(ShowtimeSeat... seats) {
        when(showtimeSeatRepository.findByBookingIdAndStatusAndDeletedFalse(BOOKING_ID, ShowtimeSeatStatus.HELD))
                .thenReturn(List.of(seats));
    }

    private Booking booking(BookingStatus status) {
        Showtime showtime = new Showtime();
        showtime.setId(SHOWTIME_ID);
        Booking booking = new Booking();
        booking.setId(BOOKING_ID);
        booking.setStatus(status);
        booking.setShowtime(showtime);
        return booking;
    }

    private ShowtimeSeat seat(Long seatId, ShowtimeSeatStatus status, long price, Instant holdExpiresAt) {
        Seat seat = new Seat();
        seat.setId(seatId);
        ShowtimeSeat showtimeSeat = new ShowtimeSeat();
        showtimeSeat.setSeat(seat);
        showtimeSeat.setStatus(status);
        showtimeSeat.setPrice(BigDecimal.valueOf(price));
        showtimeSeat.setHoldExpiresAt(holdExpiresAt);
        return showtimeSeat;
    }

    private ShowtimeSeat heldSeat(Long seatId) {
        ShowtimeSeat showtimeSeat = seat(seatId, ShowtimeSeatStatus.HELD, 90_000, Instant.now().plusSeconds(300));
        showtimeSeat.setHoldToken(HOLD_TOKEN);
        return showtimeSeat;
    }

    private boolean isUserToken(Object value) {
        return value instanceof String token && token.endsWith(":" + USER_ID);
    }
}
