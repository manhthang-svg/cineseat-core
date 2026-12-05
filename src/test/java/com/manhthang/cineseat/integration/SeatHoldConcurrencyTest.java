package com.manhthang.cineseat.integration;

import com.manhthang.cineseat.dto.response.HoldSeatResponse;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.enums.ErrorCode;
import com.manhthang.cineseat.exceptions.AppException;
import com.manhthang.cineseat.repository.UserRepository;
import com.manhthang.cineseat.security.user.CustomUserDetails;
import com.manhthang.cineseat.service.ShowtimeSeatService;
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
 * Proves the seat hold rules under real concurrency, against real MySQL and Redis.
 *
 * <p>Calls go through the Spring services (real proxies, transactions, Redis, Lua script).
 * Each thread is signed in as a different user. A {@link CountDownLatch} makes all
 * threads start at the same moment, so the requests really race each other.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SeatHoldConcurrencyTest extends AbstractIntegrationTest {

    private static final int USERS = 50;

    @Autowired
    private ShowtimeSeatService showtimeSeatService;
    @Autowired
    private SeatHoldWriter seatHoldWriter;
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
    void resetSeatsAndRedis() {
        jdbc.update("""
                UPDATE showtime_seats
                SET status = 'AVAILABLE', hold_by = NULL, hold_expires_at = NULL, hold_token = NULL
                WHERE showtime_id = ?
                """, showtimeId);
        redis.execute((RedisCallback<Void>) connection -> {
            connection.serverCommands().flushAll();
            return null;
        });
    }

    // ------------------------------------------------------------------ tests

    @Test
    void fiftyUsersHoldTheSameSeat_ExactlyOneWins() throws Exception {
        Long seat = seatIds.getFirst();

        List<Outcome<HoldSeatResponse>> outcomes = runConcurrently(USERS,
                i -> () -> asUser(users.get(i), () -> showtimeSeatService.holdSeats(showtimeId, Set.of(seat))));

        List<HoldSeatResponse> winners = successes(outcomes);
        assertThat(winners).hasSize(1);
        assertAllFailuresAreSeatTaken(outcomes, USERS - 1);

        HoldSeatResponse winner = winners.getFirst();
        assertThat(heldSeats()).containsExactly(Map.entry(seat, winner.holdToken()));
        assertThat(redis.opsForValue().get(holdKey(seat))).isEqualTo(winner.holdToken());
    }

    @Test
    void overlappingMultiSeatHolds_AreAllOrNothing() throws Exception {
        // Each request wants 2 neighbouring seats; neighbouring requests share one seat.
        List<Set<Long>> wanted = new ArrayList<>();
        for (int i = 0; i < USERS; i++) {
            wanted.add(new LinkedHashSet<>(List.of(seatIds.get(i % 5), seatIds.get((i + 1) % 5))));
        }

        List<Outcome<HoldSeatResponse>> outcomes = runConcurrently(USERS,
                i -> () -> asUser(users.get(i), () -> showtimeSeatService.holdSeats(showtimeId, wanted.get(i))));

        List<HoldSeatResponse> winners = successes(outcomes);
        assertThat(winners).isNotEmpty();
        assertAllFailuresAreSeatTaken(outcomes, USERS - winners.size());

        // No partial hold: the HELD seats are exactly the seats of the winners, each with its own token.
        Map<Long, String> expected = new HashMap<>();
        for (HoldSeatResponse winner : winners) {
            winner.seatIds().forEach(seat -> assertThat(expected.put(seat, winner.holdToken()))
                    .as("seat %s given to two holds", seat).isNull());
        }
        assertThat(heldSeats()).isEqualTo(expected);

        // Losers released their Redis locks: only the winners' locks remain.
        for (Long seat : seatIds) {
            assertThat(redis.opsForValue().get(holdKey(seat))).isEqualTo(expected.get(seat));
        }
    }

    @Test
    void withoutTheRedisLayer_TheDatabaseAloneStillAllowsOnlyOneHold() throws Exception {
        // Simulates Redis losing its locks (restart, failover): every request reaches MySQL.
        Long seat = seatIds.getFirst();
        Instant now = Instant.now();

        List<Outcome<Integer>> outcomes = runConcurrently(USERS, i -> () -> {
            seatHoldWriter.markSeatsAsHeld(users.get(i), showtimeId, List.of(seat),
                    "token-" + i, now, now.plusSeconds(600));
            return i;
        });

        assertThat(successes(outcomes)).hasSize(1);
        assertAllFailuresAreSeatTaken(outcomes, USERS - 1);
        assertThat(heldSeats()).hasSize(1).containsKey(seat);
    }

    @Test
    void withoutTheRedisLayer_OverlappingHoldsInReverseOrder_NeverDeadlock() throws Exception {
        // Half of the transactions ask for [s0..s4], the other half for [s4..s0].
        // Without a fixed lock order MySQL can deadlock (an error that is not SEAT_ALREADY_BOOKED).
        List<Long> ascending = seatIds;
        List<Long> descending = seatIds.reversed();
        Instant now = Instant.now();

        List<Outcome<Integer>> outcomes = runConcurrently(USERS, i -> () -> {
            seatHoldWriter.markSeatsAsHeld(users.get(i), showtimeId, i % 2 == 0 ? ascending : descending,
                    "token-" + i, now, now.plusSeconds(600));
            return i;
        });

        assertThat(successes(outcomes)).hasSize(1);
        assertAllFailuresAreSeatTaken(outcomes, USERS - 1);
        assertThat(heldSeats()).hasSize(5);
    }

    @Test
    void releasedSeat_CanBeHeldByAnotherUser_AndOnlyTheOwnerCanRelease() {
        Users alice = users.get(0);
        Users bob = users.get(1);
        Set<Long> seats = Set.of(seatIds.getFirst());

        HoldSeatResponse aliceHold = asUser(alice, () -> showtimeSeatService.holdSeats(showtimeId, seats));
        assertSeatTaken(() -> asUser(bob, () -> showtimeSeatService.holdSeats(showtimeId, seats)));

        // Bob uses Alice's token: nothing happens (hold_by must be the current user).
        asUser(bob, () -> {
            showtimeSeatService.releaseHold(showtimeId, aliceHold.holdToken());
            return null;
        });
        assertThat(heldSeats()).containsEntry(seatIds.getFirst(), aliceHold.holdToken());

        // Alice releases: seat free in MySQL and lock gone in Redis. Releasing twice is a no-op.
        asUser(alice, () -> {
            showtimeSeatService.releaseHold(showtimeId, aliceHold.holdToken());
            showtimeSeatService.releaseHold(showtimeId, aliceHold.holdToken());
            return null;
        });
        assertThat(heldSeats()).isEmpty();
        assertThat(redis.hasKey(holdKey(seatIds.getFirst()))).isFalse();

        HoldSeatResponse bobHold = asUser(bob, () -> showtimeSeatService.holdSeats(showtimeId, seats));
        assertThat(heldSeats()).containsEntry(seatIds.getFirst(), bobHold.holdToken());
    }

    @Test
    void expiredHoldTakenOver_OldOwnerReleasingLate_DoesNotFreeTheNewHold() {
        Users alice = users.get(0);
        Users bob = users.get(1);
        Long seat = seatIds.getFirst();

        HoldSeatResponse aliceHold = asUser(alice, () -> showtimeSeatService.holdSeats(showtimeId, Set.of(seat)));

        // Alice's 10 minutes pass: the DB hold is expired and the Redis TTL removed the lock.
        // Shifted in SQL so no JVM/DB time zone conversion is involved.
        jdbc.update("""
                UPDATE showtime_seats SET hold_expires_at = hold_expires_at - INTERVAL 1 HOUR
                WHERE showtime_id = ? AND seat_id = ?
                """, showtimeId, seat);
        redis.delete(holdKey(seat));

        HoldSeatResponse bobHold = asUser(bob, () -> showtimeSeatService.holdSeats(showtimeId, Set.of(seat)));

        // Alice comes back late and cancels with her old token.
        asUser(alice, () -> {
            showtimeSeatService.releaseHold(showtimeId, aliceHold.holdToken());
            return null;
        });

        // Bob keeps the seat in MySQL, and the token-checked Lua script did not delete his lock.
        assertThat(heldSeats()).containsExactly(Map.entry(seat, bobHold.holdToken()));
        assertThat(redis.opsForValue().get(holdKey(seat))).isEqualTo(bobHold.holdToken());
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

    private static void assertSeatTaken(Runnable action) {
        try {
            action.run();
        } catch (AppException e) {
            assertThat(e).hasFieldOrPropertyWithValue("errorCode", ErrorCode.SEAT_ALREADY_BOOKED);
            return;
        }
        throw new AssertionError("Expected SEAT_ALREADY_BOOKED");
    }

    /** HELD seats of the test showtime: seat id -> hold token. */
    private Map<Long, String> heldSeats() {
        Map<Long, String> held = new HashMap<>();
        jdbc.query("SELECT seat_id, hold_token FROM showtime_seats WHERE showtime_id = ? AND status = 'HELD'",
                rs -> {
                    held.put(rs.getLong("seat_id"), rs.getString("hold_token"));
                }, showtimeId);
        return held;
    }

    private String holdKey(Long seatId) {
        return "seat:hold:{" + showtimeId + "}:" + seatId;
    }
}
