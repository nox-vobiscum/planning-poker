package com.example.planningpoker.model;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CardSequencesConsensusTest {

    @Test
    void matchingNumbersFromTwoParticipantsAreConsensus() {
        assertTrue(CardSequences.isConsensus(List.of("5", "5")));
        assertTrue(CardSequences.isConsensus(List.of("0.5", "1/2", "0,5")));
    }

    @Test
    void aSingleNumericVoteIsNoConsensus() {
        assertFalse(CardSequences.isConsensus(List.of("5")));
        assertFalse(CardSequences.isConsensus(List.of()));
        assertFalse(CardSequences.isConsensus(null));
    }

    @Test
    void differingNumbersAreNoConsensus() {
        assertFalse(CardSequences.isConsensus(List.of("5", "8")));
    }

    @Test
    void abstentionsPreventConsensus() {
        assertFalse(CardSequences.isConsensus(Arrays.asList("5", null)));
        assertFalse(CardSequences.isConsensus(Arrays.asList("5", "5", null)));
        assertFalse(CardSequences.isConsensus(Arrays.asList("5", " ")));
    }

    @Test
    void specialCardsQuestionMarkAndInfinityPreventConsensus() {
        for (String special : CardSequences.SPECIALS) {
            assertFalse(CardSequences.isConsensus(List.of("5", special)), special);
            assertFalse(CardSequences.isConsensus(List.of("5", "5", special)), special);
        }
        assertFalse(CardSequences.isConsensus(List.of("5", "5", "∞")));
        assertFalse(CardSequences.isConsensus(List.of("5", "5", "?")));
    }

    @Test
    void specialCardsFollowTheMenuOrder() {
        assertTrue(CardSequences.SPECIALS.indexOf(CardSequences.COFFEE) < CardSequences.SPECIALS.indexOf(CardSequences.SPEECH));
        assertTrue(CardSequences.SPECIALS.indexOf(CardSequences.TELESCOPE) < CardSequences.SPECIALS.indexOf(CardSequences.RELEVANCE));
        assertTrue(CardSequences.SPECIALS.indexOf(CardSequences.RELEVANCE) < CardSequences.SPECIALS.indexOf(CardSequences.WAITING));
        assertTrue(CardSequences.SPECIALS.indexOf(CardSequences.WAITING) < CardSequences.SPECIALS.indexOf(CardSequences.RISK));
    }
}
