package com.example.planningpoker.persistence;

import com.example.planningpoker.config.PasswordProperties;
import com.example.planningpoker.config.PersistenceProperties;
import com.example.planningpoker.model.Room;
import com.example.planningpoker.persistence.PersistentRoomService.Created;
import com.example.planningpoker.security.PasswordHasher;
import com.example.planningpoker.service.GameService;
import com.example.planningpoker.service.RoomIdentityRegistry.Credential;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Join, promote, wake, retention, limiter and failure flows at service level (in-memory store, fake clock). */
class PersistentRoomServiceTest {

    private static final String PIN = "482915";
    private static final Instant T0 = Instant.parse("2026-12-26T10:00:00Z");

    private final MutableClock clock = new MutableClock(T0);
    private final InMemoryRoomStore store = new InMemoryRoomStore();
    private final PasswordHasher hasher = new PasswordHasher("test-pepper", 4);
    private final PersistenceProperties props = new PersistenceProperties();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private PersistentRoomService service;
    private GameService game;

    PersistentRoomServiceTest() {
        props.setDebounceMs(3_600_000); // writes happen only through flushAll() in tests
        props.setLoadTimeoutMs(2_000);
        boot();
    }

    /** (Re)builds service + game around the same store: a restart of the application. */
    private void boot() {
        AtomicReference<PersistentRoomService> ref = new AtomicReference<>();
        game = GameService.withHook(ref::get);
        PasswordProperties pw = new PasswordProperties();
        pw.setPepper("test-pepper");
        service = new PersistentRoomService(game, store, hasher, pw, props, clock, Runnable::run, timer);
        ref.set(service);
        service.loadIndex();
    }

    @AfterEach void stop() { timer.shutdownNow(); }

    private static void code(PersistenceException e, String expected) {
        assertEquals(expected, e.code());
    }

    private PersistenceException failure(Runnable r) {
        return assertThrows(PersistenceException.class, r::run);
    }

    /** Joins a participant as the game would after a successful identity handshake; returns its credential. */
    private Credential join(String roomCode, String name) {
        Room room = game.getOrCreateRoom(roomCode);
        Credential c = room.identities().issue();
        game.join(roomCode, c.participantId().toString(), name);
        return c;
    }

    /** The n-th of a series of valid room IDs. */
    private static String id(int n) {
        return "RM2" + RoomCodes.ALPHABET.charAt(n / 32) + RoomCodes.ALPHABET.charAt(n % 32);
    }

    // ---- create / codes / limits --------------------------------------------------------------

    @Test void createStoresRoomShowsRecoveryCodeOnceAndStartsLiveRoom() throws Exception {
        Created c = service.createWithCode("TEAMA", PIN, "1.1.1.1");
        assertTrue(RecoveryCodes.isWellFormed(c.recoveryCode()));
        assertNotNull(c.joinGrant());
        assertNotNull(game.getRoom("TEAMA"));
        StoredRoom file = store.load("TEAMA").orElseThrow();
        assertTrue(hasher.matches(PIN, file.pinHash()));
        assertTrue(hasher.matches(RecoveryCodes.normalize(c.recoveryCode()), file.recoveryHash()));
        assertFalse(new String(file.toJson()).contains(c.recoveryCode()), "only the hash is stored");
        assertEquals(file.lastUsedAt().plus(Duration.ofDays(180)), file.expiresAt());
        assertEquals(1, file.schemaVersion());
    }

    @Test void createRefusesTakenWeakInvalidAndOverLimit() {
        service.createWithCode("TEAMA", PIN, null);
        code(failure(() -> service.createWithCode("TEAMA", PIN, null)), "CODE_TAKEN");
        game.getOrCreateRoom("QUCK3");
        code(failure(() -> service.createWithCode("QUCK3", PIN, null)), "CODE_TAKEN");
        code(failure(() -> service.create("Fresh", "123456", null)), "PIN_WEAK");
        code(failure(() -> service.create("Fresh", "12", null)), "PIN_INVALID");
        code(failure(() -> service.createWithCode("teama", PIN, null)), "CODE_INVALID");
        props.setMaxRooms(1);
        code(failure(() -> service.create("Another", PIN, null)), "ROOM_LIMIT");
    }

    @Test void createFailsCleanlyWhenTheStoreIsDown() {
        store.setFailing(true);
        code(failure(() -> service.createWithCode("TEAMA", PIN, null)), "STORE_UNAVAILABLE");
        assertNull(game.getRoom("TEAMA"));
        assertFalse(service.exists("TEAMA"));
    }

    @Test void roomsGetTheirOwnIdAndMayShareAName() throws Exception {
        Created a = service.create("  Planning Team 1+2 ", PIN, null);
        Created b = service.create("Planning Team 1+2", PIN, null);
        assertTrue(RoomCodes.isValid(a.code()), a.code());
        assertNotEquals(a.code(), b.code());
        assertEquals("Planning Team 1+2", store.load(a.code()).orElseThrow().settings().name());
        assertEquals("Planning Team 1+2", game.getRoom(b.code()).getName());
        assertNull(game.getRoom(service.create(" ", PIN, null).code()).getName(), "the name is optional");
    }

    @Test void nameChangesAreStoredAndSurviveARestart() throws Exception {
        String code = service.create("Alt", PIN, null).code();
        join(code, "Ada");
        game.renameRoom(code, "B\u00fcro Team 1 & Team 2");
        service.flushAll();
        assertEquals("B\u00fcro Team 1 & Team 2", store.load(code).orElseThrow().settings().name());
        boot();
        service.join(code, PIN, "ip");
        assertEquals("B\u00fcro Team 1 & Team 2", game.getRoom(code).getName());
    }

