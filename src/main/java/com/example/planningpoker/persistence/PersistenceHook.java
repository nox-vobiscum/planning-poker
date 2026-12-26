package com.example.planningpoker.persistence;

import com.example.planningpoker.model.Room;

import java.util.Map;

/**
 * Seam between the live game and persistent rooms. Only present when {@code features.persistentRooms.enabled}
 * is true; without a hook the game behaves exactly as before. Implementations must never throw into the game
 * and must not block on storage I/O (writes are debounced and asynchronous).
 */
public interface PersistenceHook {

    /** Admission decision for a brand-new WebSocket join. {@code code} is the canonical room code to use. */
    record JoinDecision(boolean allowed, String code, String reason) {}

    /** After any state change of a live room (cheap; decides itself whether a durable write is needed). */
    void onChange(Room room);

    void onJoin(Room room, String name);

    void onRename(Room room, String from, String to);

    /** The live room is closing (host closed it, deleted, or idle eviction). */
    void onClosed(Room room);

    /** Extra room-state fields, merged as {@code "persistence"} into the payload. Never null while enabled. */
    Map<String, Object> roomState(Room room);

    /**
     * Gate for a new (non-resume) join: quick-room codes pass unchanged; a persistent code needs a valid,
     * single-use join grant obtained through the PIN check and is mapped to its canonical code.
     */
    JoinDecision gateNewJoin(String requestedCode, String joinGrant);

    /**
     * Second check for a new join, called with the room's monitor held, once the live room is known: the code may
     * have become persistent (created or promoted) between {@link #gateNewJoin} and the room lookup. Memory only,
     * never blocks on storage.
     */
    JoinDecision recheckNewJoin(Room room, String joinGrant);
}
