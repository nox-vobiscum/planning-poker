package com.example.planningpoker.persistence;

import com.example.planningpoker.persistence.StoredRoom.Session;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SessionTrackerTest {

    private static final Instant T0 = Instant.parse("2026-12-26T10:00:00Z");
    private final SessionTracker tracker = new SessionTracker(Duration.ofMinutes(30), 200);

    @Test void firstJoinStartsASessionWithNamesAndRounds() {
        tracker.join("Ada", 0, T0);
        tracker.join("Bob", 0, T0.plusSeconds(60));
        tracker.activity(List.of("Ada", "Bob"), 2, T0.plusSeconds(600));
        assertTrue(tracker.isOpen());
        Session s = tracker.snapshot().get(0);
        assertEquals(T0, s.start());
        assertEquals(600, s.durationSeconds());
        assertEquals(2, s.rounds());
        assertEquals(2, s.participants());
        assertEquals(List.of("Ada", "Bob"), s.names());
    }

    @Test void roundsAreRelativeToTheRoomCounterAtSessionStart() {
        tracker.join("Ada", 7, T0);
        tracker.activity(List.of("Ada"), 9, T0.plusSeconds(5));
        assertEquals(2, tracker.snapshot().get(0).rounds());
    }

    @Test void endsAfterIdleTimeAndTheNextJoinStartsANewSession() {
        tracker.join("Ada", 0, T0);
        assertFalse(tracker.tick(T0.plus(Duration.ofMinutes(29))));
        assertTrue(tracker.tick(T0.plus(Duration.ofMinutes(30))));
        assertFalse(tracker.isOpen());
        assertEquals(1, tracker.snapshot().size());
        tracker.join("Bob", 0, T0.plus(Duration.ofHours(2)));
        List<Session> all = tracker.snapshot();
        assertEquals(2, all.size());
        assertEquals(List.of("Bob"), all.get(1).names());
    }

    @Test void activityKeepsTheSessionAliveAndIdleJoinSplitsIt() {
        tracker.join("Ada", 0, T0);
        tracker.activity(List.of("Ada"), 0, T0.plus(Duration.ofMinutes(25)));
        assertFalse(tracker.tick(T0.plus(Duration.ofMinutes(50))));
        tracker.join("Bob", 0, T0.plus(Duration.ofMinutes(100))); // idle for 75 minutes: new session
        assertEquals(2, tracker.snapshot().size());
    }

    @Test void activityWithNobodyPresentDoesNotStartASession() {
        tracker.activity(List.of(), 0, T0);
        assertFalse(tracker.isOpen());
        assertTrue(tracker.snapshot().isEmpty());
    }

    @Test void endClosesTheSessionOnRoomClose() {
        tracker.join("Ada", 0, T0);
        assertTrue(tracker.end());
        assertFalse(tracker.end());
        assertFalse(tracker.isOpen());
        assertEquals(1, tracker.snapshot().size());
    }

    @Test void renameReplacesTheNameInTheOpenSession() {
        tracker.join("Ada", 0, T0);
        tracker.rename("Ada", "Ada L.");
        assertEquals(List.of("Ada L."), tracker.snapshot().get(0).names());
        assertEquals(1, tracker.currentParticipants());
    }

    @Test void keepsOnlyTheLastTwoHundredSessions() {
        List<Session> stored = new ArrayList<>();
        for (int i = 0; i < 205; i++) stored.add(new Session(T0.plusSeconds(i), 1, 1, 1, List.of("n" + i)));
        tracker.load(stored);
        assertEquals(200, tracker.snapshot().size());
        assertEquals("n5", tracker.snapshot().get(0).names().get(0));
        tracker.join("New", 0, T0.plus(Duration.ofDays(1)));
        List<Session> all = tracker.snapshot();
        assertEquals(200, all.size(), "the open session counts toward the cap");
        assertEquals("n6", all.get(0).names().get(0));
        assertEquals("New", all.get(199).names().get(0));
        tracker.end();
        assertEquals(200, tracker.snapshot().size());
    }

    @Test void purgesNamesAfterTwelveMonthsButKeepsTimesAndCounters() {
        Instant now = Instant.parse("2026-12-26T10:00:00Z");
        Session old = new Session(now.minus(Duration.ofDays(366)), 3600, 8, 5, List.of("Ada", "Bob"));
        Session recent = new Session(now.minus(Duration.ofDays(364)), 1800, 4, 3, List.of("Cy"));
        tracker.load(List.of(old, recent));
        assertTrue(tracker.purgeNames(now, Duration.ofDays(365)));
        List<Session> out = tracker.snapshot();
        assertEquals(new Session(old.start(), 3600, 8, 5, List.of()), out.get(0));
        assertEquals(recent, out.get(1));
        assertFalse(tracker.purgeNames(now, Duration.ofDays(365)), "idempotent");
    }
}