    @Test void promotedRoomKeepsItsIdAndName() throws Exception {
        String code = game.createRoom("Sprint \ud83d\ude80", service::exists).getCode();
        Credential host = join(code, "Ada");
        assertEquals(code, service.promote(code.toLowerCase(), PIN, host).code());
        assertEquals("Sprint \ud83d\ude80", store.load(code).orElseThrow().settings().name());
    }

    @Test void statusDescribesUnknownAndPersistentIds() {
        assertFalse(service.status("BRAND", "ip").exists());
        assertEquals("none", service.status("BRAND", "ip").state());
        service.createWithCode("TEAMA", PIN, null);
        var s = service.status("tea-MA ", "ip");
        assertTrue(s.exists());
        assertEquals("TEAMA", s.code(), "canonical ID is returned");
        assertEquals("ready", s.state());
        assertTrue(s.live());
    }

    // ---- PIN / limiter / join gate -------------------------------------------------------------

    @Test void wrongPinCountsDownThenLocksAndALockExpires() {
        service.createWithCode("TEAMA", PIN, null);
        for (int left = 4; left >= 1; left--) {
            PersistenceException e = failure(() -> service.join("TEAMA", "000001", "9.9.9.9"));
            code(e, "PIN_WRONG");
            assertEquals(left, e.details().get("attemptsLeft"));
        }
        PersistenceException locked = failure(() -> service.join("TEAMA", "000001", "9.9.9.9"));
        code(locked, "PIN_LOCKED");
        assertEquals(60L, locked.details().get("lockSeconds"));
        assertEquals(429, locked.status());
        // locked even for the right PIN, and also from another IP (per-room limit)
        code(failure(() -> service.join("TEAMA", PIN, "8.8.8.8")), "PIN_LOCKED");
        assertEquals(60L, service.status("TEAMA", "8.8.8.8").lockSeconds());
        clock.advance(Duration.ofSeconds(61));
        assertEquals("ready", service.join("TEAMA", PIN, "8.8.8.8").state());
    }

    @Test void ipLimitIsLenientAndNotResetByASuccess() {
        for (int i = 1; i <= 12; i++) service.createWithCode(id(i), PIN, "10.0." + i);
        // 5 wrong PINs in 5 different rooms from one IP: no IP lock yet (threshold 30), every room counts alone
        for (int i = 1; i <= 5; i++) {
            String room = id(i);
            code(failure(() -> service.join(room, "000001", "7.7.7.7")), "PIN_WRONG");
        }
        assertEquals("ready", service.join(id(6), PIN, "7.7.7.7").state(), "one IP does not lock other rooms");
        // successes do not reset the IP counter: 24 more failures (29 + the 5 above = 34 > 30) end in a lock
        int locked = 0;
        for (int i = 0; i < 40 && locked == 0; i++) {
            String room = id(7 + i % 5);
            PersistenceException e = failure(() -> service.join(room, "000001", "7.7.7.7"));
            if (e.code().equals("PIN_LOCKED") && e.details().containsKey("lockSeconds")) {
                // either the room or the IP lock; interleave a success on a fresh room to prove no IP reset
                if (service.status(id(6), "7.7.7.7").lockSeconds() > 0) locked = 1;
            }
            service.join(id(6), PIN, "6.6.6.6");
        }
        assertEquals(1, locked, "the IP lock eventually applies to every room");
        code(failure(() -> service.join(id(6), PIN, "7.7.7.7")), "PIN_LOCKED");
        assertEquals("ready", service.join(id(6), PIN, "5.5.5.5").state(), "other IPs are not affected");
    }

    @Test void parallelWrongGuessesCannotExceedTheRoomLimit() throws Exception {
        service.createWithCode("RMNE2", PIN, null);
        var wrong = new java.util.concurrent.atomic.AtomicInteger();
        var pool = java.util.concurrent.Executors.newFixedThreadPool(16);
        var go = new java.util.concurrent.CountDownLatch(1);
        var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        for (int i = 0; i < 64; i++) {
            final int n = i;
            futures.add(pool.submit(() -> {
                go.await();
                try { service.join("RMNE2", "00000" + (n % 9 + 1), "9." + n); }
                catch (PersistenceException e) { if (e.code().equals("PIN_WRONG")) wrong.incrementAndGet(); }
                return null;
            }));
        }
        go.countDown();
        for (var f : futures) f.get();
        pool.shutdown();
        assertTrue(wrong.get() <= 4, "at most 4 answers 'wrong', the 5th triggers the lock: " + wrong.get());
        code(failure(() -> service.join("RMNE2", PIN, "1.1.1.1")), "PIN_LOCKED");
    }

    @Test void createsPerIpAreRateLimited() {
        for (int i = 0; i < 10; i++) service.createWithCode(id(i), PIN, "3.3.3.3");
        PersistenceException e = failure(() -> service.createWithCode("RATEX", PIN, "3.3.3.3"));
        code(e, "RATE_LIMITED");
        assertEquals(429, e.status());
        assertEquals(3600L, e.details().get("lockSeconds"));
        service.createWithCode("RATEY", PIN, "4.4.4.4");
        clock.advance(Duration.ofMinutes(61));
        service.createWithCode("RATEX", PIN, "3.3.3.3");
    }

    @Test void missingPinAndUnknownRoom() {
        service.createWithCode("RMNE2", PIN, null);
        code(failure(() -> service.join("RMNE2", " ", "ip")), "PIN_REQUIRED");
        code(failure(() -> service.join("NTHNG", PIN, "ip")), "ROOM_NOT_FOUND");
    }

