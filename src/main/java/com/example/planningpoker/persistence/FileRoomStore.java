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
        return RoomCodes.toFileName(code) + SUFFIX;
    }

    @Override public Optional<StoredRoom> load(String code) throws IOException {
        String main = path(code);
        IOException mainFailure = null;
        byte[] bytes = storage.getBytes(main);
        if (bytes != null) {
            try {
                return Optional.of(StoredRoom.fromJson(bytes));
            } catch (StoredRoom.UnsupportedSchemaException e) {
                throw e;
            } catch (IOException e) {
                mainFailure = e;
            }
        }
        byte[] backup = storage.getBytes(main + BACKUP);
        if (backup != null) {
            try {
                return Optional.of(StoredRoom.fromJson(backup));
            } catch (StoredRoom.UnsupportedSchemaException e) {
                throw e;
            } catch (IOException e) {
                throw mainFailure != null ? mainFailure : e;
            }
        }
        if (mainFailure != null) throw mainFailure; // never report "does not exist" for a damaged file
        return Optional.empty();
    }

    @Override public void save(StoredRoom room) throws IOException {
        storage.writeAtomically(path(room.code()), room.toJson(), FileRoomStore::isReadable);
    }

    @Override public void saveDroppingBackup(StoredRoom room) throws IOException {
        // Order: (1) write the new main file atomically. The sequence stores and verifies a temporary copy first and
        // never touches the last readable version (main file or backup) before the new file is stored and read back,
        // so after any failure up to here the room can still be loaded and the caller gets the error.
        // The commit point is the successful rename of the verified temporary file into place: from there on a
        // restart loads the new state, so this method must report success whatever happens next.
        // (2) Afterwards the main file is read back; only a confirmed match allows removing the backup (the previous
        // version with the old secrets or names). If the read-back fails or differs, the backup is simply kept.
        // (3) Removing the backup is best effort as well: a leftover is only read if the main file is lost and is
        // replaced by the next write (documented residual risk).
        String main = path(room.code());
        byte[] bytes = room.toJson();
        storage.writeAtomically(main, bytes, FileRoomStore::isReadable);
        boolean confirmed;
        try {
            confirmed = java.util.Arrays.equals(bytes, storage.getBytes(main));
        } catch (IOException | RuntimeException unknown) {
            confirmed = false;
        }
        if (!confirmed) return;
        try {
            storage.delete(main + BACKUP);
        } catch (IOException | RuntimeException leftover) {
            // not fatal, see above
        }
    }

    private static boolean isReadable(byte[] bytes) throws IOException {
        try {
            StoredRoom.fromJson(bytes);
            return true;
        } catch (StoredRoom.UnsupportedSchemaException e) {
            throw e;
        } catch (IOException damaged) {
            return false;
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
            String code = RoomCodes.fromFileName(base.substring(0, base.length() - SUFFIX.length()));
            if (RoomCodes.isValid(code)) codes.add(code);
        }
        return new ArrayList<>(codes);
    }
}
