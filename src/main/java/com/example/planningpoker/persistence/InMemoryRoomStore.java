package com.example.planningpoker.persistence;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Volatile store for tests and the e2e profile. Serializes to JSON so the file format is exercised. */
public class InMemoryRoomStore implements RoomStore {

    private final Map<String, byte[]> files = new ConcurrentHashMap<>();
    private volatile boolean failing;

    /** Test hook: every operation throws while true (simulates an unreachable backend). */
    public void setFailing(boolean failing) { this.failing = failing; }

    private void check() throws IOException {
        if (failing) throw new IOException("in-memory store set to fail");
    }

    @Override public Optional<StoredRoom> load(String code) throws IOException {
        check();
        byte[] bytes = files.get(code);
        return bytes == null ? Optional.empty() : Optional.of(StoredRoom.fromJson(bytes));
    }

    @Override public void save(StoredRoom room) throws IOException {
        check();
        files.put(room.code(), room.toJson());
    }

    @Override public void delete(String code) throws IOException {
        check();
        files.remove(code);
    }

    @Override public List<String> list() throws IOException {
        check();
        return new ArrayList<>(files.keySet());
    }
}