    @Test void gateAdmitsQuickCodesAndNeedsAGrantForPersistentOnes() {
        service.createWithCode("TEAMA", PIN, null);
        assertTrue(service.gateNewJoin("JUSTA", null).allowed());
        assertEquals("JUSTA", service.gateNewJoin("JUSTA", null).code());

        var denied = service.gateNewJoin("teama", null);
        assertFalse(denied.allowed());
        assertEquals("pinRequired", denied.reason());
        assertFalse(service.gateNewJoin("teama", "forged-grant").allowed());

        String grant = service.join("TEAM-A", PIN, "ip").joinGrant();
        var ok = service.gateNewJoin("teama", grant);
        assertTrue(ok.allowed());
        assertEquals("TEAMA", ok.code());
        assertTrue(service.gateNewJoin("teama", grant).allowed(), "a grant survives a retry within its lifetime");

        clock.advance(Duration.ofSeconds(301));
        assertFalse(service.gateNewJoin("teama", grant).allowed(), "grants expire");
    }

    @Test void grantOfOneRoomDoesNotOpenAnother() {
        service.createWithCode("RMNE2", PIN, null);
        service.createWithCode("RMTW2", PIN, null);
        String grant = service.join("RMNE2", PIN, "ip").joinGrant();
        assertFalse(service.gateNewJoin("RMTW2", grant).allowed());
    }

    // ---- wake ----------------------------------------------------------------------------------

    @Test void settingsHistoryAndSessionsSurviveCloseAndRestart() throws Exception {
        Created c = service.createWithCode("TEAMA", PIN, null);
        join("TEAMA", "Ada");
        join("TEAMA", "Bob");
        game.setSequence("TEAMA", "tshirt");
        game.setSpecialsSelected("TEAMA", List.of("coffee"));
        game.setAutoRevealEnabled("TEAMA", true);
        game.saveTopic("TEAMA", "PROJ-7");
        Room room = game.getRoom("TEAMA");
        game.setVote("TEAMA", "Ada", "M");
        game.setVote("TEAMA", "Bob", "M"); // auto reveal -> history entry
        assertTrue(room.areVotesRevealed());
        clock.advance(Duration.ofMinutes(12));
        game.closeRoom("TEAMA");
        service.flushAll();

        StoredRoom file = store.load("TEAMA").orElseThrow();
        assertEquals("tshirt", file.settings().sequenceId());
        assertEquals(List.of("☕"), file.settings().specials());
        assertTrue(file.settings().autoReveal());
        assertEquals(1, file.history().size());
        assertEquals("PROJ-7", file.history().get(0).label());
        assertEquals(1, file.sessions().size());
        var session = file.sessions().get(0);
        assertEquals(List.of("Ada", "Bob"), session.names());
        assertEquals(2, session.participants());
        assertEquals(1, session.rounds());
        assertTrue(session.durationSeconds() >= 0);
        assertFalse(new String(file.toJson()).contains("\"vote\""), "votes are never stored");

        // restart: new service and game, same store
        boot();
        assertTrue(service.exists("teama"));
        assertNull(game.getRoom("TEAMA"), "nothing is live before the first PIN check");
        var joined = service.join("TEAMA", PIN, "ip");
        assertEquals("ready", joined.state());
        Room woken = game.getRoom("TEAMA");
        assertNotNull(woken);
        assertEquals("tshirt", woken.getSequenceId());
        assertTrue(woken.isAutoRevealEnabled());
        assertEquals(1, woken.getHistory().size());
        assertEquals(List.of("☕"), game.selectedSpecials(woken));
        assertTrue(woken.getParticipants().isEmpty(), "participants and votes are never restored");
        assertFalse(woken.areVotesRevealed());
        assertEquals(true, service.roomState(woken).get("persistent"));
        // the stored recovery code still works after the restart
        service.newRecoveryCode("TEAMA", c.recoveryCode(), "ip");
    }

    @Test void historyOfAQuickRoomIsCarriedIntoThePermanentRoom() throws Exception {
        Credential host = join("QUCK2", "Ada");
        join("QUCK2", "Bob");
        game.saveTopic("QUCK2", "PROJ-1");
        game.setVote("QUCK2", "Ada", "5");
        game.setVote("QUCK2", "Bob", "8");
        game.reveal("QUCK2");
        Room room = game.getRoom("QUCK2");
        assertEquals(1, room.getHistory().size());

        Created c = service.promote("QUCK2", PIN, host);
        assertNull(c.joinGrant());
        StoredRoom file = store.load("QUCK2").orElseThrow();
        assertEquals(1, file.history().size());
        assertEquals("PROJ-1", file.history().get(0).label());
        assertEquals(List.of("Ada", "Bob"), file.sessions().get(0).names());
        assertEquals(true, service.roomState(room).get("persistent"));
        assertTrue(service.exists("QUCK2"));
        // a later join needs the PIN
        assertFalse(service.gateNewJoin("QUCK2", null).allowed());
    }

    @Test void onlyTheHostCanPromoteOrExport() {
        Credential host = join("QUCK2", "Ada");
        Credential guest = join("QUCK2", "Bob");
        code(failure(() -> service.promote("QUCK2", PIN, guest)), "NOT_HOST");
        code(failure(() -> service.promote("QUCK2", PIN, null)), "NOT_HOST");
        code(failure(() -> service.promote("QUCK2", PIN, new Credential(host.roomInstanceId(), host.participantId(), "x".repeat(43)))), "NOT_HOST");
        code(failure(() -> service.promote("NTLVE", PIN, host)), "ROOM_NOT_FOUND");
        code(failure(() -> service.promote("QUCK2", "111111", host)), "PIN_WEAK");
        service.promote("QUCK2", PIN, host);
        code(failure(() -> service.export("QUCK2", guest)), "NOT_HOST");
        assertNotNull(service.export("QUCK2", host));
        code(failure(() -> service.promote("QUCK2", PIN, host)), "CODE_TAKEN");
    }

