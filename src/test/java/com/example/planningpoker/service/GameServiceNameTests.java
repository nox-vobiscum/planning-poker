package com.example.planningpoker.service;

import com.example.planningpoker.model.Participant;
import com.example.planningpoker.model.Room;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Very small smoke tests to prove the test setup runs:
 * - join() creates room/participant
 * - first join becomes host
 * - re-join with same CID keeps the same logical person (name sticks)
 *
 * NOTE: This uses only methods that exist in your current GameService.
 *       No rename/collision logic yet – that can be tested once implemented.
 */
public class GameServiceNameTests {

    @Test
    @DisplayName("Smoke: first join creates participant and promotes to host")
    void joinCreatesParticipantAndHost() {
        GameService svc = new GameService();

        Room room = svc.join("r1", "cidA", "Alice");
        assertNotNull(room, "room should be created");
        assertNotNull(room.getParticipant("Alice"), "participant Alice should exist");
        assertTrue(room.getParticipant("Alice").isParticipating(), "new participants estimate by default");
        assertNotNull(room.getHost(), "host should be set");
        assertEquals("Alice", room.getHost().getName(), "first join becomes host");
    }

    @Test
    @DisplayName("Smoke: re-join with same CID keeps same logical person (name sticks)")
    void rejoinWithSameCidKeepsIdentity() {
        GameService svc = new GameService();

        svc.join("r1", "cidA", "Alice");
        Room room = svc.join("r1", "cidA", "AliceChanged");

        Participant alice = room.getParticipant("Alice");
        assertNotNull(alice, "original 'Alice' should still be present");
        assertEquals("Alice", alice.getName(), "CID maps to original name – not renamed on re-join");
        assertNull(room.getParticipant("AliceChanged"), "no second row created just by changing name on same CID");
    }

    @Test
    @DisplayName("Re-join with the same CID preserves spectator state")
    void rejoinWithSameCidKeepsParticipationState() {
        GameService svc = new GameService();

        svc.join("r1", "cidA", "Alice");
        svc.setSpectator("r1", "cidA", true);
        Room room = svc.join("r1", "cidA", "AliceChanged");

        Participant alice = room.getParticipant("Alice");
        assertNotNull(alice);
        assertFalse(alice.isParticipating(), "rejoining the same identity must not reset spectator state");
        assertTrue(alice.isSpectator());
        assertEquals(1, room.getParticipants().size(), "rejoin must retain one logical participant");
    }

    @Test
    @DisplayName("Host watchdog: inactive host hands over to an active guest, active host stays")
    void hostWatchdogHandsOverFromInactiveHost() throws Exception {
        GameService svc = new GameService();
        var grace = GameService.class.getDeclaredField("hostWatchdogGraceMs");
        grace.setAccessible(true);
        grace.setLong(svc, 0L);

        Room room = svc.join("wd", "cidHost", "Host");
        svc.join("wd", "cidGuest", "Guest");

        svc.ensureHostRoles();
        assertEquals("Host", room.getHost().getName(), "an active host is never replaced");

        room.getParticipant("Host").setActive(false);
        svc.ensureHostRoles();
        assertEquals("Guest", room.getHost().getName(), "inactive host hands over to the active guest");
        assertFalse(room.getParticipant("Host").isHost());

        room.getParticipant("Guest").setActive(false);
        svc.ensureHostRoles();
        assertEquals("Guest", room.getHost().getName(), "no active candidate: nothing changes");
    }

