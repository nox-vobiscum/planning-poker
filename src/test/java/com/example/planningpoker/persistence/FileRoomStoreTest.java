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

        @Override public void writeAtomically(String path, byte[] bytes, AtomicWrite.Validator good) throws IOException {
            ops = 0;
            AtomicWrite.run(new AtomicWrite.Ops() {
                @Override public boolean store(String p, byte[] d) { if (!ok()) return false; files.put(p, corruptTmp ? new byte[]{1} : d); return true; }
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
        /** One-shot read failure for a path: the next getBytes() of it throws like a dropped data connection. */
        String failNextRead;
        /** One-shot: the next getBytes() of this path returns different bytes (a read-back that does not match). */
        String garbleNextRead;
        @Override public byte[] getBytes(String p) throws IOException {
            if (p.equals(failNextRead)) { failNextRead = null; throw new IOException("426 data connection"); }
            if (p.equals(garbleNextRead)) { garbleNextRead = null; return new byte[] {9}; }
            return files.get(p);
        }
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

    @Test
    void onlyFilesNamedAfterARoomIdAreListed() throws IOException {
        for (String name : List.of("Team-Alpha.json", "alpha.json", "ALPH.json", "ALPHAA.json", "ALPH1.json", "ALPH+.json"))
            storage.files.put(name, new byte[0]);
        assertEquals(List.of(), store.list());
        store.save(room("K7M2P", 1));
        assertTrue(storage.files.containsKey("K7M2P.json"));
        assertEquals(List.of("K7M2P"), store.list());
        for (String bad : List.of("k7m2p", "../ab", "", "K7M2P/")) {
            assertThrows(IllegalArgumentException.class, () -> store.load(bad), bad);
        }
    }

    private static StoredRoom room(String code, long version) {
        Instant t = Instant.parse("2026-12-26T10:00:00Z");
        return new StoredRoom(1, code, version, t, t, t.plusSeconds(86400L * 180), "pin-hash", "rec-hash",
                new StoredRoom.Settings("fib.scrum", true, List.of("coffee"), false, true, "Planning Team 1+2"),
                List.of(new StoredRoom.HistoryItem(1, "PROJ-1", null, 3.5, 3.0, 2.0, 5.0, Map.of("3", 2, "5", 1), 3, 3, false, 1, t)),
                List.of(new StoredRoom.Session(t, 600, 1, 2, List.of("Ada", "Bob"))));
    }

    @Test void roundTripKeepsEveryFieldAndWritesNoVotesOrTokens() throws Exception {
        StoredRoom r = room("TEAMA", 3);
        store.save(r);
        assertEquals(r, store.load("TEAMA").orElseThrow());
        String json = new String(storage.files.get("TEAMA.json"), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"schemaVersion\" : 1"), json);
        assertFalse(json.toLowerCase().contains("token"));
        assertFalse(json.contains("\"vote\""), "individual votes are never part of the file");
    }

    @Test void missingRoomIsEmptyAndListShowsCodesOnly() throws Exception {
        assertTrue(store.load("NBDYX").isEmpty());
        store.save(room("ALPHA", 1));
        store.save(room("BETAA", 1));
        storage.files.put("ALPHA.json.tmp", new byte[]{1});
        storage.files.put("notes.txt", new byte[]{1});
        assertEquals(List.of("ALPHA", "BETAA"), store.list().stream().sorted().toList());
    }

    @Test void secondSaveKeepsThePreviousVersionAsBackup() throws Exception {
        store.save(room("ALPHA", 1));
        store.save(room("ALPHA", 2));
        assertEquals(2, store.load("ALPHA").orElseThrow().version());
        assertEquals(1, StoredRoom.fromJson(storage.files.get("ALPHA.json.bak")).version());
        assertFalse(storage.files.containsKey("ALPHA.json.tmp"), "the temp file is renamed away");
    }

    @Test void failedWriteLeavesTheOldVersionReadable() throws Exception {
        store.save(room("ALPHA", 1));
        for (int failAt = 1; failAt <= 3; failAt++) { // store tmp, keep backup, rename into place
            storage.failOnOp = failAt;
            assertThrows(IOException.class, () -> store.save(room("ALPHA", 9)), "failing step " + failAt);
            storage.failOnOp = 0;
            assertEquals(1, store.load("ALPHA").orElseThrow().version(), "failing step " + failAt);
        }
    }

    @Test void readsTheBackupWhenTheMainFileIsMissingOrDamaged() throws Exception {
        store.save(room("ALPHA", 1));
        store.save(room("ALPHA", 2));
        storage.files.remove("ALPHA.json"); // crash between the two renames
        assertEquals(1, store.load("ALPHA").orElseThrow().version());
        assertEquals(List.of("ALPHA"), store.list());

        storage.files.put("ALPHA.json", "{ truncated".getBytes(StandardCharsets.UTF_8));
        assertEquals(1, store.load("ALPHA").orElseThrow().version());
    }

    @Test void damagedFileWithoutBackupIsAnErrorNotAnEmptyResult() throws Exception {
        storage.files.put("ALPHA.json", "garbage".getBytes(StandardCharsets.UTF_8));
        assertThrows(IOException.class, () -> store.load("ALPHA"));
    }

    @Test void refusesNewerMainEvenWithAReadableOlderBackup() throws Exception {
        byte[] future = """
                {"schemaVersion": 99, "code": "ALPHA", "settings": ["new format"]}
                """.getBytes(StandardCharsets.UTF_8);
        byte[] older = room("ALPHA", 1).toJson();
        storage.files.put("ALPHA.json", future);
        storage.files.put("ALPHA.json.bak", older);

        assertThrows(StoredRoom.UnsupportedSchemaException.class, () -> store.load("ALPHA"));
        assertThrows(StoredRoom.UnsupportedSchemaException.class, () -> store.save(room("ALPHA", 2)));
        assertThrows(StoredRoom.UnsupportedSchemaException.class, () -> store.saveDroppingBackup(room("ALPHA", 2)));
        assertArrayEquals(future, storage.files.get("ALPHA.json"));
        assertArrayEquals(older, storage.files.get("ALPHA.json.bak"));
    }

    @Test void refusesToReplaceOrDropANewerBackup() throws Exception {
        byte[] future = """
                {"schemaVersion": 99, "code": "ALPHA"}
                """.getBytes(StandardCharsets.UTF_8);
        storage.files.put("ALPHA.json.bak", future);
        assertThrows(StoredRoom.UnsupportedSchemaException.class, () -> store.load("ALPHA"));
        assertThrows(StoredRoom.UnsupportedSchemaException.class, () -> store.save(room("ALPHA", 2)));
        assertFalse(storage.files.containsKey("ALPHA.json"));

        byte[] older = room("ALPHA", 1).toJson();
        storage.files.put("ALPHA.json", older);
        assertThrows(StoredRoom.UnsupportedSchemaException.class, () -> store.saveDroppingBackup(room("ALPHA", 2)));
        assertArrayEquals(older, storage.files.get("ALPHA.json"));
        assertArrayEquals(future, storage.files.get("ALPHA.json.bak"));
    }

    @Test void ignoresUnknownFieldsOfCompatibleFiles() throws Exception {
        String extended = new String(room("ALPHA", 1).toJson(), StandardCharsets.UTF_8)
                .replace("\"code\" : \"ALPHA\",", "\"code\" : \"ALPHA\", \"futureField\" : 1,");
        storage.files.put("ALPHA.json", extended.getBytes(StandardCharsets.UTF_8));
        assertEquals("ALPHA", store.load("ALPHA").orElseThrow().code());
    }

    @Test void deleteRemovesMainBackupAndTempAndCodesAreValidated() throws Exception {
        store.save(room("ALPHA", 1));
        store.save(room("ALPHA", 2));
        storage.files.put("ALPHA.json.tmp", new byte[]{1});
        store.delete("ALPHA");
        assertTrue(storage.files.isEmpty());
        for (String bad : new String[]{"tab\there", "ab", " abc", ""}) {
            assertThrows(IllegalArgumentException.class, () -> store.load(bad), bad);
        }
    }

    @Test void damagedMainFileIsNotRotatedOverAGoodBackup() throws Exception {
        store.save(room("ALPHA", 1));
        store.save(room("ALPHA", 2)); // main v2, bak v1
        storage.files.put("ALPHA.json", "{ damaged".getBytes(StandardCharsets.UTF_8));
        store.save(room("ALPHA", 3));
        assertEquals(3, store.load("ALPHA").orElseThrow().version());
        assertEquals(1, StoredRoom.fromJson(storage.files.get("ALPHA.json.bak")).version(), "the good backup survives");
    }

    @Test void deleteThatDoesNotRemoveTheFileIsAnError() throws Exception {
        store.save(room("ALPHA", 1));
        store.save(room("ALPHA", 2));
        storage.deleteFails = true;
        assertThrows(IOException.class, () -> store.delete("ALPHA"));
        storage.deleteFails = false;
        store.delete("ALPHA");
        assertTrue(storage.files.isEmpty());
        store.delete("ALPHA"); // already gone: fine
    }

    @Test void backupIsDeletedBeforeTheMainFile() throws Exception {
        store.save(room("ALPHA", 1));
        store.save(room("ALPHA", 2));
        List<String> order = new ArrayList<>();
        FileStorage spy = new FileStorage() {
            @Override public void writeAtomically(String p, byte[] b, AtomicWrite.Validator g) { }
            @Override public void putBytes(String p, byte[] b) { }
            @Override public byte[] getBytes(String p) throws IOException { return storage.getBytes(p); }
            @Override public boolean delete(String p) { order.add(p); return storage.delete(p); }
            @Override public List<String> list(String d) { return storage.list(d); }
            @Override public void ensureParentDirs(String p) { }
        };
        new FileRoomStore(spy).delete("ALPHA");
        assertTrue(order.indexOf("ALPHA.json.bak") < order.indexOf("ALPHA.json"), order.toString());
    }

    @Test void inMemoryStoreRoundTripsAndCanSimulateAnOutage() throws Exception {
        InMemoryRoomStore mem = new InMemoryRoomStore();
        mem.save(room("ALPHA", 1));
        assertEquals(room("ALPHA", 1), mem.load("ALPHA").orElseThrow());
        assertEquals(List.of("ALPHA"), mem.list());
        mem.setFailing(true);
        assertThrows(IOException.class, () -> mem.save(room("ALPHA", 2)));
        mem.setFailing(false);
        mem.delete("ALPHA");
        assertTrue(mem.load("ALPHA").isEmpty());
    }

    @Test void unreadableMainFileIsNeverTreatedAsDamaged() throws Exception {
        store.save(room("ALPHA", 1));
        storage.readFails = true;
        assertThrows(IOException.class, () -> store.save(room("ALPHA", 2)));
        storage.readFails = false;
        assertEquals(1, StoredRoom.fromJson(storage.files.get("ALPHA.json")).version(), "the main file is untouched");
        assertEquals(1, store.load("ALPHA").orElseThrow().version());
    }

    @Test void temporaryFileThatDoesNotVerifyIsNeverMovedIntoPlace() throws Exception {
        store.save(room("ALPHA", 1));
        storage.corruptTmp = true;
        assertThrows(IOException.class, () -> store.save(room("ALPHA", 2)));
        storage.corruptTmp = false;
        assertEquals(1, StoredRoom.fromJson(storage.files.get("ALPHA.json")).version());
        assertFalse(storage.files.containsKey("ALPHA.json.bak"), "nothing was rotated");
    }

    @Test void damagedMainWithoutBackupIsKeptUntilTheNewFileIsInPlace() throws Exception {
        storage.files.put("ALPHA.json", "{ damaged".getBytes(StandardCharsets.UTF_8));
        storage.failOnOp = 3; // store tmp, keep the damaged file as backup, rename into place fails
        assertThrows(IOException.class, () -> store.save(room("ALPHA", 1)));
        storage.failOnOp = 0;
        assertTrue(storage.files.containsKey("ALPHA.json.bak"), "the old bytes still exist somewhere");
    }

    @Test void listingFailureIsAnErrorNotAnEmptyIndex() {
        FileStorage failing = new FileStorage() {
            @Override public void writeAtomically(String p, byte[] b, AtomicWrite.Validator g) { }
            @Override public void putBytes(String p, byte[] b) { }
            @Override public byte[] getBytes(String p) { return null; }
            @Override public boolean delete(String p) { return false; }
            @Override public List<String> list(String d) throws IOException { throw new IOException("450 listing failed"); }
            @Override public void ensureParentDirs(String p) { }
        };
        assertThrows(IOException.class, () -> new FileRoomStore(failing).list());
    }

    @Test void savingDroppingTheBackupLeavesNoOlderVersion() throws Exception {
        store.save(room("ALPHA", 1));
        store.save(room("ALPHA", 2)); // main v2, bak v1
        store.saveDroppingBackup(room("ALPHA", 3));
        assertEquals(3, store.load("ALPHA").orElseThrow().version());
        assertFalse(storage.files.containsKey("ALPHA.json.bak"));
        // A backup that cannot be removed afterwards does not fail the write: the new file is committed and verified.
        storage.deleteFails = true;
        store.save(room("ALPHA", 4));
        store.saveDroppingBackup(room("ALPHA", 5));
        assertEquals(5, store.load("ALPHA").orElseThrow().version());
    }

    @Test void damagedMainWithAnUnusableBackupKeepsTheDamagedBytesUntilTheNewFileIsInPlace() throws Exception {
        storage.files.put("ALPHA.json", "{ damaged".getBytes(StandardCharsets.UTF_8));
        storage.files.put("ALPHA.json.bak", "{ also damaged".getBytes(StandardCharsets.UTF_8));
        storage.failOnOp = 3; // store tmp, keep damaged main as backup, rename into place fails
        assertThrows(IOException.class, () -> store.save(room("ALPHA", 1)));
        storage.failOnOp = 0;
        assertEquals("{ damaged", new String(storage.files.get("ALPHA.json.bak"), StandardCharsets.UTF_8));
        store.save(room("ALPHA", 2));
        assertEquals(2, store.load("ALPHA").orElseThrow().version());
    }

    @Test void droppingTheBackupHasADefinedStateAfterEveryFailingStep() throws Exception {
        // the write itself fails at each of its steps: the old main file is still the valid state
        store.save(room("ALPHA", 1));
        store.save(room("ALPHA", 2)); // main v2, bak v1
        for (int failAt = 1; failAt <= 3; failAt++) {
            storage.files.remove("ALPHA.json.bak");
            storage.failOnOp = failAt;
            assertThrows(IOException.class, () -> store.saveDroppingBackup(room("ALPHA", 3)), "step " + failAt);
            storage.failOnOp = 0;
            assertEquals(2, store.load("ALPHA").orElseThrow().version(), "step " + failAt);
        }

        // removing the backup afterwards fails: the new state is committed and reported as success
        storage.files.remove("ALPHA.json.bak");
        storage.failDeleteAt(1);
        store.saveDroppingBackup(room("ALPHA", 3));
        storage.failDeleteAt(0);
        assertEquals(3, store.load("ALPHA").orElseThrow().version());
    }

    @Test void theLastReadableVersionSurvivesAFailedDroppingWriteWhenTheMainFileIsMissingOrDamaged() throws Exception {
        byte[] good = room("ALPHA", 7).toJson();
        for (boolean damaged : new boolean[] {false, true}) {
            // main file missing or damaged, valid backup
            storage.files.clear();
            storage.files.put("ALPHA.json.bak", good);
            if (damaged) storage.files.put("ALPHA.json", "{ damaged".getBytes(StandardCharsets.UTF_8));
            // every failing step of the write (store tmp, rename into place) and a temp copy that does not verify
            for (int failAt = 1; failAt <= 2; failAt++) {
                storage.failOnOp = failAt;
                int step = failAt;
                assertThrows(IOException.class, () -> store.saveDroppingBackup(room("ALPHA", 8)),
                        (damaged ? "damaged" : "MSSNG") + " main, failing step " + step);
                storage.failOnOp = 0;
                assertArrayEquals(good, storage.files.get("ALPHA.json.bak"), "the backup must stay untouched");
                assertEquals(7, store.load("ALPHA").orElseThrow().version(),
                        "still loadable from the backup after a failure at step " + step);
            }
            storage.corruptTmp = true;
            assertThrows(IOException.class, () -> store.saveDroppingBackup(room("ALPHA", 8)));
            storage.corruptTmp = false;
            assertArrayEquals(good, storage.files.get("ALPHA.json.bak"));
            assertEquals(7, store.load("ALPHA").orElseThrow().version());

            // and once the write succeeds, the new version is the main file and the old backup is gone
            store.saveDroppingBackup(room("ALPHA", 8));
            assertEquals(8, store.load("ALPHA").orElseThrow().version());
            assertFalse(storage.files.containsKey("ALPHA.json.bak"));
        }
    }

    @Test void afterTheVerifiedTempFileIsRenamedAFailingReadBackIsNotReportedAsAFailedWrite() throws Exception {
        for (String fault : new String[] {"fails", "differs"}) {
            storage.files.clear();
            store.save(room("ALPHA", 1));
            store.save(room("ALPHA", 2)); // main v2, bak v1
            if (fault.equals("fails")) storage.failNextRead = "ALPHA.json"; else storage.garbleNextRead = "ALPHA.json";
            // the rename of the verified temp file succeeded (commit point), only the confirmation read fails
            store.saveDroppingBackup(room("ALPHA", 3)); // must not throw: a restart already loads the new state
            assertEquals(3, store.load("ALPHA").orElseThrow().version(), fault);
            // the backup is only removed once the new file is confirmed, so it is kept here (harmless leftover)
            assertTrue(storage.files.containsKey("ALPHA.json.bak"), fault);
        }
    }
}