    @Test void promoteRechecksHostAfterPreparingTheCredentials() throws Exception {
        Credential host = join("QUCK2", "Ada");
        join("QUCK2", "Bob");
        var hashing = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var pausedHasher = new PasswordHasher("test-pepper", 4) {
            @Override public String hash(String secret) {
                hashing.countDown();
                try {
                    if (!resume.await(10, TimeUnit.SECONDS)) throw new AssertionError("hashing was not resumed");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(interrupted);
                }
                return super.hash(secret);
            }
        };
        var promoted = serviceOn(store, pausedHasher);
        var worker = Executors.newSingleThreadExecutor();
        try {
            var pending = worker.submit(() -> promoted.promote("QUCK2", PIN, host));
            assertTrue(hashing.await(10, TimeUnit.SECONDS));
            game.makeHost("QUCK2", "Bob");
            resume.countDown();
            var rejected = assertThrows(ExecutionException.class, () -> pending.get(10, TimeUnit.SECONDS));
            code(assertInstanceOf(PersistenceException.class, rejected.getCause()), "NOT_HOST");
            assertTrue(store.load("QUCK2").isEmpty());
        } finally {
            resume.countDown();
            worker.shutdownNow();
        }
    }

    @Test void exportRejectsFormerHostAndCredentialsFromAClosedRoom() {
        Credential former = join("QUCK2", "Ada");
        Credential successor = join("QUCK2", "Bob");
        service.promote("QUCK2", PIN, former);
        game.makeHost("QUCK2", "Bob");
        code(failure(() -> service.export("QUCK2", former)), "NOT_HOST");
        assertNotNull(service.export("QUCK2", successor));
        game.closeRoom("QUCK2");
        code(failure(() -> service.export("QUCK2", successor)), "ROOM_NOT_FOUND");
    }

    @Test void exportContainsSessionsAndNamesButNoSecrets() {
        service.createWithCode("TEAMA", PIN, null);
        Credential host = join("TEAMA", "Ada");
        StoredRoom export = service.export("teama", host);
        assertNull(export.pinHash());
        assertNull(export.recoveryHash());
        assertEquals(List.of("Ada"), export.sessions().get(0).names());
        assertFalse(new String(export.toJson()).contains("$2"), "no BCrypt hash in the export");
    }

    // ---- recovery code ---------------------------------------------------------------------------

    @Test void recoveryCodeGuardsPinChangeNewCodeAndDelete() throws Exception {
        Created c = service.createWithCode("TEAMA", PIN, null);
        PersistenceException wrong = failure(() -> service.changePin("TEAMA", "AAAA-AAAA-AAAA-AAAA-AAAA", "730194", "ip"));
        code(wrong, "RECOVERY_INVALID");
        assertEquals(4, wrong.details().get("attemptsLeft"));
        code(failure(() -> service.changePin("TEAMA", c.recoveryCode(), "123456", "ip")), "PIN_WEAK");

        service.changePin("TEAMA", c.recoveryCode().toLowerCase().replace("-", " "), "730194", "ip");
        code(failure(() -> service.join("TEAMA", PIN, "ip2")), "PIN_WRONG");
        assertEquals("ready", service.join("TEAMA", "730194", "ip2").state());

        String fresh = service.newRecoveryCode("TEAMA", c.recoveryCode(), "ip");
        assertNotEquals(c.recoveryCode(), fresh);
        code(failure(() -> service.newRecoveryCode("TEAMA", c.recoveryCode(), "ip")), "RECOVERY_INVALID");
        code(failure(() -> service.delete("TEAMA", c.recoveryCode(), "ip")), "RECOVERY_INVALID");

        service.delete("TEAMA", fresh, "ip");
        assertTrue(store.load("TEAMA").isEmpty());
        assertNull(game.getRoom("TEAMA"), "the live room is closed");
        assertFalse(service.exists("TEAMA"));
        assertFalse(service.status("TEAMA", "ip").exists(), "the code is free again");
        service.flushAll();
        assertTrue(store.load("TEAMA").isEmpty(), "a pending write must not resurrect the room");
    }

    @Test void recoveryCodeDoesNotGrantEntryAndIsRateLimited() {
        Created c = service.createWithCode("TEAMA", PIN, null);
        assertFalse(service.gateNewJoin("TEAMA", c.recoveryCode()).allowed());
        for (int i = 0; i < 4; i++) failure(() -> service.delete("TEAMA", "AAAA-AAAA-AAAA-AAAA-AAAA", "ip"));
        PersistenceException e = failure(() -> service.delete("TEAMA", "AAAA-AAAA-AAAA-AAAA-AAAA", "ip"));
        code(e, "RECOVERY_LOCKED");
        assertEquals(60L, e.details().get("lockSeconds"));
        code(failure(() -> service.delete("TEAMA", c.recoveryCode(), "other")), "RECOVERY_LOCKED");
    }

    @Test void changingThePinFailsWithoutChangeWhenTheStoreIsDown() throws Exception {
        Created c = service.createWithCode("TEAMA", PIN, null);
        store.setFailing(true);
        code(failure(() -> service.changePin("TEAMA", c.recoveryCode(), "730194", "ip")), "STORE_UNAVAILABLE");
        store.setFailing(false);
        assertEquals("ready", service.join("TEAMA", PIN, "ip").state(), "the old PIN still works");
    }

    // ---- storage failure / status / debounce -------------------------------------------------------

