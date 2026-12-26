package com.example.planningpoker.persistence;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Storage port for persistent rooms. The first implementation is FTPS ({@link FileRoomStore}); an in-memory
 * store serves tests and the e2e profile. Implementations must be safe for concurrent use and throw
 * {@link IOException} when the backend is unavailable (callers keep the live room running).
 */
public interface RoomStore {

    /** Loads a room; empty if it does not exist. Throws if the file exists but cannot be read. */
    Optional<StoredRoom> load(String code) throws IOException;

    /** Writes the room (replacing the previous version). */
    void save(StoredRoom room) throws IOException;

    /** Removes the room including backups; no-op if absent. */
    void delete(String code) throws IOException;

    /** All stored room codes (used for the index and the retention sweep). */
    List<String> list() throws IOException;
}
