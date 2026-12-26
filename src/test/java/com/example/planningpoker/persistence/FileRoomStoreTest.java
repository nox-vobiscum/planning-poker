package com.example.planningpoker.persistence;

import com.example.planningpoker.storage.AtomicWrite;
import com.example.planningpoker.storage.FileStorage;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class FileRoomStoreTest {

    /** Map-backed FileStorage whose atomic write runs the real {@link AtomicWrite} sequence, with fault injection. */
    static final class FakeStorage implements FileStorage {
        final Map<String, byte[]> files = new TreeMap<>();
        /** Number of the {@link AtomicWrite.Ops} call that fails (0 = none); counts store/rename calls together. */
        int failOnOp;
        private int ops;

        private boolean ok() { return failOnOp == 0 || ++ops != failOnOp; }

        /** When true, reading any file inside the atomic write fails like a broken data connection. */
        boolean readFails;
        /** When true, the temporary file is stored damaged (the read-back no longer matches). */
        boolean corruptTmp;

        /** When true, delete() reports false and leaves the file (a failing FTP delete). */
        boolean deleteFails;

        @Override public void writeAtomically(String path, byte[] bytes, java.util.function.Predicate<byte[]> good) throws IOException {
            ops = 0;
            AtomicWrite.run(new AtomicWrite.Ops() {
                @Override public boolean store(String p, byte[] d) { if (!ok()) return false; files.put(p, corruptTmp ? new byte[]{1} : d); return true; }
                @Override public boolean exists(String p) { return files.containsKey(p); }
                @Override public byte[] read(String p) throws IOException { if (readFails) throw new IOException("426 data connection"); return files.get(p); }
                @Override public boolean rename(String from, String to) {
                    if (!ok()) return false;
                    files.put(to, files.remove(from));
                    return true;
                }
                @Override public boolean delete(String p) { return files.remove(p) != null; }
            }, path, bytes, good);
        }
        @Override public void putBytes(String p, byte[] b) { files.put(p, b); }
        @Override public byte[] getBytes(String p) { return files.get(p); }
        /** The n-th delete() call fails (0 = none). */
        int failDeleteAt;
        private int deletes;
        void failDeleteAt(int n) { failDeleteAt = n; deletes = 0; }
        @Override public boolean delete(String p) {
            if (failDeleteAt != 0 && ++deletes == failDeleteAt) return false;
            return !deleteFails && files.remove(p) != null;
        }
        @Override public List<String> list(String dir) { return new ArrayList<>(files.keySet()); }
        @Override public void ensureParentDirs(String p) { }
    }

    private final FakeStorage storage = new FakeStorage();
    private final FileRoomStore store = new FileRoomStore(storage);

    private static StoredRoom room(String code, long version) {
        Instant t = Instant.parse("2026-12-26T10:00:00Z");
        return new StoredRoom(1, code, version, t, t, t.plusSeconds(86400L * 180), "pin-hash", "rec-hash",
                new StoredRoom.Settings("fib.scrum", true, List.of("coffee"), false, true),
                List.of(new StoredRoom.HistoryItem(1, "PROJ-1", null, 3.5, 3.0, 2.0, 5.0, Map.of("3", 2, "5", 1), 3, 3, false, 1, t)),
                List.of(new StoredRoom.Session(t, 600, 1, 2, List.of("Ada", "Bob"))));
    }

    @Test void roundTripKeepsEveryFieldAndWritesNoVotesOrTokens() throws Exception {
        StoredRoom r = room("team-alpha", 3);
        store.save(r);
        assertEquals(r, store.load("team-alpha").orElseThrow());
        String json = new String(storage.files.get("team-alpha.json"), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"schemaVersion\" : 1"), json);
        assertFalse(json.toLowerCase().contains("token"));
        assertFalse(json.contains("\"vote\""), "individual votes are never part of the file");
    }

    @Test void missingRoomIsEmptyAndListShowsCodesOnly() throws Exception {
        assertTrue(store.load("nobody").isEmpty());
        store.save(room("alpha", 1));
        store.save(room("beta", 1));
        storage.files.put("alpha.json.tmp", new byte[]{1});
        storage.files.put("notes.txt", new byte[]{1});
        assertEquals(List.of("alpha", "beta"), store.list().stream().sorted().toList());
    }

    @Test void secondSaveKeepsThePreviousVersionAsBackup() throws Exception {
        store.save(room("alpha", 1));
        store.save(room("alpha", 2));
        assertEquals(2, store.load("alpha").orElseThrow().version());
        assertEquals(1, StoredRoom.fromJson(storage.files.get("alpha.json.bak")).version());
        assertFalse(storage.files.containsKey("alpha.json.tmp"), "the temp file is renamed away");
    }

    @Test void failedWriteLeavesTheOldVersionReadable() throws Exception {
        store.save(room("alpha", 1));
        for (int failAt = 1; failAt <= 3; failAt++) { // store tmp, keep backup, rename into place
            storage.failOnOp = failAt;
            assertThrows(IOException.class, () -> store.save(room("alpha", 9)), "failing step " + failAt);
            storage.failOnOp = 0;
            assertEquals(1, store.load("alpha").orElseThrow().version(), "failing step " + failAt);
        }
    }

    @Test void readsTheBackupWhenTheMainFileIsMissingOrDamaged() throws Exception {
        store.save(room("alpha", 1));
        store.save(room("alpha", 2));
        storage.files.remove("alpha.json"); // crash between the two renames
        assertEquals(1, store.load("alpha").orElseThrow().version());
        assertEquals(List.of("alpha"), store.list());

        storage.files.put("alpha.json", "{ truncated".getBytes(StandardCharsets.UTF_8));
        assertEquals(1, store.load("alpha").orElseThrow().version());
    }

    @Test void damagedFileWithoutBackupIsAnErrorNotAnEmptyResult() throws Exception {
        storage.files.put("alpha.json", "garbage".getBytes(StandardCharsets.UTF_8));
        assertThrows(IOException.class, () -> store.load("alpha"));
    }

    @Test void refusesFilesFromANewerSchema() throws Exception {
        String future = new String(room("alpha", 1).toJson(), StandardCharsets.UTF_8)
                .replace("\"schemaVersion\" : 1", "\"schemaVersion\" : 99");
        storage.files.put("alpha.json", future.getBytes(StandardCharsets.UTF_8));
        assertThrows(IOException.class, () -> store.load("alpha"));
    }

    @Test void ignoresUnknownFieldsOfCompatibleFiles() throws Exception {
        String extended = new String(room("alpha", 1).toJson(), StandardCharsets.UTF_8)
                .replace("\"code\" : \"alpha\",", "\"code\" : \"alpha\", \"futureField\" : 1,");
        storage.files.put("alpha.json", extended.getBytes(StandardCharsets.UTF_8));
        assertEquals("alpha", store.load("alpha").orElseThrow().code());
    }

    @Test void deleteRemovesMainBackupAndTempAndCodesAreValidated() throws Exception {
        store.save(room("alpha", 1));
        store.save(room("alpha", 2));
        storage.files.put("alpha.json.tmp", new byte[]{1});
        store.delete("alpha");
        assertTrue(storage.files.isEmpty());
        for (String bad : new String[]{"../etc/passwd", "a/b", "ab", "x.json", "ü-code", ""}) {
            assertThrows(IllegalArgumentException.class, () -> store.load(bad), bad);
        }
    }

    @Test void damagedMainFileIsNotRotatedOverAGoodBackup() throws Exception {
        store.save(room("alpha", 1));
        store.save(room("alpha", 2)); // main v2, bak v1
        storage.files.put("alpha.json", "{ damaged".getBytes(StandardCharsets.UTF_8));
        store.save(room("alpha", 3));
        assertEquals(3, store.load("alpha").orElseThrow().version());
        assertEquals(1, StoredRoom.fromJson(storage.files.get("alpha.json.bak")).version(), "the good backup survives");
    }

    @Test void deleteThatDoesNotRemoveTheFileIsAnError() throws Exception {
        store.save(room("alpha", 1));
        store.save(room("alpha", 2));
        storage.deleteFails = true;
        assertThrows(IOException.class, () -> store.delete("alpha"));
        storage.deleteFails = false;
        store.delete("alpha");
        assertTrue(storage.files.isEmpty());
        store.delete("alpha"); // already gone: fine
    }

    @Test void backupIsDeletedBeforeTheMainFile() throws Exception {
        store.save(room("alpha", 1));
        store.save(room("alpha", 2));
        List<String> order = new ArrayList<>();
        FileStorage spy = new FileStorage() {
            @Override public void writeAtomically(String p, byte[] b, java.util.function.Predicate<byte[]> g) { }
            @Override public void putBytes(String p, byte[] b) { }
            @Override public byte[] getBytes(String p) { return storage.getBytes(p); }
            @Override public boolean delete(String p) { order.add(p); return storage.delete(p); }
            @Override public List<String> list(String d) { return storage.list(d); }
            @Override public void ensureParentDirs(String p) { }
        };
        new FileRoomStore(spy).delete("alpha");
        assertTrue(order.indexOf("alpha.json.bak") < order.indexOf("alpha.json"), order.toString());
    }

    @Test void inMemoryStoreRoundTripsAndCanSimulateAnOutage() throws Exception {
        InMemoryRoomStore mem = new InMemoryRoomStore();
        mem.save(room("alpha", 1));
        assertEquals(room("alpha", 1), mem.load("alpha").orElseThrow());
        assertEquals(List.of("alpha"), mem.list());
        mem.setFailing(true);
        assertThrows(IOException.class, () -> mem.save(room("alpha", 2)));
        mem.setFailing(false);
        mem.delete("alpha");
        assertTrue(mem.load("alpha").isEmpty());
    }

    @Test void unreadableMainFileIsNeverTreatedAsDamaged() throws Exception {
        store.save(room("alpha", 1));
        storage.readFails = true;
        assertThrows(IOException.class, () -> store.save(room("alpha", 2)));
        storage.readFails = false;
        assertEquals(1, StoredRoom.fromJson(storage.files.get("alpha.json")).version(), "the main file is untouched");
        assertEquals(1, store.load("alpha").orElseThrow().version());
    }

    @Test void temporaryFileThatDoesNotVerifyIsNeverMovedIntoPlace() throws Exception {
        store.save(room("alpha", 1));
        storage.corruptTmp = true;
        assertThrows(IOException.class, () -> store.save(room("alpha", 2)));
        storage.corruptTmp = false;
        assertEquals(1, StoredRoom.fromJson(storage.files.get("alpha.json")).version());
        assertFalse(storage.files.containsKey("alpha.json.bak"), "nothing was rotated");
    }

    @Test void damagedMainWithoutBackupIsKeptUntilTheNewFileIsInPlace() throws Exception {
        storage.files.put("alpha.json", "{ damaged".getBytes(StandardCharsets.UTF_8));
        storage.failOnOp = 3; // store tmp, keep the damaged file as backup, rename into place fails
        assertThrows(IOException.class, () -> store.save(room("alpha", 1)));
        storage.failOnOp = 0;
        assertTrue(storage.files.containsKey("alpha.json.bak"), "the old bytes still exist somewhere");
    }

    @Test void listingFailureIsAnErrorNotAnEmptyIndex() {
        FileStorage failing = new FileStorage() {
            @Override public void writeAtomically(String p, byte[] b, java.util.function.Predicate<byte[]> g) { }
            @Override public void putBytes(String p, byte[] b) { }
            @Override public byte[] getBytes(String p) { return null; }
            @Override public boolean delete(String p) { return false; }
            @Override public List<String> list(String d) throws IOException { throw new IOException("450 listing failed"); }
            @Override public void ensureParentDirs(String p) { }
        };
        assertThrows(IOException.class, () -> new FileRoomStore(failing).list());
    }

    @Test void savingDroppingTheBackupLeavesNoOlderVersion() throws Exception {
        store.save(room("alpha", 1));
        store.save(room("alpha", 2)); // main v2, bak v1
        store.saveDroppingBackup(room("alpha", 3));
        assertEquals(3, store.load("alpha").orElseThrow().version());
        assertFalse(storage.files.containsKey("alpha.json.bak"));
        storage.deleteFails = true; // an old backup that cannot be removed fails the write (it is retried)
        store.save(room("alpha", 4));
        assertThrows(IOException.class, () -> store.saveDroppingBackup(room("alpha", 5)));
    }

    @Test void damagedMainWithAnUnusableBackupKeepsTheDamagedBytesUntilTheNewFileIsInPlace() throws Exception {
        storage.files.put("alpha.json", "{ damaged".getBytes(StandardCharsets.UTF_8));
        storage.files.put("alpha.json.bak", "{ also damaged".getBytes(StandardCharsets.UTF_8));
        storage.failOnOp = 3; // store tmp, keep damaged main as backup, rename into place fails
        assertThrows(IOException.class, () -> store.save(room("alpha", 1)));
        storage.failOnOp = 0;
        assertEquals("{ damaged", new String(storage.files.get("alpha.json.bak"), StandardCharsets.UTF_8));
        store.save(room("alpha", 2));
        assertEquals(2, store.load("alpha").orElseThrow().version());
    }

    @Test void droppingTheBackupHasADefinedStateAfterEveryFailingStep() throws Exception {
        // (1) the old backup cannot be removed: nothing changed, the caller gets the error and the old state
        store.save(room("alpha", 1));
        store.save(room("alpha", 2)); // main v2, bak v1
        storage.failDeleteAt(1);
        assertThrows(IOException.class, () -> store.saveDroppingBackup(room("alpha", 3)));
        storage.failDeleteAt(0);
        assertEquals(2, store.load("alpha").orElseThrow().version());

        // (2) the write itself fails at each of its steps: the old main file is still the valid state
        for (int failAt = 1; failAt <= 3; failAt++) {
            storage.files.remove("alpha.json.bak");
            storage.failOnOp = failAt;
            assertThrows(IOException.class, () -> store.saveDroppingBackup(room("alpha", 3)), "step " + failAt);
            storage.failOnOp = 0;
            assertEquals(2, store.load("alpha").orElseThrow().version(), "step " + failAt);
        }

        // (3) removing the temporary backup afterwards fails: the new state is committed and reported as success
        storage.files.remove("alpha.json.bak");
        storage.failDeleteAt(2);
        store.saveDroppingBackup(room("alpha", 3));
        storage.failDeleteAt(0);
        assertEquals(3, store.load("alpha").orElseThrow().version());
    }
}