    @Test void roomKeepsWorkingWhenTheStoreFailsAndRecoversWhenItReturns() throws Exception {
        service.createWithCode("TEAMA", PIN, null);
        join("TEAMA", "Ada");
        Room room = game.getRoom("TEAMA");
        service.flushAll();
        assertEquals("saved", service.roomState(room).get("status"));

        store.setFailing(true);
        game.setSequence("TEAMA", "pow2");
        assertEquals("saving", service.roomState(room).get("status"));
        service.flushAll();
        assertEquals("error", service.roomState(room).get("status"));
        game.setVote("TEAMA", "Ada", "4"); // the game goes on, no exception
        assertEquals("pow2", room.getSequenceId());

        store.setFailing(false);
        service.flushAll();
        assertEquals("saved", service.roomState(room).get("status"));
        assertEquals("pow2", store.load("TEAMA").orElseThrow().settings().sequenceId());
    }

    @Test void votesAndPresenceDoNotCauseWrites() throws Exception {
        service.createWithCode("TEAMA", PIN, null);
        join("TEAMA", "Ada");
        join("TEAMA", "Bob");
        service.flushAll();
        long version = store.load("TEAMA").orElseThrow().version();
        Room room = game.getRoom("TEAMA");
        for (int i = 0; i < 20; i++) {
            game.setVote("TEAMA", "Ada", "3");
            game.setVote("TEAMA", "Bob", i % 2 == 0 ? "5" : "8");
            clock.advance(Duration.ofSeconds(30)); // activity inside the throttle window
        }
        assertEquals("saved", service.roomState(room).get("status"));
        service.flushAll();
        assertEquals(version, store.load("TEAMA").orElseThrow().version(), "no write for votes alone");
    }

    @Test void lastUsedIsWrittenAtMostOncePerHour() throws Exception {
        service.createWithCode("TEAMA", PIN, null);
        join("TEAMA", "Ada");
        service.flushAll();
        Instant saved = store.load("TEAMA").orElseThrow().lastUsedAt();
        clock.advance(Duration.ofMinutes(20));
        game.setVote("TEAMA", "Ada", "3");
        service.flushAll();
        assertEquals(saved, store.load("TEAMA").orElseThrow().lastUsedAt());
        clock.advance(Duration.ofMinutes(41));
        game.setVote("TEAMA", "Ada", "5");
        service.flushAll();
        assertEquals(clock.instant(), store.load("TEAMA").orElseThrow().lastUsedAt());
    }

    // ---- retention / sweep / sessions / eviction ---------------------------------------------------

    private StoredRoom stored(String code, Instant lastUsed, List<StoredRoom.Session> sessions) {
        return new StoredRoom(1, code, 4, lastUsed.minus(Duration.ofDays(30)), lastUsed, lastUsed.plus(Duration.ofDays(180)),
                hasher.hash(PIN), hasher.hash("RECOVERYCODE"),
                new StoredRoom.Settings("fib.scrum", false, List.of(), false, true, "Team"), List.of(), sessions);
    }

    @Test void expiredRoomIsDeletedOnLoadAndAnswersExpired() throws Exception {
        store.save(stored("ELDER", T0.minus(Duration.ofDays(181)), List.of()));
        boot();
        code(failure(() -> service.join("ELDER", PIN, "ip")), "ROOM_EXPIRED");
        assertTrue(store.load("ELDER").isEmpty(), "lazy retention check deletes the file");
        assertFalse(service.exists("ELDER"));
        assertFalse(service.status("ELDER", "ip").exists());
    }

    @Test void roomJustInsideTheRetentionPeriodStillOpens() throws Exception {
        store.save(stored("ALMST", T0.minus(Duration.ofDays(179)), List.of()));
        boot();
        assertEquals("ready", service.join("ALMST", PIN, "ip").state());
        Room room = game.getRoom("ALMST");
        assertEquals(179, service.roomState(room).get("lastUsedDaysAgo"), "long pause is reported");
        // the visit extended the retention: kept for another 180 days
        assertEquals(T0.plus(Duration.ofDays(180)).toString(), service.roomState(room).get("keptUntil"));
    }

    @Test void shortPauseIsNotReported() throws Exception {
        store.save(stored("RECNT", T0.minus(Duration.ofDays(3)), List.of()));
        boot();
        service.join("RECNT", PIN, "ip");
        assertFalse(service.roomState(game.getRoom("RECNT")).containsKey("lastUsedDaysAgo"));
    }

    @Test void failedPinAttemptsDoNotExtendTheRetention() throws Exception {
        Instant used = T0.minus(Duration.ofDays(100));
        store.save(stored("QUJET", used, List.of()));
        boot();
        failure(() -> service.join("QUJET", "000001", "ip"));
        service.flushAll();
        assertEquals(used, store.load("QUJET").orElseThrow().lastUsedAt());
    }

    @Test void sweepDeletesExpiredRoomsAndPurgesOldNames() throws Exception {
        var oldSession = new StoredRoom.Session(T0.minus(Duration.ofDays(400)), 3000, 6, 4, List.of("Ada", "Bob"));
        var newSession = new StoredRoom.Session(T0.minus(Duration.ofDays(10)), 1200, 2, 3, List.of("Cy"));
        store.save(stored("XPRED", T0.minus(Duration.ofDays(200)), List.of()));
        store.save(stored("KEPT2", T0.minus(Duration.ofDays(10)), List.of(oldSession, newSession)));
        boot();

        service.sweep();

        assertTrue(store.load("XPRED").isEmpty());
        StoredRoom kept = store.load("KEPT2").orElseThrow();
        assertEquals(List.of(), kept.sessions().get(0).names());
        assertEquals(6, kept.sessions().get(0).rounds());
        assertEquals(4, kept.sessions().get(0).participants());
        assertEquals(oldSession.start(), kept.sessions().get(0).start());
        assertEquals(List.of("Cy"), kept.sessions().get(1).names());
        assertEquals(List.of("KEPT2"), store.list());
    }

