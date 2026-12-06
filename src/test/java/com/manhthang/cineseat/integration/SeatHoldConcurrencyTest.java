package com.manhthang.cineseat.integration;

import com.manhthang.cineseat.dto.response.BookingDetailResponse;
import com.manhthang.cineseat.dto.response.BookingResponse;
import com.manhthang.cineseat.dto.response.PageResponse;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.BookingStatus;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.enums.PaymentMethod;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.UserRepository;
import com.manhthang.cineseat.security.user.CustomUserDetails;
import com.manhthang.cineseat.service.BookingQueryService;
import com.manhthang.cineseat.service.BookingService;
import com.manhthang.cineseat.service.impl.BookingExpiryJob;
import com.manhthang.cineseat.service.impl.SeatHoldWriter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves the booking rules under real concurrency, against real MySQL and Redis.
 *
 * <p>Calls go through the Spring services (real proxies, transactions, Redis, Lua script).
 * Each thread is signed in as a different user. A {@link CountDownLatch} makes all
 * threads start at the same moment, so the requests really race each other.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SeatHoldConcurrencyTest extends AbstractIntegrationTest {

    private static final int USERS = 50;

    @Autowired
    private BookingService bookingService;
    @Autowired
    private BookingQueryService bookingQueryService;
    @Autowired
    private SeatHoldWriter seatHoldWriter;
    @Autowired
    private BookingExpiryJob bookingExpiryJob;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private JdbcTemplate jdbc;

    private final List<Users> users = new ArrayList<>();
    private Long showtimeId;
    private List<Long> seatIds;

    @BeforeAll
    void createUsersAndPickShowtime() {
        for (int i = 0; i < USERS; i++) {
            String username = "race-user-" + i;
            users.add(userRepository.findByUsernameAndDeletedFalse(username)
                    .orElseGet(() -> userRepository.save(Users.builder()
                            .username(username)
                            .email(username + "@test.local")
                            .password("not-used")
                            .build())));
        }

        // Any seeded showtime with at least 5 seats (seed data from the Flyway migrations).
        showtimeId = jdbc.queryForObject("""
                SELECT showtime_id FROM showtime_seats
                WHERE deleted = false
                GROUP BY showtime_id HAVING COUNT(*) >= 5
                ORDER BY showtime_id LIMIT 1
                """, Long.class);
        seatIds = jdbc.queryForList(
                "SELECT seat_id FROM showtime_seats WHERE showtime_id = ? AND deleted = false ORDER BY seat_id LIMIT 5",
                Long.class, showtimeId);
        assertThat(seatIds).hasSize(5);
    }

    @BeforeEach
    void resetSeatsBookingsAndRedis() {
        jdbc.update("""
                UPDATE showtime_seats
                SET status = 'AVAILABLE', hold_by = NULL, hold_expires_at = NULL, hold_token = NULL, booking_id = NULL
                WHERE showtime_id = ?
                """, showtimeId);
        jdbc.update("DELETE p FROM payments p JOIN bookings b ON b.id = p.booking_id WHERE b.showtime_id = ?",
                showtimeId);
        jdbc.update("DELETE bs FROM booking_seats bs JOIN bookings b ON b.id = bs.booking_id WHERE b.showtime_id = ?",
                showtimeId);
        jdbc.update("DELETE FROM bookings WHERE showtime_id = ?", showtimeId);
        redis.execute((RedisCallback<Void>) connection -> {
            connection.serverCommands().flushAll();
            return null;
        });
    }

    // ------------------------------------------------------------------ tests

    @Test
    void fiftyUsersBookTheSameSeat_ExactlyOneWins() throws Exception {
        Long seat = seatIds.getFirst();

        List<Outcome<BookingResponse>> outcomes = runConcurrently(USERS,
                i -> () -> asUser(users.get(i), () -> bookingService.createBooking(showtimeId, Set.of(seat))));

        List<BookingResponse> winners = successes(outcomes);
        assertThat(winners).hasSize(1);
        assertAllFailuresAreSeatTaken(outcomes, USERS - 1);

        BookingResponse winner = winners.getFirst();
        assertThat(heldSeats()).containsExactly(Map.entry(seat, winner.bookingId()));
        // Losers left no booking behind: their transactions rolled back.
        assertThat(pendingBookingIds()).containsExactly(winner.bookingId());
        assertThat(redis.opsForValue().get(holdKey(seat))).isEqualTo(holdTokenOf(seat));
    }

    @Test
    void overlappingMultiSeatBookings_AreAllOrNothing() throws Exception {
        // Each request wants 2 neighbouring seats; neighbouring requests share one seat.
        List<Set<Long>> wanted = new ArrayList<>();
        for (int i = 0; i < USERS; i++) {
            wanted.add(new LinkedHashSet<>(List.of(seatIds.get(i % 5), seatIds.get((i + 1) % 5))));
        }

        List<Outcome<BookingResponse>> outcomes = runConcurrently(USERS,
                i -> () -> asUser(users.get(i), () -> bookingService.createBooking(showtimeId, wanted.get(i))));

        List<BookingResponse> winners = successes(outcomes);
        assertThat(winners).isNotEmpty();
        assertAllFailuresAreSeatTaken(outcomes, USERS - winners.size());

        // No partial booking: the HELD seats are exactly the seats of the winners' bookings.
        Map<Long, Long> expected = new HashMap<>();
        for (BookingResponse winner : winners) {
            winner.seatIds().forEach(seat -> assertThat(expected.put(seat, winner.bookingId()))
                    .as("seat %s given to two bookings", seat).isNull());
        }
        assertThat(heldSeats()).isEqualTo(expected);
        assertThat(pendingBookingIds()).containsExactlyInAnyOrderElementsOf(
                winners.stream().map(BookingResponse::bookingId).toList());

        // Losers released their Redis locks: only the winners' locks remain.
        for (Long seat : seatIds) {
            assertThat(redis.opsForValue().get(holdKey(seat))).isEqualTo(expected.containsKey(seat) ? holdTokenOf(seat) : null);
        }
    }

    @Test
    void withoutTheRedisLayer_TheDatabaseAloneStillAllowsOnlyOneBooking() throws Exception {
        // Simulates Redis losing its locks (restart, failover): every request reaches MySQL.
        Long seat = seatIds.getFirst();
        Instant now = Instant.now();

        List<Outcome<Integer>> outcomes = runConcurrently(USERS, i -> () -> {
            seatHoldWriter.createHeldBooking(users.get(i), showtimeId, Map.of(seat, BigDecimal.TEN),
                    "token-" + i, now, now.plusSeconds(600));
            return i;
        });

        assertThat(successes(outcomes)).hasSize(1);
        assertAllFailuresAreSeatTaken(outcomes, USERS - 1);
        assertThat(heldSeats()).hasSize(1).containsKey(seat);
        assertThat(pendingBookingIds()).hasSize(1);
    }

    @Test
    void withoutTheRedisLayer_OverlappingBookingsInReverseOrder_NeverDeadlock() throws Exception {
        // Every transaction wants all 5 seats; the writer must lock them in one fixed order.
        Map<Long, BigDecimal> allSeats = new HashMap<>();
        seatIds.forEach(seat -> allSeats.put(seat, BigDecimal.TEN));
        Instant now = Instant.now();

        List<Outcome<Integer>> outcomes = runConcurrently(USERS, i -> () -> {
            seatHoldWriter.createHeldBooking(users.get(i), showtimeId, allSeats,
                    "token-" + i, now, now.plusSeconds(600));
            return i;
        });

        assertThat(successes(outcomes)).hasSize(1);
        assertAllFailuresAreSeatTaken(outcomes, USERS - 1);
        assertThat(heldSeats()).hasSize(5);
    }

    @Test
    void cancelledBooking_FreesTheSeat_AndOnlyTheOwnerCanCancel() {
        Users alice = users.get(0);
        Users bob = users.get(1);
        Long seat = seatIds.getFirst();

        BookingResponse aliceBooking = asUser(alice, () -> bookingService.createBooking(showtimeId, Set.of(seat)));
        assertFailsWith(ErrorCode.SEAT_ALREADY_BOOKED,
                () -> asUser(bob, () -> bookingService.createBooking(showtimeId, Set.of(seat))));

        // Bob cannot even see Alice's booking.
        assertFailsWith(ErrorCode.BOOKING_NOT_FOUND, () -> asUser(bob, () -> {
            bookingService.cancelBooking(aliceBooking.bookingId());
            return null;
        }));
        assertThat(heldSeats()).containsEntry(seat, aliceBooking.bookingId());

        // Alice cancels: seat free in MySQL, lock gone in Redis. Cancelling twice is a no-op.
        asUser(alice, () -> {
            bookingService.cancelBooking(aliceBooking.bookingId());
            bookingService.cancelBooking(aliceBooking.bookingId());
            return null;
        });
        assertThat(heldSeats()).isEmpty();
        assertThat(bookingStatus(aliceBooking.bookingId())).isEqualTo("CANCELLED");
        assertThat(redis.hasKey(holdKey(seat))).isFalse();

        BookingResponse bobBooking = asUser(bob, () -> bookingService.createBooking(showtimeId, Set.of(seat)));
        assertThat(heldSeats()).containsEntry(seat, bobBooking.bookingId());
    }

    @Test
    void expiredBookingTakenOver_OldOwnerCancellingLate_DoesNotFreeTheNewBooking() {
        Users alice = users.get(0);
        Users bob = users.get(1);
        Long seat = seatIds.getFirst();

        BookingResponse aliceBooking = asUser(alice, () -> bookingService.createBooking(showtimeId, Set.of(seat)));

        // Alice's 10 minutes pass: the DB hold is expired and the Redis TTL removed the lock.
        // Shifted in SQL so no JVM/DB time zone conversion is involved.
        jdbc.update("""
                UPDATE showtime_seats SET hold_expires_at = hold_expires_at - INTERVAL 1 HOUR
                WHERE showtime_id = ? AND seat_id = ?
                """, showtimeId, seat);
        redis.delete(holdKey(seat));

        BookingResponse bobBooking = asUser(bob, () -> bookingService.createBooking(showtimeId, Set.of(seat)));
        String bobToken = holdTokenOf(seat);

        // Alice comes back late and cancels her old booking.
        asUser(alice, () -> {
            bookingService.cancelBooking(aliceBooking.bookingId());
            return null;
        });

        // Bob keeps the seat in MySQL, and his Redis lock was not deleted.
        assertThat(heldSeats()).containsExactly(Map.entry(seat, bobBooking.bookingId()));
        assertThat(redis.opsForValue().get(holdKey(seat))).isEqualTo(bobToken);
        assertThat(bookingStatus(bobBooking.bookingId())).isEqualTo("PENDING");
    }

    @Test
    void sameBookingPaidManyTimesAtOnce_IsChargedOnce() throws Exception {
        Users alice = users.get(0);
        BookingResponse booking = asUser(alice,
                () -> bookingService.createBooking(showtimeId, Set.of(seatIds.get(0), seatIds.get(1))));

        List<Outcome<BookingResponse>> outcomes = runConcurrently(10, i -> () -> asUser(alice,
                () -> bookingService.payBooking(booking.bookingId(), PaymentMethod.E_WALLET, false)));

        assertThat(successes(outcomes)).hasSize(10)
                .allSatisfy(response -> assertThat(response.status()).isEqualTo(BookingStatus.CONFIRMED));
        assertThat(paymentStatuses(booking.bookingId())).containsExactly("SUCCESS");
        assertThat(soldSeats()).containsExactlyInAnyOrder(seatIds.get(0), seatIds.get(1));
        assertThat(heldSeats()).isEmpty();
    }

    @Test
    void payAndCancelAtTheSameTime_ExactlyOneWins() throws Exception {
        Users alice = users.get(0);
        for (Long seat : seatIds) {
            BookingResponse booking = asUser(alice, () -> bookingService.createBooking(showtimeId, Set.of(seat)));

            List<Outcome<String>> outcomes = runConcurrently(2, i -> () -> asUser(alice, () -> {
                if (i == 0) {
                    bookingService.payBooking(booking.bookingId(), PaymentMethod.E_WALLET, false);
                    return "paid";
                }
                bookingService.cancelBooking(booking.bookingId());
                return "cancelled";
            }));

            List<String> winners = successes(outcomes);
            assertThat(winners).hasSize(1);
            assertThat(outcomes.stream().map(Outcome::error).filter(e -> e != null).toList())
                    .singleElement()
                    .isInstanceOf(AppException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.BOOKING_NOT_PENDING);

            if (winners.getFirst().equals("paid")) {
                assertThat(bookingStatus(booking.bookingId())).isEqualTo("CONFIRMED");
                assertThat(soldSeats()).contains(seat);
                assertThat(paymentStatuses(booking.bookingId())).containsExactly("SUCCESS");
            } else {
                assertThat(bookingStatus(booking.bookingId())).isEqualTo("CANCELLED");
                assertThat(soldSeats()).doesNotContain(seat);
                assertThat(paymentStatuses(booking.bookingId())).isEmpty();
            }
            assertThat(heldSeats()).doesNotContainKey(seat);
        }
    }

    @Test
    void failedPayment_KeepsSeatsHeldAndCanBeRetried() {
        Users alice = users.get(0);
        Long seat = seatIds.getFirst();
        BookingResponse booking = asUser(alice, () -> bookingService.createBooking(showtimeId, Set.of(seat)));

        assertFailsWith(ErrorCode.PAYMENT_FAILED, () -> asUser(alice,
                () -> bookingService.payBooking(booking.bookingId(), PaymentMethod.CREDIT_CARD, true)));
        assertThat(bookingStatus(booking.bookingId())).isEqualTo("PENDING");
        assertThat(heldSeats()).containsExactly(Map.entry(seat, booking.bookingId()));

        asUser(alice, () -> bookingService.payBooking(booking.bookingId(), PaymentMethod.CREDIT_CARD, false));
        assertThat(paymentStatuses(booking.bookingId())).containsExactly("FAILED", "SUCCESS");
        assertThat(soldSeats()).containsExactly(seat);
    }

    @Test
    void expiredBookingTakenOver_LatePaymentFails_AndNewOwnerKeepsTheSeat() {
        Users alice = users.get(0);
        Users bob = users.get(1);
        Long seat = seatIds.getFirst();
        BookingResponse aliceBooking = asUser(alice, () -> bookingService.createBooking(showtimeId, Set.of(seat)));

        jdbc.update("UPDATE bookings SET expires_at = expires_at - INTERVAL 1 HOUR WHERE id = ?", aliceBooking.bookingId());
        jdbc.update("""
                UPDATE showtime_seats SET hold_expires_at = hold_expires_at - INTERVAL 1 HOUR
                WHERE showtime_id = ? AND seat_id = ?
                """, showtimeId, seat);
        redis.delete(holdKey(seat));
        BookingResponse bobBooking = asUser(bob, () -> bookingService.createBooking(showtimeId, Set.of(seat)));

        assertFailsWith(ErrorCode.BOOKING_EXPIRED, () -> asUser(alice,
                () -> bookingService.payBooking(aliceBooking.bookingId(), PaymentMethod.E_WALLET, false)));

        // Even if the deadline check passed (clock skew), selling a seat Alice no longer holds rolls everything back.
        assertFailsWith(ErrorCode.BOOKING_EXPIRED, () -> seatHoldWriter.confirmPaidBooking(
                aliceBooking.bookingId(), BigDecimal.TEN, PaymentMethod.E_WALLET, Instant.now().minusSeconds(7200)));

        assertThat(bookingStatus(aliceBooking.bookingId())).isEqualTo("PENDING");
        assertThat(paymentStatuses(aliceBooking.bookingId())).isEmpty();
        assertThat(heldSeats()).containsExactly(Map.entry(seat, bobBooking.bookingId()));
        assertThat(soldSeats()).isEmpty();
    }

    @Test
    void expiryJob_ExpiresOnlyOverdueBookingsAndFreesTheirSeats() {
        BookingResponse overdue = asUser(users.get(0),
                () -> bookingService.createBooking(showtimeId, Set.of(seatIds.get(0), seatIds.get(1))));
        BookingResponse active = asUser(users.get(1), () -> bookingService.createBooking(showtimeId, Set.of(seatIds.get(2))));
        makeOverdue(overdue.bookingId());

        assertThat(bookingExpiryJob.expireOverdueBookings()).isEqualTo(1);

        assertThat(bookingStatus(overdue.bookingId())).isEqualTo("EXPIRED");
        assertThat(bookingStatus(active.bookingId())).isEqualTo("PENDING");
        assertThat(heldSeats()).containsExactly(Map.entry(seatIds.get(2), active.bookingId()));
        assertThat(bookingExpiryJob.expireOverdueBookings()).isZero();
    }

    @Test
    void expiryJobOnManyInstancesAtOnce_ExpiresEachBookingOnce() throws Exception {
        List<Long> bookingIds = new ArrayList<>();
        for (int i = 0; i < seatIds.size(); i++) {
            Long seat = seatIds.get(i);
            BookingResponse booking = asUser(users.get(i), () -> bookingService.createBooking(showtimeId, Set.of(seat)));
            makeOverdue(booking.bookingId());
            bookingIds.add(booking.bookingId());
        }

        List<Outcome<Integer>> outcomes = runConcurrently(5, i -> bookingExpiryJob::expireOverdueBookings);

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        assertThat(successes(outcomes).stream().mapToInt(Integer::intValue).sum()).isEqualTo(seatIds.size());
        assertThat(bookingIds).allSatisfy(id -> assertThat(bookingStatus(id)).isEqualTo("EXPIRED"));
        assertThat(heldSeats()).isEmpty();
    }

    @Test
    void expiryJobAndPaymentAtTheSameTime_ExactlyOneWins() throws Exception {
        for (Long seat : seatIds) {
            BookingResponse booking = asUser(users.get(0), () -> bookingService.createBooking(showtimeId, Set.of(seat)));
            makeOverdue(booking.bookingId());
            // A payment whose clock is behind still sees the booking as not overdue, so both are eligible.
            Instant lateClock = Instant.now().minusSeconds(7200);

            List<Outcome<Boolean>> outcomes = runConcurrently(2, i -> () -> i == 0
                    ? seatHoldWriter.confirmPaidBooking(booking.bookingId(), BigDecimal.TEN, PaymentMethod.E_WALLET, lateClock)
                    : seatHoldWriter.expireOverdueBooking(booking.bookingId(), Instant.now()));

            assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
            boolean paid = outcomes.get(0).value();
            boolean expired = outcomes.get(1).value();
            assertThat(paid ^ expired).as("exactly one of pay / expire wins").isTrue();

            if (paid) {
                assertThat(bookingStatus(booking.bookingId())).isEqualTo("CONFIRMED");
                assertThat(soldSeats()).contains(seat);
                assertThat(paymentStatuses(booking.bookingId())).containsExactly("SUCCESS");
            } else {
                assertThat(bookingStatus(booking.bookingId())).isEqualTo("EXPIRED");
                assertThat(soldSeats()).doesNotContain(seat);
                assertThat(paymentStatuses(booking.bookingId())).isEmpty();
            }
            assertThat(heldSeats()).doesNotContainKey(seat);
        }
    }

    @Test
    void expiryJob_DoesNotFreeASeatAlreadyTakenOverByAnotherBooking() {
        Long seat = seatIds.getFirst();
        BookingResponse aliceBooking = asUser(users.get(0), () -> bookingService.createBooking(showtimeId, Set.of(seat)));
        makeOverdue(aliceBooking.bookingId());
        redis.delete(holdKey(seat));
        BookingResponse bobBooking = asUser(users.get(1), () -> bookingService.createBooking(showtimeId, Set.of(seat)));

        assertThat(bookingExpiryJob.expireOverdueBookings()).isEqualTo(1);

        assertThat(bookingStatus(aliceBooking.bookingId())).isEqualTo("EXPIRED");
        assertThat(heldSeats()).containsExactly(Map.entry(seat, bobBooking.bookingId()));
    }

    @Test
    void bookingHistory_ShowsOnlyMyBookingsNewestFirstWithSeatsAndPayment() {
        Users alice = users.get(0);
        Users bob = users.get(1);
        BookingResponse paid = asUser(alice,
                () -> bookingService.createBooking(showtimeId, Set.of(seatIds.get(0), seatIds.get(1))));
        asUser(alice, () -> bookingService.payBooking(paid.bookingId(), PaymentMethod.BANK_TRANSFER, false));
        BookingResponse cancelled = asUser(alice, () -> bookingService.createBooking(showtimeId, Set.of(seatIds.get(2))));
        asUser(alice, () -> {
            bookingService.cancelBooking(cancelled.bookingId());
            return null;
        });
        asUser(bob, () -> bookingService.createBooking(showtimeId, Set.of(seatIds.get(3))));

        PageResponse<BookingDetailResponse> history = asUser(alice, () -> bookingQueryService.getMyBookings(0, 10));

        assertThat(history.content()).extracting(BookingDetailResponse::bookingId)
                .containsExactly(cancelled.bookingId(), paid.bookingId());
        BookingDetailResponse paidDetail = history.content().get(1);
        assertThat(paidDetail.status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(paidDetail.movieTitle()).isNotBlank();
        assertThat(paidDetail.cinemaName()).isNotBlank();
        assertThat(paidDetail.seats()).extracting(seat -> seat.seatId())
                .containsExactlyInAnyOrder(seatIds.get(0), seatIds.get(1));
        assertThat(paidDetail.paymentMethod()).isEqualTo(PaymentMethod.BANK_TRANSFER);
        assertThat(paidDetail.paidAt()).isNotNull();
        assertThat(history.content().get(0).status()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(history.content().get(0).paidAt()).isNull();

        assertThat(asUser(alice, () -> bookingQueryService.getMyBooking(paid.bookingId())).seats()).hasSize(2);
        assertFailsWith(ErrorCode.BOOKING_NOT_FOUND,
                () -> asUser(bob, () -> bookingQueryService.getMyBooking(paid.bookingId())));
    }

    // ---------------------------------------------------------------- helpers

    private record Outcome<T>(T value, Throwable error) {
    }

    /** Runs {@code count} tasks in parallel threads that all start at the same moment. */
    private <T> List<Outcome<T>> runConcurrently(int count, IntFunction<Callable<T>> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                Callable<T> callable = task.apply(i);
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return callable.call();
                }));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).isTrue();
            start.countDown(); // release every thread at once

            List<Outcome<T>> outcomes = new ArrayList<>();
            for (Future<T> future : futures) {
                try {
                    outcomes.add(new Outcome<>(future.get(60, TimeUnit.SECONDS), null));
                } catch (ExecutionException e) {
                    outcomes.add(new Outcome<>(null, e.getCause()));
                }
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    private <T> T asUser(Users user, Callable<T> action) {
        CustomUserDetails principal = new CustomUserDetails(user);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
        try {
            return action.call();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static <T> List<T> successes(List<Outcome<T>> outcomes) {
        return outcomes.stream().filter(o -> o.error() == null).map(Outcome::value).toList();
    }

    /** Every loser must get the normal business error, never a deadlock or another failure. */
    private static void assertAllFailuresAreSeatTaken(List<? extends Outcome<?>> outcomes, int expectedFailures) {
        List<Throwable> errors = outcomes.stream().map(Outcome::error).filter(e -> e != null).toList();
        assertThat(errors).hasSize(expectedFailures);
        assertThat(errors).allSatisfy(error -> assertThat(error)
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.SEAT_ALREADY_BOOKED));
    }

    private static void assertFailsWith(ErrorCode expected, Runnable action) {
        try {
            action.run();
        } catch (AppException e) {
            assertThat(e).hasFieldOrPropertyWithValue("errorCode", expected);
            return;
        }
        throw new AssertionError("Expected " + expected);
    }

    /** HELD seats of the test showtime: seat id -> booking id. */
    private Map<Long, Long> heldSeats() {
        Map<Long, Long> held = new HashMap<>();
        jdbc.query("SELECT seat_id, booking_id FROM showtime_seats WHERE showtime_id = ? AND status = 'HELD'",
                rs -> {
                    held.put(rs.getLong("seat_id"), rs.getLong("booking_id"));
                }, showtimeId);
        return held;
    }

    private List<Long> pendingBookingIds() {
        return jdbc.queryForList("SELECT id FROM bookings WHERE showtime_id = ? AND status = 'PENDING'",
                Long.class, showtimeId);
    }

    private void makeOverdue(Long bookingId) {
        jdbc.update("UPDATE bookings SET expires_at = expires_at - INTERVAL 1 HOUR WHERE id = ?", bookingId);
        jdbc.update("UPDATE showtime_seats SET hold_expires_at = hold_expires_at - INTERVAL 1 HOUR WHERE booking_id = ?",
                bookingId);
    }

    private List<Long> soldSeats() {
        return jdbc.queryForList("SELECT seat_id FROM showtime_seats WHERE showtime_id = ? AND status = 'SOLD'",
                Long.class, showtimeId);
    }

    private List<String> paymentStatuses(Long bookingId) {
        return jdbc.queryForList("SELECT status FROM payments WHERE booking_id = ? ORDER BY id", String.class, bookingId);
    }

    private String bookingStatus(Long bookingId) {
        return jdbc.queryForObject("SELECT status FROM bookings WHERE id = ?", String.class, bookingId);
    }

    private String holdTokenOf(Long seatId) {
        return jdbc.queryForObject("SELECT hold_token FROM showtime_seats WHERE showtime_id = ? AND seat_id = ?",
                String.class, showtimeId, seatId);
    }

    private String holdKey(Long seatId) {
        return "seat:hold:{" + showtimeId + "}:" + seatId;
    }
}
