package com.example.planningpoker.persistence;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory brute-force limiter with exponential backoff, keyed by an arbitrary string (room, IP, ...).
 * After {@code freeAttempts} failures the key is locked for {@code base}; every further failure doubles the lock
 * up to {@code cap}. A success resets the key. Entries that were idle for a day are forgotten.
 */
public final class AttemptLimiter {

    /** Combined state over all keys of one request. */
    public record Status(boolean locked, long lockSeconds, int attemptsLeft) {}

    private static final class Entry {
        int failures;
        int pending; // reserved by acquire() and not settled yet
        Instant lockedUntil = Instant.EPOCH;
        Instant touched;
    }

    private final Clock clock;
    private final int freeAttempts;
    private final Duration base;
    private final Duration cap;
    private final Duration forgetAfter;
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    public AttemptLimiter(Clock clock, int freeAttempts, Duration base, Duration cap, Duration forgetAfter) {
        this.forgetAfter = forgetAfter;
        this.clock = clock;
        this.freeAttempts = freeAttempts;
        this.base = base;
        this.cap = cap;
    }

    /** Defaults from the concept: 5 failures, 1 minute, doubling up to 1 hour. */
    public AttemptLimiter(Clock clock) {
        this(clock, 5, Duration.ofMinutes(1), Duration.ofHours(1), Duration.ofHours(24));
    }

    public Status check(String... keys) {
        return merge(keys);
    }

    /** Registers a failed attempt on every key and returns the resulting state. */
    public Status fail(String... keys) {
        Instant now = clock.instant();
        for (String key : keys) count(key, now);
        return merge(keys);
    }

    /**
     * Reserves an attempt atomically: refused (false) while the key is locked, otherwise counted as a failure right
     * away. Parallel guesses therefore cannot all pass one check. {@link #reset} refunds it after a success.
     */
    public boolean acquire(String key) {
        Instant now = clock.instant();
        Entry e = entries.computeIfAbsent(key, k -> new Entry());
        synchronized (e) {
            forgetIfStale(e, now);
            if (e.lockedUntil.isAfter(now)) return false;
            count(e, now);
            e.pending++;
            return true;
        }
    }

    /** Gives back one reserved attempt (the guess was right); an unlocked-by-this-attempt key is unlocked again. */
    public void refund(String key) {
        Entry e = entries.get(key);
        if (e == null) return;
        synchronized (e) {
            if (e.pending > 0) e.pending--;
            if (e.failures > 0) e.failures--;
            if (e.failures < freeAttempts) e.lockedUntil = Instant.EPOCH;
        }
    }

    /** The reserved attempt turned out wrong: it stays counted and is no longer in flight. */
    public void release(String key) {
        Entry e = entries.get(key);
        if (e == null) return;
        synchronized (e) { if (e.pending > 0) e.pending--; }
    }

    /**
     * The reserved attempt was right: clears all COMPLETED failures but keeps the reservations of attempts that
     * are still being checked (a plain {@link #reset} would drop those and give an attacker free guesses).
     */
    public void succeed(String key) {
        Entry e = entries.get(key);
        if (e == null) return;
        synchronized (e) {
            if (e.pending > 0) e.pending--;
            e.failures = e.pending;
            if (e.failures < freeAttempts) e.lockedUntil = Instant.EPOCH;
        }
    }

    /** Clears a key (success of the guarded action). */
    public void reset(String key) {
        entries.remove(key);
    }

    private void count(String key, Instant now) {
        Entry e = entries.computeIfAbsent(key, k -> new Entry());
        synchronized (e) {
            forgetIfStale(e, now);
            count(e, now);
        }
    }

    private void count(Entry e, Instant now) {
        e.failures++;
        e.touched = now;
        if (e.failures >= freeAttempts) {
            long factor = 1L << Math.min(30, e.failures - freeAttempts);
            Duration lock = base.multipliedBy(factor);
            if (lock.compareTo(cap) > 0 || lock.isNegative()) lock = cap;
            e.lockedUntil = now.plus(lock);
        }
    }

    /** Drops idle entries (called by the periodic cleanup). */
    public void purge() {
        Instant now = clock.instant();
        entries.entrySet().removeIf(en -> en.getValue().touched != null
                && Duration.between(en.getValue().touched, now).compareTo(forgetAfter) > 0);
    }

    private Status merge(String[] keys) {
        Instant now = clock.instant();
        long lock = 0;
        int left = freeAttempts;
        for (String key : keys) {
            Entry e = entries.get(key);
            if (e == null) continue;
            synchronized (e) {
                forgetIfStale(e, now);
                long ms = Duration.between(now, e.lockedUntil).toMillis();
                long remaining = ms <= 0 ? 0 : (ms + 999) / 1000; // round up: never report 0 while still locked
                lock = Math.max(lock, remaining);
                left = Math.min(left, Math.max(0, freeAttempts - e.failures));
            }
        }
        return new Status(lock > 0, Math.max(0, lock), left);
    }

    private void forgetIfStale(Entry e, Instant now) {
        if (e.touched != null && Duration.between(e.touched, now).compareTo(forgetAfter) > 0) {
            e.failures = 0;
            e.lockedUntil = Instant.EPOCH;
        }
    }
}