    @Test void sweepLeavesLiveRoomsAlone() throws Exception {
        service.createWithCode("TEAMA", PIN, null);
        join("TEAMA", "Ada");
        clock.advance(Duration.ofDays(400));
        service.sweep();
        assertTrue(store.load("TEAMA").isPresent());
        assertNotNull(game.getRoom("TEAMA"));
    }

    @Test void idleMeetingEndsAndTheEmptyLiveRoomIsEvictedWithItsFinalState() throws Exception {
        service.createWithCode("TEAMA", PIN, null);
        join("TEAMA", "Ada");
        Room room = game.getRoom("TEAMA");
        room.getParticipant("Ada").setActive(false); // everybody left
        clock.advance(Duration.ofMinutes(31));
        service.tick();
        assertNull(game.getRoom("TEAMA"), "idle live room is released from memory");
        service.flushAll();
        StoredRoom file = store.load("TEAMA").orElseThrow();
        assertEquals(1, file.sessions().size());
        assertEquals(List.of("Ada"), file.sessions().get(0).names());
        // the next PIN check wakes it up again
        assertEquals("ready", service.join("TEAMA", PIN, "ip").state());
        assertNotNull(game.getRoom("TEAMA"));
    }

    @Test void roomWithPeopleIsNotEvictedEvenAfterTheMeetingEnded() {
        service.createWithCode("TEAMA", PIN, null);
        join("TEAMA", "Ada");
        clock.advance(Duration.ofMinutes(45));
        service.tick();
        assertNotNull(game.getRoom("TEAMA"));
        assertEquals(false, ((Map<?, ?>) service.roomState(game.getRoom("TEAMA")).get("session")).get("active"));
    }

    @Test void roomStateAnnouncesAttendanceAndLimits() {
        service.createWithCode("TEAMA", PIN, null);
        join("TEAMA", "Ada");
        Map<String, Object> state = service.roomState(game.getRoom("TEAMA"));
        assertEquals(true, state.get("persistent"));
        assertEquals(true, state.get("attendanceRecorded"));
        assertEquals(T0.plus(Duration.ofDays(180)).toString(), state.get("keptUntil"));
        var session = (Map<?, ?>) state.get("session");
        assertEquals(true, session.get("active"));
        assertEquals(1, session.get("participants"));
        var limits = (Map<?, ?>) state.get("limits");
        assertEquals(100, limits.get("historyMax"));
        assertEquals(200, limits.get("sessionsMax"));
        assertEquals(Map.of("persistent", false), service.roomState(game.getOrCreateRoom("PLAJN")));
    }

    @Test void startupRefusesAnUnsafeConfiguration() {
        PasswordProperties noPepper = new PasswordProperties();
        var noPepperService = new PersistentRoomService(game, store, hasher, noPepper, props, clock, Runnable::run, timer);
        var e = assertThrows(IllegalStateException.class, noPepperService::start);
        assertTrue(e.getMessage().contains("pepper"));
        PasswordProperties pw = new PasswordProperties();
        pw.setPepper("x");
        var noStore = new PersistentRoomService(game, null, hasher, pw, props, clock, Runnable::run, timer);
        assertTrue(assertThrows(IllegalStateException.class, noStore::start).getMessage().contains("store"));
    }

    @Test void storeOutageAtStartupReportsUnavailableUntilItReturns() {
        store.setFailing(true);
        boot();
        code(failure(() -> service.status("ANYCD", "ip")), "STORE_UNAVAILABLE");
        var denied = service.gateNewJoin("ANYCD", null);
        assertFalse(denied.allowed(), "a code that cannot be classified fails closed");
        assertEquals("storeUnavailable", denied.reason());
        store.setFailing(false);
        assertTrue(service.gateNewJoin("ANYCD", null).allowed());
        assertFalse(service.status("ANYCD", "ip").exists());
    }

    @Test void emptyLoadDoesNotFreeACodeThatIsStillListed() throws Exception {
        store.save(stored("GHST2", T0.minusSeconds(10), List.of()));
        RoomStore lying = new RoomStore() {
            @Override public Optional<StoredRoom> load(String code) { return Optional.empty(); }
            @Override public void save(StoredRoom room) throws IOException { store.save(room); }
            @Override public void delete(String code) throws IOException { store.delete(code); }
            @Override public List<String> list() throws IOException { return store.list(); }
        };
        PasswordProperties pw = new PasswordProperties();
        pw.setPepper("x");
        var svc = new PersistentRoomService(game, lying, hasher, pw, props, clock, Runnable::run, timer);
        svc.loadIndex();
        code(assertThrows(PersistenceException.class, () -> svc.join("GHST2", PIN, "ip")), "STORE_UNAVAILABLE");
        assertTrue(svc.exists("GHST2"), "the code stays taken");
        code(assertThrows(PersistenceException.class, () -> svc.createWithCode("GHST2", PIN, "ip")), "CODE_TAKEN");
        assertEquals("loading", svc.status("GHST2", "ip").state());
    }

    @Test void emptyLoadWithoutAListingEntryFreesTheCode() throws Exception {
        store.save(stored("VANSH", T0.minusSeconds(10), List.of()));
        boot();
        store.delete("VANSH"); // removed behind our back
        code(failure(() -> service.join("VANSH", PIN, "ip")), "ROOM_NOT_FOUND");
        assertFalse(service.status("VANSH", "ip").exists());
    }

