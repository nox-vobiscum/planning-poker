package com.example.planningpoker.controller;

import com.example.planningpoker.model.Room;
import com.example.planningpoker.persistence.PersistentRooms;
import com.example.planningpoker.persistence.RoomCodes;
import com.example.planningpoker.service.GameService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;

/** Pages of the app. {@code roomCode} is the room ID everywhere (see {@link RoomCodes}). */
@Controller
public class GameController {

    private final PersistentRooms persistentRooms;
    private final GameService gameService;

    public GameController(PersistentRooms persistentRooms, GameService gameService) {
        this.persistentRooms = persistentRooms;
        this.gameService = gameService;
    }

    @GetMapping("/")
    public String landingPage() {
        return "index";
    }

    /** Invitation page. Without a usable room ID there is nothing to join, so the start page asks for it. */
    @GetMapping("/invite")
    public String invite(@RequestParam(name = "roomCode", required = false) String roomCode, Model model) {
        String code = RoomCodes.normalize(roomCode);
        if (!RoomCodes.isValid(code)) return askForId(roomCode);
        return invitation(code, model);
    }

    /** Opens a new quick room and leads its first participant, the host, into it. */
    @PostMapping("/create")
    public String createRoom(@RequestParam(required = false) String participantName,
                             @RequestParam(required = false) String roomName) {
        String pName = safeTrim(participantName);
        if (pName.isEmpty()) return "redirect:/";
        Room room = gameService.createRoom(roomName, persistentRooms::exists);
        return toRoom(room.getCode(), pName);
    }

    @PostMapping("/join")
    public String joinRoom(@RequestParam(required = false) String participantName,
                           @RequestParam(required = false) String roomCode) {
        String pName = safeTrim(participantName);
        String code = RoomCodes.normalize(roomCode);
        if (pName.isEmpty() || !RoomCodes.isValid(code)) return askForId(roomCode);
        return toRoom(code, pName);
    }

    /**
     * Room view.
     * Legacy preflight URLs render too: a display name cannot authenticate or reject a resume.
     */
    @GetMapping("/room")
    public String getRoom(
            @RequestParam(name = "roomCode", required = false) String roomCode,
            @RequestParam(name = "participantName", required = false) String participantName,
            Model model) {
        String code = RoomCodes.normalize(roomCode);
        if (!RoomCodes.isValid(code)) return askForId(roomCode);

        // Deep-link without participant name → show invite page (lets user enter name)
        String pName = safeTrim(participantName);
        if (pName.isEmpty()) return invitation(code, model);

        // Room data and commands remain gated by WebSocket authentication; the name arrives with the first room state.
        model.addAttribute("participantName", pName);
        model.addAttribute("roomCode", code);
        model.addAttribute("roomName", visibleName(code));

        // Card rows (rendered via th:each in the template)
        model.addAttribute("cardsRow1", new String[]{"1", "2", "3", "5"});
        model.addAttribute("cardsRow2", new String[]{"8", "13", "20", "40"});
        model.addAttribute("cardsRow3", new String[]{"❓", "💬", "☕"});

        return "room";
    }

    // --- helpers ---
    private String invitation(String code, Model model) {
        model.addAttribute("roomCode", code);
        model.addAttribute("roomName", visibleName(code));
        return "invite";
    }

    /** Name of an open quick room, or null. The name of a permanent room is only shown after the PIN. */
    private String visibleName(String code) {
        Room room = gameService.getRoom(code);
        return room == null || persistentRooms.exists(code) ? null : room.getName();
    }

    /** Start page with the "Join room" form; it explains what is wrong with the given ID. */
    private static String askForId(String given) {
        return "redirect:/?join=" + encode(safeTrim(given));
    }

    /**
     * Redirect to GET /room with encoded params to support refresh/deep-linking. encode() also covers '+', which
     * encodeQueryParam() leaves and the next request reads as a space.
     * Rendering is not admission; only the authenticated WebSocket can admit a participant.
     */
    private static String toRoom(String code, String participantName) {
        return "redirect:/room?roomCode=" + code + "&participantName=" + encode(participantName);
    }

    private static String encode(String value) { return UriUtils.encode(value, StandardCharsets.UTF_8); }

    private static String safeTrim(String s) {
        return (s == null) ? "" : s.trim();
    }
}
