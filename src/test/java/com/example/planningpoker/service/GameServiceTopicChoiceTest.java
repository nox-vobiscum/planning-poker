package com.example.planningpoker.service;

import com.example.planningpoker.model.Participant;
import com.example.planningpoker.model.Room;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The two ways to start the next round: keep the topic or remove it. */
class GameServiceTopicChoiceTest {

    private static final String URL = "https://jira.example.com/browse/PROJ-1";

    private static Room revealedRoom(GameService service, String code) {
        Room room = service.getOrCreateRoom(code);
        Participant host = new Participant("Host");
        host.setHost(true);
        host.setActive(true);
        host.setParticipating(true);
        host.setVote("5");
        room.addParticipant(host);
        service.saveTopic(code, URL);
        service.reveal(code);
        return room;
    }

    private static void assertVoting(Room room) {
        assertFalse(room.areVotesRevealed());
        assertNull(room.getParticipant("Host").getVote());
    }

    @Test
    void sameTopicKeepsLabelAndLink() {
        var service = new GameService();
        var room = revealedRoom(service, "topic-1");

        service.reset("topic-1");

        assertVoting(room);
        assertEquals("PROJ-1", room.getTopicLabel());
        assertEquals(URL, room.getTopicUrl());
    }

    @Test
    void newTopicRemovesLabelAndLink() {
        var service = new GameService();
        var room = revealedRoom(service, "topic-2");

        service.resetAndClearTopic("topic-2");

        assertVoting(room);
        assertNull(room.getTopicLabel());
        assertNull(room.getTopicUrl());
    }

    @Test
    void aTopicEnteredWhileTheResultIsShownIsNeverRemoved() {
        var service = new GameService();
        var room = revealedRoom(service, "topic-5");
        assertFalse(room.isTopicChangedSinceReveal());

        service.saveTopic("topic-5", "PROJ-2");
        assertTrue(room.isTopicChangedSinceReveal());
        service.saveTopic("topic-5", URL);
        assertFalse(room.isTopicChangedSinceReveal(), "the estimated topic again: the choice is back");

        service.saveTopic("topic-5", "PROJ-2");
        service.resetAndClearTopic("topic-5");
        assertVoting(room);
        assertEquals("PROJ-2", room.getTopicLabel());
        assertFalse(room.isTopicChangedSinceReveal(), "only relevant while a result is shown");
        assertEquals("PROJ-1", room.getHistory().get(0).topicLabel);
    }

    @Test
    void bothActionsActivateThePendingSequence() {
        var service = new GameService();
        var same = revealedRoom(service, "topic-3a");
        var fresh = revealedRoom(service, "topic-3b");
        service.setSequence("topic-3a", "fib.enh");
        service.setSequence("topic-3b", "fib.enh");

        service.reset("topic-3a");
        service.resetAndClearTopic("topic-3b");

        for (Room room : new Room[]{same, fresh}) {
            assertEquals("fib.enh", room.getSequenceId());
            assertNull(room.getPendingSequenceId());
        }
    }

    @Test
    void historyRecordsTheTopicThatWasPlayed() {
        var service = new GameService();
        var room = revealedRoom(service, "topic-4");

        service.reset("topic-4");
        service.setVote("topic-4", "Host", "8");
        service.reveal("topic-4");
        assertEquals(1, room.getHistory().size(), "same topic: one entry with two rounds");
        assertEquals(2, room.getHistory().get(0).rounds);

        service.resetAndClearTopic("topic-4");
        assertEquals("PROJ-1", room.getHistory().get(0).topicLabel, "clearing does not change the past");
        service.setVote("topic-4", "Host", "3");
        service.reveal("topic-4");

        assertEquals(2, room.getHistory().size());
        assertNull(room.getHistory().get(1).topicLabel);
        assertNull(room.getHistory().get(1).topicUrl);
    }

    @Test
    void repeatedCommandDoesNotTouchTheRoundThatHasStarted() {
        var service = new GameService();
        var room = revealedRoom(service, "topic-5");
        service.reset("topic-5");
        service.setVote("topic-5", "Host", "8");

        service.reset("topic-5");
        service.resetAndClearTopic("topic-5");

        assertEquals("8", room.getParticipant("Host").getVote());
        assertEquals("PROJ-1", room.getTopicLabel());
    }
}