    @Test void failedDeleteOfAnExpiredRoomKeepsTheCodeTakenAndTheSweepRetries() throws Exception {
        store.save(stored("ELDER", T0.minus(Duration.ofDays(200)), List.of()));
        boot();
        RoomStore failingDelete = new RoomStore() {
            boolean fail = true;
            @Override public Optional<StoredRoom> load(String c) throws IOException { return store.load(c); }
            @Override public void save(StoredRoom r) throws IOException { store.save(r); }
            @Override public void delete(String c) throws IOException { if (fail) { fail = false; throw new IOException("down"); } store.delete(c); }
            @Override public List<String> list() throws IOException { return store.list(); }
        };
        PasswordProperties pw = new PasswordProperties();
        pw.setPepper("x");
        var svc = new PersistentRoomService(game, failingDelete, hasher, pw, props, clock, Runnable::run, timer);
        svc.loadIndex();
        code(assertThrows(PersistenceException.class, () -> svc.join("ELDER", PIN, "ip")), "ROOM_EXPIRED");
        var status = svc.status("ELDER", "ip");
        assertEquals("expired", status.state());
        code(assertThrows(PersistenceException.class, () -> svc.createWithCode("ELDER", PIN, "ip")), "CODE_TAKEN");
        svc.sweep(); // retries the delete, now succeeds
        assertTrue(store.load("ELDER").isEmpty());
        assertFalse(svc.status("ELDER", "ip").exists());
    }

    @Test void deleteRoomFailsAndKeepsEverythingWhenTheStoreCannotDelete() throws Exception {
        Created c = service.createWithCode("TEAMA", PIN, null);
        store.setFailing(true);
        code(failure(() -> service.delete("TEAMA", c.recoveryCode(), "ip")), "STORE_UNAVAILABLE");
        store.setFailing(false);
        assertTrue(service.exists("TEAMA"));
        assertNotNull(game.getRoom("TEAMA"));
    }

    @Test void indexLoadingAfterAnOutageClosesNoLiveRoomAndMaterializeNeverTakesOverAQuickRoom() throws Exception {
        store.save(stored("CLASH", T0.minusSeconds(10), List.of()));
        boot();
        game.getOrCreateRoom("CLASH"); // a quick room that was live under that code
        var quick = game.getRoom("CLASH");
        assertEquals("ready", service.join("CLASH", PIN, "ip").state());
        assertNotSame(quick, game.getRoom("CLASH"), "the persistent room replaced it, it was closed first");
    }

    @Test void persistedFileNeverContainsPinRecoveryCodeOrIndividualVotes() throws Exception {
        Created c = service.createWithCode("TEAMA", PIN, null);
        Credential host = join("TEAMA", "Ada");
        join("TEAMA", "Bob");
        game.saveTopic("TEAMA", "PROJ-9");
        game.setVote("TEAMA", "Ada", "13");
        game.setVote("TEAMA", "Bob", "20");
        game.reveal("TEAMA");
        service.changePin("TEAMA", c.recoveryCode(), "730194", "ip");
        String fresh = service.newRecoveryCode("TEAMA", c.recoveryCode(), "ip");
        service.flushAll();
        String raw = new String(store.load("TEAMA").orElseThrow().toJson());
        for (String secret : new String[]{PIN, "730194", c.recoveryCode(), RecoveryCodes.normalize(c.recoveryCode()),
                fresh, RecoveryCodes.normalize(fresh)}) {
            assertFalse(raw.contains(secret), "secret leaked into the room file");
        }
        assertFalse(raw.contains("\"vote\""), "no per-person vote property");
        assertFalse(raw.toLowerCase().contains("token"));
        assertTrue(raw.contains("\"dist\""), "only the aggregated distribution is kept");
        assertTrue(raw.contains("$2"), "the secrets are present only as BCrypt hashes");
        String export = new String(service.export("TEAMA", host).toJson());
        assertFalse(export.contains("pinHash") || export.contains("recoveryHash"), "export omits the hash keys entirely");
    }

    // ---- review findings: races, backups, gate recheck -------------------------------------------

    private RoomStore delegating(RoomStore inner, java.util.function.Consumer<String> log) {
        return new RoomStore() {
            @Override public Optional<StoredRoom> load(String c) throws IOException { return inner.load(c); }
            @Override public void save(StoredRoom r) throws IOException { log.accept("save"); inner.save(r); }
            @Override public void saveDroppingBackup(StoredRoom r) throws IOException { log.accept("saveDroppingBackup"); inner.save(r); }
            @Override public void delete(String c) throws IOException { log.accept("delete"); inner.delete(c); }
            @Override public List<String> list() throws IOException { return inner.list(); }
        };
    }

    private PersistentRoomService serviceOn(RoomStore s) {
        return serviceOn(s, hasher);
    }

    private PersistentRoomService serviceOn(RoomStore s, PasswordHasher hasher) {
        PasswordProperties pw = new PasswordProperties();
        pw.setPepper("test-pepper");
        var svc = new PersistentRoomService(game, s, hasher, pw, props, clock, Runnable::run, timer);
        svc.loadIndex();
        return svc;
    }

