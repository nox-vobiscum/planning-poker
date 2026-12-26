package com.example.planningpoker.persistence;

import com.example.planningpoker.persistence.StoredRoom.Session;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Attendance log of one persistent room. Pure logic, no clock: callers pass "now".
 *
 * <p>A session starts with the first join (or the first activity of present people) after the previous one ended,
 * and ends after {@code idle} without activity or when the live room closes. The open session is part of
 * {@link #snapshot()} so a crash loses at most the last debounce window. At most {@code maxSessions} are kept.
 * Names are attendance only; nothing here knows about votes.
 */
public final class SessionTracker {

    static final int MAX_NAMES_PER_SESSION = 200;

    private final Duration idle;
    private final int maxSessions;
    private final List<Session> finished = new ArrayList<>();

    // open session
    private Instant start;
    private Instant lastActivity;
    private int roundsBase;
    private int rounds;
    private final Set<String> names = new LinkedHashSet<>();

    public SessionTracker(Duration idle, int maxSessions) {
        this.idle = idle;
        this.maxSessions = maxSessions;
    }

    /** Replaces the history with the sessions read from the room file (no open session). */
    public synchronized void load(List<Session> stored) {
        finished.clear();
        finished.addAll(stored);
        trim();
        start = null;
    }

    public synchronized boolean isOpen() { return start != null; }

    public synchronized Instant openStart() { return start; }

    /** Someone joined: starts a session if none is open (a stale open session is ended first). */
    public synchronized void join(String name, int roundsPlayed, Instant now) {
        endIfIdle(now);
        ensureOpen(now, roundsPlayed);
        add(name);
        touch(now, roundsPlayed);
    }

    /** Durable activity in the room; only counts while at least one person is present. */
    public synchronized void activity(Collection<String> present, int roundsPlayed, Instant now) {
        endIfIdle(now);
        if (present.isEmpty()) return;
        ensureOpen(now, roundsPlayed);
        present.forEach(this::add);
        touch(now, roundsPlayed);
    }

    public synchronized void rename(String from, String to) {
        if (start == null || from == null || to == null || from.equals(to)) return;
        if (names.remove(from)) add(to);
    }

    /** Periodic check: ends the open session after the idle time. Returns true if one ended. */
    public synchronized boolean tick(Instant now) {
        return endIfIdle(now);
    }

    /** Ends the open session now (room closed). Returns true if one was open. */
    public synchronized boolean end() {
        if (start == null) return false;
        finish();
        return true;
    }

    /** Finished sessions plus the open one (duration up to the last activity), capped to the newest ones. */
    public synchronized List<Session> snapshot() {
        List<Session> all = new ArrayList<>(finished);
        if (start != null) all.add(current());
        return all.size() > maxSessions ? List.copyOf(all.subList(all.size() - maxSessions, all.size())) : List.copyOf(all);
    }

    public synchronized int currentRounds() { return start == null ? 0 : rounds; }

    public synchronized int currentParticipants() { return start == null ? 0 : names.size(); }

    /** Applies {@link #purgeNames} to the finished sessions; true if anything changed. */
    public synchronized boolean purgeNames(Instant now, Duration retention) {
        List<Session> purged = purgeNames(finished, now, retention);
        if (purged.equals(finished)) return false;
        finished.clear();
        finished.addAll(purged);
        return true;
    }

    /** Removes names of sessions that started more than {@code retention} ago; times and counters stay. */
    public static List<Session> purgeNames(List<Session> sessions, Instant now, Duration retention) {
        Instant limit = now.minus(retention);
        List<Session> out = new ArrayList<>(sessions.size());
        for (Session s : sessions) {
            out.add(!s.names().isEmpty() && s.start().isBefore(limit)
                    ? new Session(s.start(), s.durationSeconds(), s.rounds(), s.participants(), List.of()) : s);
        }
        return out;
    }

    // --- internals ---

    private void ensureOpen(Instant now, int roundsPlayed) {
        if (start != null) return;
        start = now;
        lastActivity = now;
        roundsBase = roundsPlayed;
        rounds = 0;
        names.clear();
    }

    private void add(String name) {
        if (name != null && !name.isBlank() && names.size() < MAX_NAMES_PER_SESSION) names.add(name);
    }

    private void touch(Instant now, int roundsPlayed) {
        lastActivity = now;
        rounds = Math.max(rounds, roundsPlayed - roundsBase);
    }

    private boolean endIfIdle(Instant now) {
        if (start == null || Duration.between(lastActivity, now).compareTo(idle) < 0) return false;
        finish();
        return true;
    }

    private Session current() {
        return new Session(start, Math.max(0, Duration.between(start, lastActivity).toSeconds()), rounds,
                names.size(), List.copyOf(names));
    }

    private void finish() {
        finished.add(current());
        trim();
        start = null;
    }

    private void trim() {
        while (finished.size() > maxSessions) finished.remove(0);
    }
}
