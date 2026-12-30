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

    private static final List<String> SPECIAL_CODES = List.of("Major redux  - temp", "Planning Team 1+2",
            "B\u00fcro Team 1 & Team 2", "Team 1 (+Team2)", "../../etc/passwd", "a\\b", "...", "~1/~0", "50% #1?;:*|<>\"'",
            "\u8a08\u753b\u4f1a\u8b70", "Sprint \ud83d\ude80", "SPRINT-42", "+0020", "\u00fc".repeat(40));

    @Test
    void anyVisibleCodeIsStoredUnderAPlainAsciiFileName() throws IOException {
        for (String code : SPECIAL_CODES) store.save(room(code, 1));
        for (String name : storage.files.keySet()) assertTrue(name.matches("[A-Za-z0-9_+-]{1,200}\\.json"), name);
        assertEquals(new HashSet<>(SPECIAL_CODES), new HashSet<>(store.list()));
        for (String code : SPECIAL_CODES) assertEquals(code, store.load(code).orElseThrow().code());
        assertTrue(storage.files.containsKey("B+00fcro+0020Team+00201+0020+0026+0020Team+00202.json"));
        assertTrue(storage.files.containsKey("SPRINT-42.json"));
    }

    @Test
    void foreignFileNamesAreNotListed() throws IOException {
        for (String name : List.of("a b.json", "abc+.json", "abc+00.json", "abc+zzzz.json", "abc+00FC.json", "abc+0061.json", "ab.json"))
            storage.files.put(name, new byte[0]);
        assertEquals(List.of(), store.list());
    }

    @Test
    void codesWithInvisibleCharactersAreRefused() {
        for (String ok : SPECIAL_CODES) assertTrue(RoomCodes.isValid(ok), ok);
        for (String bad : List.of(" abc", "abc ", "   ", "a\tb", "a\nb", "abc\n", "ab", "x".repeat(41), "a\u00a0b", "a\u200bb",
                "a\u202eb", "ab\ud83d", "a\u2028b")) assertFalse(RoomCodes.isValid(bad), bad);
    }

    @Test
    void pathSegmentsCarrySlashesAndTildes() {
        assertEquals("a/b\\c~1", RoomCodes.fromPath("a~1b~2c~01"));
        assertEquals("Team 1+2", RoomCodes.fromPath("Team 1+2"));
    }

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

    @Test void refusesNewerMainEvenWithAReadableOlderBackup() throws Exception {
        byte[] future = """
                {"schemaVersion": 99, "code": "alpha", "settings": ["new format"]}
                """.getBytes(StandardCharsets.UTF_8);
        byte[] older = room("alpha", 1).toJson();
        storage.files.put("alpha.json", future);
        storage.files.put("alpha.json.bak", older);

        assertThrows(StoredRoom.UnsupportedSchemaException.class, () -> store.load("alpha"));
        assertThrows(StoredRoom.UnsupportedSchemaException.class, () -> store.save(room("alpha", 2)));
        assertThrows(StoredRoom.UnsupportedSchemaException.class, () -> store.saveDroppingBackup(room("alpha", 2)));
        assertArrayEquals(future, storage.files.get("alpha.json"));
        assertArrayEquals(older, storage.files.get("alpha.json.bak"));
    }

    @Test void refusesToReplaceOrDropANewerBackup() throws Exception {
        byte[] future = """
                {"schemaVersion": 99, "code": "alpha"}
                """.getBytes(StandardCharsets.UTF_8);
        storage.files.put("alpha.json.bak", future);
        assertThrows(StoredRoom.UnsupportedSchemaException.class, () -> store.load("alpha"));
        assertThrows(StoredRoom.UnsupportedSchemaException.class, () -> store.save(room("alpha", 2)));
        assertFalse(storage.files.containsKey("alpha.json"));

        byte[] older = room("alpha", 1).toJson();
        storage.files.put("alpha.json", older);
        assertThrows(StoredRoom.UnsupportedSchemaException.class, () -> store.saveDroppingBackup(room("alpha", 2)));
        assertArrayEquals(older, storage.files.get("alpha.json"));
        assertArrayEquals(future, storage.files.get("alpha.json.bak"));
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
        for (String bad : new String[]{"tab\there", "ab", " abc", ""}) {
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
            @Override public void writeAtomically(String p, byte[] b, AtomicWrite.Validator g) { }
            @Override public void putBytes(String p, byte[] b) { }
            @Override public byte[] getBytes(String p) throws IOException { return storage.getBytes(p); }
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
        store.save(room("alpha", 1));
        store.save(room("alpha", 2)); // main v2, bak v1
        store.saveDroppingBackup(room("alpha", 3));
        assertEquals(3, store.load("alpha").orElseThrow().version());
        assertFalse(storage.files.containsKey("alpha.json.bak"));
        // A backup that cannot be removed afterwards does not fail the write: the new file is committed and verified.
        storage.deleteFails = true;
        store.save(room("alpha", 4));
        store.saveDroppingBackup(room("alpha", 5));
        assertEquals(5, store.load("alpha").orElseThrow().version());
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
        // the write itself fails at each of its steps: the old main file is still the valid state
        store.save(room("alpha", 1));
        store.save(room("alpha", 2)); // main v2, bak v1
        for (int failAt = 1; failAt <= 3; failAt++) {
            storage.files.remove("alpha.json.bak");
            storage.failOnOp = failAt;
            assertThrows(IOException.class, () -> store.saveDroppingBackup(room("alpha", 3)), "step " + failAt);
            storage.failOnOp = 0;
            assertEquals(2, store.load("alpha").orElseThrow().version(), "step " + failAt);
        }

        // removing the backup afterwards fails: the new state is committed and reported as success
        storage.files.remove("alpha.json.bak");
        storage.failDeleteAt(1);
        store.saveDroppingBackup(room("alpha", 3));
        storage.failDeleteAt(0);
        assertEquals(3, store.load("alpha").orElseThrow().version());
    }

    @Test void theLastReadableVersionSurvivesAFailedDroppingWriteWhenTheMainFileIsMissingOrDamaged() throws Exception {
        byte[] good = room("alpha", 7).toJson();
        for (boolean damaged : new boolean[] {false, true}) {
            // main file missing or damaged, valid backup
            storage.files.clear();
            storage.files.put("alpha.json.bak", good);
            if (damaged) storage.files.put("alpha.json", "{ damaged".getBytes(StandardCharsets.UTF_8));
            // every failing step of the write (store tmp, rename into place) and a temp copy that does not verify
            for (int failAt = 1; failAt <= 2; failAt++) {
                storage.failOnOp = failAt;
                int step = failAt;
                assertThrows(IOException.class, () -> store.saveDroppingBackup(room("alpha", 8)),
                        (damaged ? "damaged" : "missing") + " main, failing step " + step);
                storage.failOnOp = 0;
                assertArrayEquals(good, storage.files.get("alpha.json.bak"), "the backup must stay untouched");
                assertEquals(7, store.load("alpha").orElseThrow().version(),
                        "still loadable from the backup after a failure at step " + step);
            }
            storage.corruptTmp = true;
            assertThrows(IOException.class, () -> store.saveDroppingBackup(room("alpha", 8)));
            storage.corruptTmp = false;
            assertArrayEquals(good, storage.files.get("alpha.json.bak"));
            assertEquals(7, store.load("alpha").orElseThrow().version());

            // and once the write succeeds, the new version is the main file and the old backup is gone
            store.saveDroppingBackup(room("alpha", 8));
            assertEquals(8, store.load("alpha").orElseThrow().version());
            assertFalse(storage.files.containsKey("alpha.json.bak"));
        }
    }

    @Test void afterTheVerifiedTempFileIsRenamedAFailingReadBackIsNotReportedAsAFailedWrite() throws Exception {
        for (String fault : new String[] {"fails", "differs"}) {
            storage.files.clear();
            store.save(room("alpha", 1));
            store.save(room("alpha", 2)); // main v2, bak v1
            if (fault.equals("fails")) storage.failNextRead = "alpha.json"; else storage.garbleNextRead = "alpha.json";
            // the rename of the verified temp file succeeded (commit point), only the confirmation read fails
            store.saveDroppingBackup(room("alpha", 3)); // must not throw: a restart already loads the new state
            assertEquals(3, store.load("alpha").orElseThrow().version(), fault);
            // the backup is only removed once the new file is confirmed, so it is kept here (harmless leftover)
            assertTrue(storage.files.containsKey("alpha.json.bak"), fault);
        }
    }
}