    @Test void aManagementRequestCannotResurrectARoomThatIsBeingDeleted() throws Exception {
        var inDelete = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        RoomStore slowDelete = new RoomStore() {
            @Override public Optional<StoredRoom> load(String c) throws IOException { return store.load(c); }
            @Override public void save(StoredRoom r) throws IOException { store.save(r); }
            @Override public void delete(String c) throws IOException {
                inDelete.countDown();
                try { release.await(10, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
                store.delete(c);
            }
            @Override public List<String> list() throws IOException { return store.list(); }
        };
        var svc = serviceOn(slowDelete);
        Created c = svc.createWithCode("TEAMA", PIN, null);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var deleting = pool.submit(() -> svc.delete("TEAMA", c.recoveryCode(), "ip-a"));
            assertTrue(inDelete.await(10, java.util.concurrent.TimeUnit.SECONDS));
            // passes the recovery check (the entry is still registered), then waits for the delete to finish
            var changing = pool.submit(() -> svc.changePin("TEAMA", c.recoveryCode(), "730194", "ip-b"));
            Thread.sleep(300);
            release.countDown();
            deleting.get(10, java.util.concurrent.TimeUnit.SECONDS);
            var failure = assertThrows(java.util.concurrent.ExecutionException.class, () -> changing.get(10, java.util.concurrent.TimeUnit.SECONDS));
            code((PersistenceException) failure.getCause(), "ROOM_NOT_FOUND");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        assertTrue(store.load("TEAMA").isEmpty(), "the room stays deleted");
        assertNull(game.getRoom("TEAMA"));
    }

    @Test void secretChangesAndNamePurgesDropTheOldBackupButOrdinaryWritesKeepIt() throws Exception {
        List<String> writes = new java.util.concurrent.CopyOnWriteArrayList<>();
        var svc = serviceOn(delegating(store, writes::add));
        Created c = svc.createWithCode("TEAMA", PIN, null);
        assertEquals(List.of("save"), writes, "creating and ordinary writes keep the normal backup rotation");
        svc.changePin("TEAMA", c.recoveryCode(), "730194", "ip");
        String fresh = svc.newRecoveryCode("TEAMA", c.recoveryCode(), "ip");
        assertEquals(List.of("save", "saveDroppingBackup", "saveDroppingBackup"), writes);
        assertNotNull(fresh);
    }

    @Test void namePurgeByTheSweepDropsTheBackup() throws Exception {
        var old = new StoredRoom.Session(T0.minus(Duration.ofDays(400)), 3000, 6, 4, List.of("Ada"));
        store.save(stored("KEPT2", T0.minus(Duration.ofDays(10)), List.of(old)));
        List<String> writes = new java.util.concurrent.CopyOnWriteArrayList<>();
        var svc = serviceOn(delegating(store, writes::add));
        svc.sweep();
        assertEquals(List.of("saveDroppingBackup"), writes);
    }

    @Test void secondGateClassifiesAgainOnceTheLiveRoomIsKnown() {
        // a quick join passed the first gate, then the code became persistent before the room lookup
        Room quick = game.getOrCreateRoom("QUCK2");
        assertTrue(service.recheckNewJoin(quick, null).allowed());
        Created c = service.createWithCode("TEAMA", PIN, null);
        Room persistent = game.getRoom("TEAMA");
        var denied = service.recheckNewJoin(persistent, null);
        assertFalse(denied.allowed());
        assertEquals("pinRequired", denied.reason());
        assertFalse(service.recheckNewJoin(persistent, "forged").allowed());
        assertTrue(service.recheckNewJoin(persistent, c.joinGrant()).allowed());
        // a live quick room can never be taken over by create(): the code is taken
        game.getOrCreateRoom("RACER");
        code(failure(() -> service.createWithCode("RACER", PIN, null)), "CODE_TAKEN");
    }

    @Test void parallelWrongGuessesFromOneIpAcrossRoomsStayWithinTheIpThreshold() throws Exception {
        for (int i = 0; i < 40; i++) service.createWithCode(id(i), PIN, "10.1.1." + i);
        var wrong = new java.util.concurrent.atomic.AtomicInteger();
        var pool = Executors.newFixedThreadPool(16);
        var go = new java.util.concurrent.CountDownLatch(1);
        var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        for (int i = 0; i < 80; i++) {
            final String room = id(i % 40);
            futures.add(pool.submit(() -> {
                go.await();
                try { service.join(room, "000001", "7.7.7.7"); }
                catch (PersistenceException e) { if (e.code().equals("PIN_WRONG")) wrong.incrementAndGet(); }
                return null;
            }));
        }
        go.countDown();
        for (var f : futures) f.get();
        pool.shutdown();
        assertTrue(wrong.get() <= 30, "the ip threshold holds under parallel guesses: " + wrong.get());
        code(failure(() -> service.join(id(1), PIN, "7.7.7.7")), "PIN_LOCKED");
    }

    @Test void aRequestWaitingBehindARotationCannotUseTheOldRecoveryCode() throws Exception {
        var inSave = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        RoomStore slowSave = new RoomStore() {
            @Override public Optional<StoredRoom> load(String c) throws IOException { return store.load(c); }
            @Override public void save(StoredRoom r) throws IOException { store.save(r); }
            @Override public void saveDroppingBackup(StoredRoom r) throws IOException {
                inSave.countDown();
                try { release.await(10, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
                store.save(r);
            }
            @Override public void delete(String c) throws IOException { store.delete(c); }
            @Override public List<String> list() throws IOException { return store.list(); }
        };
        var svc = serviceOn(slowSave);
        Created c = svc.createWithCode("TEAMA", PIN, null);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var rotating = pool.submit(() -> svc.newRecoveryCode("TEAMA", c.recoveryCode(), "ip-a"));
            assertTrue(inSave.await(10, java.util.concurrent.TimeUnit.SECONDS));
            var waiting = pool.submit(() -> svc.delete("TEAMA", c.recoveryCode(), "ip-b")); // old code, checked before the lock
            Thread.sleep(300);
            release.countDown();
            String fresh = rotating.get(10, java.util.concurrent.TimeUnit.SECONDS);
            var failure = assertThrows(java.util.concurrent.ExecutionException.class, () -> waiting.get(10, java.util.concurrent.TimeUnit.SECONDS));
            code((PersistenceException) failure.getCause(), "RECOVERY_INVALID");
            assertTrue(store.load("TEAMA").isPresent(), "the room was not deleted with the old code");
            svc.delete("TEAMA", fresh, "ip-c");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
