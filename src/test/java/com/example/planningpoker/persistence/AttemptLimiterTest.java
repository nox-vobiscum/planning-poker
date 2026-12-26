package com.example.planningpoker.persistence;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class AttemptLimiterTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-26T10:00:00Z"));
    private final AttemptLimiter limiter = new AttemptLimiter(clock);

    @Test void countsDownAttemptsAndLocksAfterFive() {
        assertEquals(5, limiter.check("room").attemptsLeft());
        for (int i = 1; i <= 4; i++) {
            var st = limiter.fail("room");
            assertFalse(st.locked());
            assertEquals(5 - i, st.attemptsLeft());
        }
        var locked = limiter.fail("room");
        assertTrue(locked.locked());
        assertEquals(60, locked.lockSeconds());
        assertEquals(0, locked.attemptsLeft());
    }

    @Test void lockExpiresAndReportsRemainingSeconds() {
        for (int i = 0; i < 5; i++) limiter.fail("room");
        clock.advance(Duration.ofSeconds(20));
        assertEquals(40, limiter.check("room").lockSeconds());
        clock.advance(Duration.ofSeconds(40));
        assertFalse(limiter.check("room").locked());
    }

    @Test void backoffDoublesUpToOneHour() {
        long[] expected = {60, 120, 240, 480, 960, 1920, 3600, 3600};
        for (int i = 0; i < 4; i++) limiter.fail("room");
        for (long seconds : expected) {
            var st = limiter.fail("room");
            assertEquals(seconds, st.lockSeconds());
            clock.advance(Duration.ofSeconds(seconds));
        }
    }

    @Test void successResetsAndKeysAreIndependent() {
        for (int i = 0; i < 5; i++) limiter.fail("room:a", "ip:1");
        assertTrue(limiter.check("room:a").locked());
        assertFalse(limiter.check("room:b").locked());
        assertTrue(limiter.check("room:b", "ip:1").locked(), "the IP lock applies to every room");
        limiter.reset("room:a");
        limiter.reset("ip:1");
        assertFalse(limiter.check("room:a", "ip:1").locked());
        assertEquals(5, limiter.check("room:a", "ip:1").attemptsLeft());
    }

    @Test void idleEntriesAreForgotten() {
        limiter.fail("room");
        limiter.fail("room");
        clock.advance(Duration.ofHours(25));
        assertEquals(5, limiter.check("room").attemptsLeft());
        limiter.purge();
        assertEquals(5, limiter.check("room").attemptsLeft());
    }

    @Test void acquireReservesAttemptsSoParallelGuessesCannotExceedTheLimit() throws Exception {
        java.util.concurrent.atomic.AtomicInteger admitted = new java.util.concurrent.atomic.AtomicInteger();
        var pool = java.util.concurrent.Executors.newFixedThreadPool(16);
        var start = new java.util.concurrent.CountDownLatch(1);
        var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        for (int i = 0; i < 100; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                if (limiter.acquire("room")) admitted.incrementAndGet();
                return null;
            }));
        }
        start.countDown();
        for (var f : futures) f.get();
        pool.shutdown();
        assertEquals(5, admitted.get(), "exactly the free attempts get through");
        assertTrue(limiter.check("room").locked());
        assertFalse(limiter.acquire("room"));
        limiter.reset("room");
        assertTrue(limiter.acquire("room"), "a success refunds the room");
    }

    @Test void lenientLimiterStartsLaterAndDecaysByTime() {
        var ip = new AttemptLimiter(clock, 30, Duration.ofMinutes(1), Duration.ofHours(1), Duration.ofHours(1));
        for (int i = 0; i < 29; i++) assertFalse(ip.fail("ip").locked());
        assertTrue(ip.fail("ip").locked());
        clock.advance(Duration.ofHours(2));
        assertFalse(ip.check("ip").locked());
        assertEquals(30, ip.check("ip").attemptsLeft(), "idle IP entries are forgotten after an hour");
    }

    @Test void successClearsCompletedFailuresButNotGuessesThatAreStillBeingChecked() {
        assertTrue(limiter.acquire("room"));
        limiter.release("room"); // completed wrong guess
        assertTrue(limiter.acquire("room")); // the right one
        assertTrue(limiter.acquire("room")); // still being checked
        assertTrue(limiter.acquire("room")); // still being checked
        limiter.succeed("room");
        assertEquals(3, limiter.check("room").attemptsLeft(), "only the two in-flight reservations remain");
        limiter.release("room");
        limiter.release("room");
        assertEquals(3, limiter.check("room").attemptsLeft());
        limiter.succeed("room"); // a later success clears what is left
        assertEquals(5, limiter.check("room").attemptsLeft());
    }
}
