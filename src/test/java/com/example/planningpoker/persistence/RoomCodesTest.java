package com.example.planningpoker.persistence;

import com.example.planningpoker.model.RoomNames;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RoomCodesTest {

    @Test void randomIdsAreValidAndAvoidCharactersThatLookAlike() {
        for (int i = 0; i < 2000; i++) {
            String id = RoomCodes.random();
            assertTrue(RoomCodes.isValid(id), id);
            assertFalse(id.matches(".*[IO01].*"), id);
        }
    }

    @Test void randomIdsDoNotReadLikeWords() {
        for (int i = 0; i < 5000; i++) {
            String id = RoomCodes.random();
            assertTrue(id.matches(".*[A-Z].*") && id.matches(".*[2-9].*"), id);
            assertFalse(id.matches(".*([AEIOUY]|[A-Z]{3}|88|SS|HH).*"), id);
        }
    }

    @Test void typedIdsAreNormalized() {
        for (String typed : List.of("K7M2P", "k7m2p", " k7m2p ", "K7M-2P", "k7 m2p", "K7M2P\u200b", "K7M\u00a02P"))
            assertEquals("K7M2P", RoomCodes.normalize(typed), typed);
        assertEquals("", RoomCodes.normalize(null));
        for (String bad : List.of("", "K7M2", "K7M2PQ", "K7M2O", "K7M21", "\u00c4BCDE", "k7m2p"))
            assertFalse(RoomCodes.isValid(bad), bad);
        assertFalse(RoomCodes.isValid(null));
    }

    @Test void namesKeepEveryVisibleCharacter() {
        for (String name : List.of("Major redux - temp", "Planning Team 1+2", "B\u00fcro Team 1 & Team 2", "Team 1 (+Team2)",
                "a/b\\c", "50% #1?;:*|<>\"'", "\u8a08\u753b", "Sprint \ud83d\ude80", "\ud83d\udc69\u200d\ud83d\udcbb Dev", "x"))
            assertEquals(name, RoomNames.clean(name));
    }

    @Test void namesAreTidiedInsteadOfRefused() {
        assertEquals("Team A", RoomNames.clean("  Team\t\u00a0 A\n"));
        assertEquals("B\u00fcro", RoomNames.clean("Bu\u0308ro"));
        assertEquals("ab", RoomNames.clean("a\u202eb\u200b"));
        for (String blank : new String[]{null, "", "  ", "\u200b", "\u200d"}) assertNull(RoomNames.clean(blank));
        assertEquals("x".repeat(40), RoomNames.clean("x".repeat(60)));
        assertEquals("x".repeat(39), RoomNames.clean("x".repeat(39) + "\ud83d\ude80"), "no half emoji");
    }
}
