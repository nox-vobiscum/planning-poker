package com.example.planningpoker.persistence;

/** Lookup of permanent rooms for code that also runs without the feature. */
public interface PersistentRooms {

    /** Whether a permanent room with this ID is known. False as long as the room storage was never reachable. */
    boolean exists(String code);
}
