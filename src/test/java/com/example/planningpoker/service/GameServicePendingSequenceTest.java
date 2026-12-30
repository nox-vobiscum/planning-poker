package com.example.planningpoker.service;

import com.example.planningpoker.model.Participant;
import com.example.planningpoker.model.Room;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** State transitions of the pending card sequence (a host choice made while a result is shown). */
class GameServicePendingSequenceTest {

    private static Room roomWithVote(GameService service, String code) {
        Room room = service.getOrCreateRoom(code);
        Participant host = new Participant("Host");
        host.setHost(true);
        host.setActive(true);
        host.setParticipating(true);
        host.setVote("5");
        room.addParticipant(host);
        return room;
    }

    @Test
    void revealedChoiceIsQueuedAndKeepsTheResult() {
        var service = new GameService();
        var room = roomWithVote(service, "pend-1");
        service.reveal("pend-1");

        service.setSequence("pend-1", "fib.scrum");

        assertTrue(room.areVotesRevealed(), "result must stay visible");
        assertEquals("5", room.getParticipant("Host").getVote(), "votes must be kept");
        assertEquals("fib.enh", room.getSequenceId(), "active sequence is unchanged");
        assertEquals("fib.scrum", room.getPendingSequenceId());
    }

    @Test
    void choosingTheActiveSequenceCancelsThePendingOne() {
        var service = new GameService();
        var room = roomWithVote(service, "pend-2");
        service.reveal("pend-2");
        service.setSequence("pend-2", "pow2");

        service.setSequence("pend-2", "fib.enh");

        assertNull(room.getPendingSequenceId());
        assertTrue(room.areVotesRevealed());
    }

    @Test
    void laterChoiceReplacesThePendingOne() {
        var service = new GameService();
        var room = roomWithVote(service, "pend-3");
        service.reveal("pend-3");
        service.setSequence("pend-3", "pow2");
        service.setSequence("pend-3", "tshirt");
        assertEquals("tshirt", room.getPendingSequenceId());
    }

    @Test
    void nextRoundActivatesAndClearsThePendingSequence() {
        var service = new GameService();
        var room = roomWithVote(service, "pend-4");
        service.reveal("pend-4");
        service.setSequence("pend-4", "fib.scrum");

        service.reset("pend-4");

        assertFalse(room.areVotesRevealed());
        assertNull(room.getParticipant("Host").getVote());
        assertEquals("fib.scrum", room.getSequenceId());
        assertNull(room.getPendingSequenceId());
    }

    @Test
    void votingStateChangeStaysImmediate() {
        var service = new GameService();
        var room = roomWithVote(service, "pend-5");

        service.setSequence("pend-5", "pow2");

        assertEquals("pow2", room.getSequenceId());
        assertNull(room.getPendingSequenceId());
        assertNull(room.getParticipant("Host").getVote(), "votes of another deck are cleared");
    }

    @Test
    void votingStateChoiceOfTheActiveSequenceIsANoOp() {
        var service = new GameService();
        var room = roomWithVote(service, "pend-6");

        service.setSequence("pend-6", "fib.enh");

        assertEquals("5", room.getParticipant("Host").getVote(), "no reset for the active sequence");
        assertNull(room.getPendingSequenceId());
    }

    @Test
    void pendingSequenceSurvivesAHostChange() {
        var service = new GameService();
        var room = roomWithVote(service, "pend-7");
        Participant other = new Participant("Other");
        other.setActive(true);
        other.setParticipating(true);
        room.addParticipant(other);
        service.reveal("pend-7");
        service.setSequence("pend-7", "tshirt");

        service.makeHost("pend-7", "Other");

        assertEquals("tshirt", room.getPendingSequenceId());
        assertTrue(room.getParticipant("Other").isHost());
    }
}
