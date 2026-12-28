package com.example.planningpoker.model;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class RoomTest {

    @Test
    void ensureUniqueName_handlesExistingAndNumericSuffix() {
        Room r = new Room("X");
        r.addParticipant(new Participant("Roland"));
        r.addParticipant(new Participant("Roland (2)"));

        // "Roland" is taken, "(2)" also taken -> should suggest "(3)"
        assertEquals("Roland (3)", r.ensureUniqueName("Roland"));

        // Null/blank -> default
        assertEquals("Guest", r.ensureUniqueName(null));
        assertEquals("Guest", r.ensureUniqueName("  "));
    }

    @Test
    void renameParticipant_suffixWhenTargetExists_preservesState_andCidMapping() {
        Room r = new Room("X");

        Participant alice = new Participant("Alice");
        alice.setActive(true);
        alice.setParticipating(true);
        alice.setVote("5");

        Participant bob = new Participant("Bob"); // target name already exists
        bob.setActive(true);
        bob.setParticipating(true);
        // Bob has no vote yet (keeps test simple)

        r.addParticipant(alice);
        r.addParticipant(bob);

        // Link a CID to Alice so we can verify CID->name remapping after rename
        r.linkCid("tab-1", "Alice");

        // Request rename "Alice" -> "Bob": since "Bob" exists, we must suffix to keep uniqueness.
        String finalName = r.renameParticipant("Alice", "Bob");
        assertEquals("Bob (2)", finalName, "Should NOT merge into existing Bob; unique suffix must be created");

        // We must now have exactly one "Bob" and exactly one "Bob (2)"
        List<Participant> all = r.getParticipants();
        long bobCount = all.stream().filter(p -> "Bob".equals(p.getName())).count();
        long bob2Count = all.stream().filter(p -> "Bob (2)".equals(p.getName())).count();
        assertEquals(1, bobCount, "Original Bob must remain intact");
        assertEquals(1, bob2Count, "Renamed participant must take unique suffixed name");

        Participant bob2 = all.stream()
                .filter(p -> "Bob (2)".equals(p.getName()))
                .findFirst().orElseThrow();

        // Alice's vote/state should now live on the suffixed participant, not on original Bob
        assertEquals("5", bob2.getVote());
        assertTrue(bob2.isActive());
        assertTrue(bob2.isParticipating());

        Participant onlyBob = all.stream()
                .filter(p -> "Bob".equals(p.getName()))
                .findFirst().orElseThrow();
        assertNull(onlyBob.getVote(), "Existing Bob should keep his own state (no merge)");

        // CID mapping must now resolve to the new unique name
        Optional<Participant> byCid = r.getParticipantByCid("tab-1");
        assertTrue(byCid.isPresent(), "CID must still resolve after rename");
        assertEquals("Bob (2)", byCid.get().getName(), "CID must point to the renamed participant");
    }

    @Test
    void assignNewHostIfNecessary_promotesActiveParticipant() {
        Room r = new Room("X");

        Participant a = new Participant("Alice");
        a.setActive(true);
        a.setParticipating(true);

        Participant b = new Participant("Bob");
        b.setActive(true);
        b.setParticipating(false);

        r.addParticipant(a);
        r.addParticipant(b);

        // No host yet -> should promote (prefer active + participating)
        String host = r.assignNewHostIfNecessary(null);
        assertNotNull(host);

        Participant hostP = r.getHost();
        assertNotNull(hostP);
        assertTrue(hostP.isHost());
        assertEquals("Alice", hostP.getName());
    }

    private static Room.HistoryEntry result(double avg) {
        Room.HistoryEntry e = new Room.HistoryEntry();
        e.average = avg;
        e.voted = 3;
        e.eligible = 3;
        return e;
    }

    private static Room roomWithTopic(String label, String url) {
        Room r = new Room("H");
        r.setTopicLabel(label);
        r.setTopicUrl(url);
        return r;
    }

    @Test
    void history_sameTopicOverwritesAndCountsRounds_changedTopicAppends() {
        Room r = roomWithTopic("PROJ-1 Login", "https://j/PROJ-1");
        r.recordRound(result(5));
        r.recordRound(result(8)); // same label+url -> overwrite
        assertEquals(1, r.getHistory().size());
        assertEquals(2, r.getHistory().get(0).rounds);
        assertEquals(8.0, r.getHistory().get(0).average);

        r.setTopicLabel("PROJ-1 Login!"); // any change -> new entry
        r.recordRound(result(3));
        assertEquals(2, r.getHistory().size());
        assertEquals(2, r.getHistory().get(1).seq);
        assertEquals(1, r.getHistory().get(1).rounds);

        r.setTopicUrl(null); // link change alone -> new entry
        r.recordRound(result(3));
        assertEquals(3, r.getHistory().size());
    }

    @Test
    void history_emptyTopicNeverOverwrites() {
        Room r = roomWithTopic(null, null);
        r.recordRound(result(5));
        r.recordRound(result(5));
        assertEquals(2, r.getHistory().size());
    }

    private static Participant member(Room r, String name, String vote, boolean active, boolean participating) {
        Participant p = new Participant(name);
        p.setVote(vote);
        p.setActive(active);
        p.setParticipating(participating);
        r.addParticipant(p);
        return p;
    }

    @Test
    void reveal_freezesResultOfActiveParticipatingMembersOnly_andReleasesItOnReset() {
        Room r = new Room("F");
        Participant a = member(r, "A", "5", true, true);
        Participant b = member(r, "B", "8", true, true);
        member(r, "Sleeper", "3", false, true);    // inactive at reveal: not counted
        member(r, "Watcher", "2", true, false);    // spectator: not counted
        member(r, "Silent", null, true, true);     // eligible without a vote: counted as no vote
        assertNull(r.getFrozenResult());

        r.setCardsRevealed(true);
        java.util.Map<String, Room.Counted> frozen = r.getFrozenResult();
        assertEquals(3, frozen.size());
        assertEquals("5", frozen.get(a.getUid()).vote);
        assertNull(frozen.values().stream().filter(c -> c.name.equals("Silent")).findFirst().get().vote);

        // Sleep, vote change, leave/kick and a second reveal do not change the frozen result.
        a.setActive(false);
        b.setVote("13");
        r.removeParticipant("B");
        r.setCardsRevealed(true);
        assertEquals(3, r.getFrozenResult().size());
        assertEquals("8", r.getFrozenResult().get(b.getUid()).vote);

        r.reset();
        assertNull(r.getFrozenResult());
        assertFalse(r.areVotesRevealed());
        assertEquals(0, r.getCurrentHistorySeq());

        // Next round: only members who are active now count; the sleeper stays out.
        r.getParticipant("Sleeper").setVote("5");
        r.setCardsRevealed(true);
        assertEquals(java.util.List.of("Silent"),
                r.getFrozenResult().values().stream().map(c -> c.name).collect(java.util.stream.Collectors.toList()));
    }

    @Test
    void frozenResult_followsRenameByIdentity_andNeverPassesToANewMemberWithTheSameName() {
        Room r = new Room("F2");
        member(r, "Alice", "5", true, true);
        member(r, "Bob", "8", true, true);
        r.setCardsRevealed(true);

        // Rename after the reveal: the entry stays with the person, the displayed name follows.
        String uid = r.getParticipant("Bob").getUid();
        r.renameParticipant("Bob", "Robert");
        assertEquals(uid, r.getParticipant("Robert").getUid());
        assertEquals("Robert", r.getFrozenResult().get(uid).name);
        assertEquals("8", r.getFrozenResult().get(uid).vote);

        // Removing a member and reusing the name creates a new identity without a frozen vote.
        r.removeParticipant("Alice");
        Participant newAlice = member(r, "Alice", "3", true, true);
        assertNotEquals(uid, newAlice.getUid());
        assertNull(r.getFrozenResult().get(newAlice.getUid()));
        assertEquals(2, r.getFrozenResult().size());
    }

    @Test
    void history_currentEntryIsMarkedUntilTheNextRound() {
        Room r = roomWithTopic("T", null);
        assertEquals(0, r.getCurrentHistorySeq());
        r.setCardsRevealed(true);
        r.recordRound(result(5));
        assertEquals(1, r.getCurrentHistorySeq());
        r.reset();
        assertEquals(0, r.getCurrentHistorySeq());

        r.setHistoryEnabled(false);          // recording off: nothing is marked
        r.setCardsRevealed(true);
        r.recordRound(result(8));
        assertEquals(0, r.getCurrentHistorySeq());
    }

    @Test
    void history_offRecordsNothingAndKeepsExisting_andCapDropsOldest() {
        Room r = roomWithTopic("T", null);
        r.recordRound(result(5));
        r.setHistoryEnabled(false);
        r.reset();
        r.recordRound(result(8));
        assertEquals(1, r.getHistory().size());
        assertEquals(5.0, r.getHistory().get(0).average);

        r.setHistoryEnabled(true);
        for (int i = 0; i < Room.HISTORY_LIMIT + 5; i++) {
            r.setTopicLabel("T" + i);
            r.recordRound(result(i));
        }
        assertEquals(Room.HISTORY_LIMIT, r.getHistory().size());
        assertEquals("T" + (Room.HISTORY_LIMIT + 4), r.getHistory().get(Room.HISTORY_LIMIT - 1).topicLabel);
        assertTrue(r.getHistory().get(0).seq > 1); // oldest entries were dropped
    }

    // --- host watchdog decision -------------------------------------------------

    private static Participant person(Room r, String name, boolean host, boolean active, boolean participating) {
        Participant p = new Participant(name);
        p.setHost(host);
        p.setParticipating(participating);
        r.addParticipant(p);
        if (!active) p.setActive(false);
        return p;
    }

    private static long inactiveSince(Participant p) { return p.getInactiveSince(); }

    @Test
    void hostWatchdog_inactiveHostBeyondGrace_handsOverToActiveParticipant() {
        Room r = new Room("W");
        Participant host = person(r, "Host", true, false, true);
        person(r, "Sleeper", false, false, true);
        person(r, "Guest", false, true, true);
        long now = inactiveSince(host) + 20_000;
        assertEquals(Optional.of("Guest"), r.hostHandoverCandidate(now, 15_000));
    }

    @Test
    void hostWatchdog_withinGrace_orActiveHost_doesNothing() {
        Room r = new Room("W");
        Participant host = person(r, "Host", true, false, true);
        person(r, "Guest", false, true, true);
        assertEquals(Optional.empty(), r.hostHandoverCandidate(inactiveSince(host) + 14_999, 15_000));

        Room active = new Room("A");
        person(active, "Host", true, true, true);
        person(active, "Guest", false, true, true);
        assertEquals(Optional.empty(), active.hostHandoverCandidate(Long.MAX_VALUE / 2, 0)); // never demote an active host
    }

    @Test
    void hostWatchdog_zeroGraceToleratesClockTickAfterNowWasCaptured() {
        Room r = new Room("T");
        Participant host = person(r, "Host", true, false, true);
        person(r, "Guest", false, true, true);
        // inactiveSince set 1 ms after the caller captured "now" must not defeat a zero grace
        assertEquals(Optional.of("Guest"), r.hostHandoverCandidate(inactiveSince(host) - 1, 0));
    }

    @Test
    void hostWatchdog_neverPicksInactiveCandidate() {
        Room r = new Room("W");
        Participant host = person(r, "Host", true, false, true);
        person(r, "Sleeper", false, false, true);
        assertEquals(Optional.empty(), r.hostHandoverCandidate(inactiveSince(host) + 60_000, 15_000));
    }

    @Test
    void hostWatchdog_missingHost_assignsActiveParticipantWithoutGrace() {
        Room r = new Room("W");
        person(r, "Sleeper", false, false, true);
        person(r, "Guest", false, true, true);
        assertNull(r.getHost());
        assertEquals(Optional.of("Guest"), r.hostHandoverCandidate(0, 15_000));
    }

    @Test
    void hostWatchdog_prefersParticipatingOverSpectator_butAcceptsSpectator() {
        Room r = new Room("W");
        Participant host = person(r, "Host", true, false, true);
        person(r, "Watcher", false, true, false);
        long now = inactiveSince(host) + 20_000;
        assertEquals(Optional.of("Watcher"), r.hostHandoverCandidate(now, 15_000)); // only active candidate
        person(r, "Voter", false, true, true);
        assertEquals(Optional.of("Voter"), r.hostHandoverCandidate(now, 15_000));
    }

    @Test
    void participant_inactiveSince_trackedAcrossPresenceChanges() {
        Participant p = new Participant("P");
        assertEquals(0L, p.getInactiveSince());
        p.setActive(false);
        long first = p.getInactiveSince();
        assertTrue(first > 0);
        p.setActive(false); // repeated inactive keeps the original timestamp
        assertEquals(first, p.getInactiveSince());
        p.setActive(true);
        assertEquals(0L, p.getInactiveSince());
    }

    @Test
    void participant_inheritPresence_keepsOriginalInactiveSince() {
        Participant old = new Participant("Old");
        old.setActive(false);
        long since = old.getInactiveSince();
        Participant copy = new Participant("New");
        copy.inheritPresence(old);
        assertFalse(copy.isActive());
        assertEquals(since, copy.getInactiveSince());
    }

    @Test
    void pendingSequenceIsActivatedByResetAndDroppedWhenEqualToTheActiveOne() {
        Room r = new Room("X");
        r.setPendingSequenceId("pow2");
        assertEquals("pow2", r.getPendingSequenceId());
        assertEquals("fib.scrum", r.getSequenceId());

        r.setPendingSequenceId("fib.scrum");
        assertNull(r.getPendingSequenceId(), "a value equal to the active sequence is not pending");

        r.setPendingSequenceId("tshirt");
        r.reset();
        assertEquals("tshirt", r.getSequenceId());
        assertNull(r.getPendingSequenceId());
    }
}