    @Test
    @DisplayName("Host watchdog: ownerless but still 'active' host is handed over, a host with a live owner is not")
    void hostWatchdogHandlesGhostActiveHost() throws Exception {
        java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong();
        GameService svc = new GameService(clock::get);
        var grace = GameService.class.getDeclaredField("hostWatchdogGraceMs");
        grace.setAccessible(true);
        grace.setLong(svc, 15_000L);

        Room room = svc.getOrCreateRoom("ghost");
        var hostCred = room.identities().issue();
        var hostClaim = room.identities().claim(hostCred, "conn-host");
        svc.join("ghost", hostCred.participantId().toString(), "Host");
        var guestCred = room.identities().issue();
        var guestClaim = room.identities().claim(guestCred, "conn-guest");
        svc.join("ghost", guestCred.participantId().toString(), "Guest");
        assertEquals("Host", room.getHost().getName());

        clock.addAndGet(java.time.Duration.ofSeconds(30).toNanos());
        svc.ensureHostRoles();
        assertEquals("Host", room.getHost().getName(), "a host with a live owner is never demoted");

        room.identities().release(hostClaim.owner()); // the connection is gone but nothing marked the host inactive
        assertTrue(room.getParticipant("Host").isActive());
        clock.addAndGet(java.time.Duration.ofSeconds(10).toNanos());
        svc.ensureHostRoles();
        assertEquals("Host", room.getHost().getName(), "ownerless for less than the grace: nothing happens");

        clock.addAndGet(java.time.Duration.ofSeconds(10).toNanos());
        svc.ensureHostRoles();
        assertEquals("Guest", room.getHost().getName(), "ownerless for the whole grace: hand over to the active guest");
        assertFalse(room.getParticipant("Host").isActive(), "the ghost host is marked inactive like the regular path");
        assertNotNull(guestClaim.owner());
    }

    @Test
    @DisplayName("Host watchdog: an 'active' participant without any connection is never chosen as the new host")
    void hostWatchdogSkipsOwnerlessCandidates() throws Exception {
        java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong();
        GameService svc = new GameService(clock::get);
        var grace = GameService.class.getDeclaredField("hostWatchdogGraceMs");
        grace.setAccessible(true);
        grace.setLong(svc, 15_000L);

        Room room = svc.getOrCreateRoom("skip");
        var hostCred = room.identities().issue();
        var hostClaim = room.identities().claim(hostCred, "conn-host");
        svc.join("skip", hostCred.participantId().toString(), "Host");
        var ghostCred = room.identities().issue();
        var ghostClaim = room.identities().claim(ghostCred, "conn-ghost");
        svc.join("skip", ghostCred.participantId().toString(), "Ghost");
        var liveCred = room.identities().issue();
        room.identities().claim(liveCred, "conn-live");
        svc.join("skip", liveCred.participantId().toString(), "Live");

        room.identities().release(hostClaim.owner());
        room.identities().release(ghostClaim.owner()); // still marked active, but nobody is connected
        assertTrue(room.getParticipant("Ghost").isActive());
        clock.addAndGet(java.time.Duration.ofSeconds(30).toNanos());
        svc.ensureHostRoles();
        assertEquals("Live", room.getHost().getName(), "the really connected participant becomes host");
        assertFalse(room.getParticipant("Ghost").isHost());
    }

    @Test
    @DisplayName("Host watchdog: a successor that disconnected only moments ago is skipped too (no grace for candidates)")
    void hostWatchdogSkipsCandidatesThatJustDisconnected() throws Exception {
        java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong();
        GameService svc = new GameService(clock::get);
        var grace = GameService.class.getDeclaredField("hostWatchdogGraceMs");
        grace.setAccessible(true);
        grace.setLong(svc, 15_000L);

        Room room = svc.getOrCreateRoom("fresh");
        var hostCred = room.identities().issue();
        var hostClaim = room.identities().claim(hostCred, "conn-host");
        svc.join("fresh", hostCred.participantId().toString(), "Host");
        var droppedCred = room.identities().issue();
        var droppedClaim = room.identities().claim(droppedCred, "conn-dropped");
        svc.join("fresh", droppedCred.participantId().toString(), "Dropped");
        var liveCred = room.identities().issue();
        room.identities().claim(liveCred, "conn-live");
        svc.join("fresh", liveCred.participantId().toString(), "Live");

        room.identities().release(hostClaim.owner());
        clock.addAndGet(java.time.Duration.ofSeconds(29).toNanos());
        room.identities().release(droppedClaim.owner()); // gone for 1 s only: far below the host grace
        clock.addAndGet(java.time.Duration.ofSeconds(1).toNanos());
        svc.ensureHostRoles(); // the host has been gone for 30 s and is handed over
        assertEquals("Live", room.getHost().getName());
    }
}
