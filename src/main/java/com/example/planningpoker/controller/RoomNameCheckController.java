package com.example.planningpoker.controller;

import com.example.planningpoker.persistence.PersistentRooms;
import com.example.planningpoker.persistence.RoomCodes;
import com.example.planningpoker.service.GameService;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/** Read-only room lookups for the start page and the invitation, before somebody joins. */
@RestController
@RequestMapping("/api/rooms")
public class RoomNameCheckController {

    private final GameService gameService;
    private final PersistentRooms persistentRooms;

    public RoomNameCheckController(GameService gameService, PersistentRooms persistentRooms) {
        this.gameService = gameService;
        this.persistentRooms = persistentRooms;
    }

    /**
     * Whether a room with this ID is open or stored. The name is left out for permanent rooms: it is only shown to
     * people who know the PIN.
     */
    @GetMapping("/{roomCode}")
    public Map<String, Object> room(@PathVariable String roomCode) {
        String code = RoomCodes.normalize(roomCode);
        boolean permanent = persistentRooms.exists(code);
        var room = gameService.getRoom(code);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("exists", permanent || room != null);
        m.put("permanent", permanent);
        m.put("name", permanent || room == null ? null : room.getName());
        return m;
    }

    /**
     * Returns true if the given name is already used by any participant in the room.
     * URL: GET /api/rooms/{roomCode}/name-taken?name=Alice
     */
    @GetMapping("/{roomCode}/name-taken")
    public boolean isNameTaken(@PathVariable String roomCode, @RequestParam String name) {
        return !gameService.nameAvailability(RoomCodes.normalize(roomCode), name).available();
    }
}
