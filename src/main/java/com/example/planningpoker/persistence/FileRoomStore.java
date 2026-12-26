package com.example.planningpoker.persistence;

import com.example.planningpoker.storage.FileStorage;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * {@link RoomStore} on top of a {@link FileStorage} (FTPS in production): one JSON file per room,
 * written atomically with a {@code .bak} of the previous version. A read falls back to the backup when the main
 * file is missing (crash between the two renames) or unreadable.
 */
public class FileRoomStore implements RoomStore {

    static final String SUFFIX = ".json";
    static final String BACKUP = ".bak";
    static final String TEMP = ".tmp";

    private final FileStorage storage;

    public FileRoomStore(FileStorage storage) {
        this.storage = Objects.requireNonNull(storage);
    }

    private static String path(String code) {
        if (!RoomCodes.isValid(code)) throw new IllegalArgumentException("invalid room code");
        return code + SUFFIX;
    }

    @Override public Optional<StoredRoom> load(String code) throws IOException {
        String main = path(code);
        IOException mainFailure = null;
        byte[] bytes = storage.getBytes(main);
        if (bytes != null) {
            try {
                return Optional.of(StoredRoom.fromJson(bytes));
            } catch (IOException e) {
                mainFailure = e;
            }
        }
        byte[] backup = storage.getBytes(main + BACKUP);
        if (backup != null) {
            try {
                return Optional.of(StoredRoom.fromJson(backup));
            } catch (IOException e) {
                throw mainFailure != null ? mainFailure : e;
            }
        }
        if (mainFailure != null) throw mainFailure; // never report "does not exist" for a damaged file
        return Optional.empty();
    }

    @Override public void save(StoredRoom room) throws IOException {
        storage.writeAtomically(path(room.code()), room.toJson(), bytes -> {
            try { StoredRoom.fromJson(bytes); return true; } catch (IOException damaged) { return false; }
        });
    }

    @Override public void saveDroppingBackup(StoredRoom room) throws IOException {
        // Order: (1) remove the old backup, strictly: if that fails nothing has changed and the caller gets the error
        // together with the old state. (2) Write: the main file is replaced and the previous version briefly becomes
        // the backup. (3) Remove that backup again, best effort: the new state is already committed (the caller gets
        // its answer), and the leftover is only read if the main file is lost, and is replaced by the next write.
        String backup = path(room.code()) + BACKUP;
        storage.delete(backup);
        if (storage.getBytes(backup) != null) throw new IOException("the old backup could not be removed");
        save(room);
        try {
            storage.delete(backup);
        } catch (IOException | RuntimeException leftover) {
            // not fatal, see above
        }
    }

    @Override public void delete(String code) throws IOException {
        String main = path(code);
        // Backup first: if the main file survives a failure the room is still complete, never the other way round.
        storage.delete(main + BACKUP);
        storage.delete(main + TEMP);
        storage.delete(main);
        if (storage.getBytes(main) != null || storage.getBytes(main + BACKUP) != null) {
            throw new IOException("room file could not be deleted");
        }
    }

    @Override public List<String> list() throws IOException {
        Set<String> codes = new LinkedHashSet<>();
        for (String name : storage.list("")) {
            String base = name.endsWith(BACKUP) ? name.substring(0, name.length() - BACKUP.length()) : name;
            if (!base.endsWith(SUFFIX)) continue; // skips *.tmp and foreign files
            String code = base.substring(0, base.length() - SUFFIX.length());
            if (RoomCodes.isValid(code)) codes.add(code);
        }
        return new ArrayList<>(codes);
    }
}
