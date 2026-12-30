package com.example.planningpoker.controller;

import com.example.planningpoker.model.Participant;
import com.example.planningpoker.persistence.PersistentRooms;
import com.example.planningpoker.rooms.web.NameAvailabilityController;
import com.example.planningpoker.service.GameService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.ui.ExtendedModelMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RoomNameCheckControllerTest {
    private final GameService service = new GameService();
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new RoomNameCheckController(service, "PERMA"::equals), new NameAvailabilityController(service)).build();

    private void check(String code, String name, boolean available, String suggestion) throws Exception {
        mvc.perform(get("/api/rooms/{code}/name-taken", code).param("name", name))
                .andExpect(status().isOk()).andExpect(content().string(String.valueOf(!available)));
        mvc.perform(get("/api/rooms/{code}/name-available", code).param("name", name))
                .andExpect(status().isOk()).andExpect(jsonPath("$.available").value(available))
                .andExpect(jsonPath("$.suggestion").value(suggestion));
    }

    @Test void readsDoNotCreateRoomsOrReserveNames() throws Exception {
        check("ABSNT", " Alice ", true, "Alice");
        assertNull(service.getRoom("ABSNT"));
        var room = service.getOrCreateRoom("LJVEQ");
        check("LJVEQ", "Alice", true, "Alice");
        assertTrue(room.reserveName("Alice", "socket"));
    }

    @Test void liveActiveInactiveAndPendingNamesUseTheSameTrimmedCaseSensitiveRules() throws Exception {
        var room = service.getOrCreateRoom("LJVEQ");
        var alice = new Participant("Alice");
        room.addParticipant(alice);
        check(" lj-veq ", " Alice ", false, "Alice (2)");
        alice.setActive(false);
        check("LJVEQ", "Alice", false, "Alice (2)");
        check("LJVEQ", "alice", true, "alice");
        assertTrue(room.reserveName("Alice (2)", "pending"));
        check("LJVEQ", "Alice", false, "Alice (3)");
        check("LJVEQ", "Alice (2)", false, "Alice (3)");
        room.releaseName("Alice (2)", "wrong-socket");
        check("LJVEQ", "Alice (2)", false, "Alice (3)");
        room.releaseName("Alice (2)", "pending");
        check("LJVEQ", "Alice (2)", true, "Alice (2)");
    }

    @Test void releasedLiveNamesAreFreeWithoutWaitingForASnapshot() throws Exception {
        var room = service.getOrCreateRoom("LJVEQ");
        room.addParticipant(new Participant("Alice"));
        check("LJVEQ", "Alice", false, "Alice (2)");
        room.removeParticipant("Alice");
        check("LJVEQ", "Alice", true, "Alice");
        check("THERE", "Alice", true, "Alice");
    }

    @Test void legacyPreflightRendersWithoutAdmittingOrRejectingAnIdentity() {
        var room = service.getOrCreateRoom("LJVEQ");
        room.addParticipant(new Participant("Alice"));
        var controller = new GameController(mock(PersistentRooms.class), service);
        var model = new ExtendedModelMap();
        assertEquals("room", controller.getRoom("LJVEQ", "Alice", model));
        assertEquals("Alice", model.get("participantName"));
        assertEquals(1, room.getParticipants().size());
        assertEquals("room", controller.getRoom("NTCRE", "Alice", new ExtendedModelMap()));
        assertNull(service.getRoom("NTCRE"));
        assertEquals("invite", controller.getRoom("LJVEQ", "", new ExtendedModelMap()));
    }

    @Test void postKeepsRequiredValidationAndDoesNotAddNameOnlyPreflight() {
        var controller = new GameController(mock(PersistentRooms.class), service);
        assertEquals("redirect:/?join=LJVEQ", controller.joinRoom(" ", "LJVEQ"));
        assertEquals("redirect:/room?roomCode=LJVEQ&participantName=Alice%2BBob", controller.joinRoom(" Alice+Bob ", " ljv-eq "));
        assertNull(service.getRoom("LJVEQ"));
    }

    @Test void pagesWithoutAUsableIdLeadToTheJoinForm() {
        var controller = new GameController(mock(PersistentRooms.class), service);
        assertEquals("redirect:/?join=Team%20%26%20Co", controller.joinRoom("Alice", "Team & Co"));
        assertEquals("redirect:/?join=Team-Alpha", controller.getRoom("Team-Alpha", "Alice", new ExtendedModelMap()));
        assertEquals("redirect:/?join=", controller.getRoom(null, "Alice", new ExtendedModelMap()));
        assertEquals("redirect:/?join=", controller.invite(null, new ExtendedModelMap()));
    }

    @Test void createOpensARoomWithAGeneratedIdAndAName() {
        var controller = new GameController("PERMA"::equals, service);
        String target = controller.createRoom(" Alice ", " Planning  Team 1+2 ");
        var match = java.util.regex.Pattern.compile("redirect:/room\\?roomCode=([A-Z2-9]{5})&participantName=Alice").matcher(target);
        assertTrue(match.matches(), target);
        assertEquals("Planning Team 1+2", service.getRoom(match.group(1)).getName());
        assertEquals("redirect:/", controller.createRoom(" ", "Planning"));
    }

    @Test void lookupShowsOpenRoomsAndHidesNamesOfPermanentOnes() throws Exception {
        service.getOrCreateRoom("LJVEQ").setName("Planning");
        service.getOrCreateRoom("PERMA").setName("Secret");
        mvc.perform(get("/api/rooms/ljveq")).andExpect(jsonPath("$.code").value("LJVEQ"))
                .andExpect(jsonPath("$.exists").value(true)).andExpect(jsonPath("$.name").value("Planning"));
        mvc.perform(get("/api/rooms/PERMA")).andExpect(jsonPath("$.exists").value(true))
                .andExpect(jsonPath("$.permanent").value(true)).andExpect(jsonPath("$.name").isEmpty());
        mvc.perform(get("/api/rooms/ABSNT")).andExpect(jsonPath("$.exists").value(false));
        var model = new ExtendedModelMap();
        assertEquals("invite", new GameController("PERMA"::equals, service).invite("PERMA", model));
        assertNull(model.get("roomName"), "the invitation must not reveal it either");
    }
}
