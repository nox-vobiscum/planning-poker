package com.example.planningpoker.persistence;

import com.example.planningpoker.config.PasswordProperties;
import com.example.planningpoker.config.PersistenceProperties;
import com.example.planningpoker.model.Participant;
import com.example.planningpoker.model.Room;
import com.example.planningpoker.persistence.StoredRoom.HistoryItem;
import com.example.planningpoker.persistence.StoredRoom.Session;
import com.example.planningpoker.persistence.StoredRoom.Settings;
import com.example.planningpoker.security.PasswordHasher;
import com.example.planningpoker.service.GameService;
import com.example.planningpoker.service.RoomIdentityRegistry.Credential;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Persistent rooms: PIN-protected rooms whose settings, round history and attendance survive between meetings.
 *
 * <p>Locking: an {@link Entry} has two locks. {@code synchronized(entry)} guards its fields and is never held
 * during I/O or while acquiring a room monitor (the order is room monitor, then entry). {@code entry.io} serializes
 * the storage I/O of one room (writes, delete, PIN/recovery changes).
 *
 * <p>Lifecycle of an entry: known in the index (code only) - loaded (file read, not yet a live room) - live (room
 * materialized after a correct PIN). A live room is evicted once its meeting ended and nobody is present.
 */
@Service
@ConditionalOnProperty(name = "features.persistentRooms.enabled", havingValue = "true")
public class PersistentRoomService implements PersistentRooms, PersistenceHook {

    private static final Logger log = LoggerFactory.getLogger(PersistentRoomService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);
    private static final int LONG_PAUSE_DAYS = 30;

    public enum SaveStatus { SAVED, SAVING, ERROR }

    /** Result of {@link #status}: what a client may learn about a code before knowing the PIN. */
    public record RoomStatus(String code, boolean exists, boolean available, String state, boolean live,
                             long lockSeconds) {}

    /** Result of creating or promoting a room: the recovery code is shown exactly once. */
    public record Created(String code, String recoveryCode, String joinGrant) {}

    /** {@code state} is "ready" (grant set) or "loading" (call again). */
    public record JoinResult(String state, String code, String joinGrant) {}

    private record Grant(String code, Instant expires) {}

    private record Capture(Settings settings, List<HistoryItem> history, List<String> present, int rounds) {}

    private static final class Entry {
        final String code;
        final ReentrantLock io = new ReentrantLock();
        final Object materializeLock = new Object();
        // --- below: guarded by synchronized(this) ---
        StoredRoom stored;                 // last file read or written
        CompletableFuture<Void> loading;
        Instant loadedAt;
        boolean expired;
        boolean deleted;
        /** The next write must not leave the previous version behind as backup (secret rotation, name purge). */
        boolean dropBackup;
        Room live;
        Instant materializedAt;
        SessionTracker tracker;
        Settings settings;                 // latest known content
        List<HistoryItem> history = List.of();
        Instant lastUsed;
        Instant lastUsedSaved;
        Object knownKey;                   // content key of the newest saved or scheduled version
        boolean dirty;
        SaveStatus status = SaveStatus.SAVED;
        ScheduledFuture<?> flushTask;
        int failures;
        Integer gapDays;                   // days of pause before the current/last use

        Entry(String code) { this.code = code; }
    }

    private final GameService gameService;
    private final RoomStore store;
    private final PasswordHasher hasher;
    private final PersistenceProperties props;
    private final PasswordProperties passwordProps; // null in unit tests
    private final Clock clock;
    private final Executor io;
    private final ScheduledExecutorService scheduler;
    private final AttemptLimiter roomLimiter;   // strict: guards one room's PIN / recovery code
    private final AttemptLimiter ipLimiter;     // lenient: one IP must not lock the whole service
    private final Map<String, java.util.ArrayDeque<Instant>> creations = new ConcurrentHashMap<>();
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final Map<String, Grant> grants = new ConcurrentHashMap<>();
    private final Object createLock = new Object();
    private volatile boolean indexReady;

    @Autowired
    public PersistentRoomService(GameService gameService, ObjectProvider<RoomStore> stores, PasswordHasher hasher,
                                 PasswordProperties passwordProps, PersistenceProperties props, Clock clock) {
        this(gameService, stores.getIfAvailable(), hasher, passwordProps, props, clock,
                Executors.newFixedThreadPool(4, daemon("room-store-io")),
                Executors.newSingleThreadScheduledExecutor(daemon("room-store-timer")));
    }

    PersistentRoomService(GameService gameService, RoomStore store, PasswordHasher hasher,
                          PasswordProperties passwordProps, PersistenceProperties props, Clock clock,
                          Executor io, ScheduledExecutorService scheduler) {
        this.gameService = gameService;
        this.store = store;
        this.hasher = hasher;
        this.passwordProps = passwordProps;
        this.props = props;
        this.clock = clock;
        this.io = io;
        this.scheduler = scheduler;
        this.roomLimiter = new AttemptLimiter(clock);
        this.ipLimiter = new AttemptLimiter(clock, props.getIpFailureThreshold(), Duration.ofMinutes(1),
                Duration.ofHours(1), Duration.ofHours(1));
    }

    private static java.util.concurrent.ThreadFactory daemon(String name) {
        return r -> { Thread t = new Thread(r, name); t.setDaemon(true); return t; };
    }

    // ========================================================================
    //  Startup / shutdown
    // ========================================================================

    /** Fails fast on an unsafe or incomplete configuration; then builds the index and schedules maintenance. */
    @PostConstruct
    void start() {
        if (store == null) {
            throw new IllegalStateException("features.persistentRooms.enabled=true needs a room store: "
                    + "set app.storage.mode to ftps or memory");
        }
        if (passwordProps == null || passwordProps.getPepper() == null || passwordProps.getPepper().isBlank()) {
            throw new IllegalStateException("features.persistentRooms.enabled=true needs a pepper: "
                    + "set app.security.password.pepper (environment ROOM_PW_PEPPER)");
        }
        scheduler.execute(this::loadIndex);
        scheduler.scheduleWithFixedDelay(this::tick, 60, 60, TimeUnit.SECONDS);
        scheduler.schedule(this::scheduledSweep, delayUntilSweepMs(), TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    void shutdown() {
        for (Entry e : List.copyOf(entries.values())) {
            Instant now = clock.instant();
            synchronized (e) {
                if (e.live == null || e.deleted || e.tracker == null) continue;
                e.tracker.end();
                e.lastUsed = now;
                e.dirty = true;
            }
            flush(e);
        }
        scheduler.shutdownNow();
    }

    private long delayUntilSweepMs() {
        LocalTime at;
        try { at = LocalTime.parse(props.getSweepTime()); } catch (RuntimeException e) { at = LocalTime.of(3, 30); }
        ZonedDateTime now = ZonedDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        ZonedDateTime next = now.with(at);
        if (!next.isAfter(now)) next = next.plusDays(1);
        return Duration.between(now, next).toMillis();
    }

    private void scheduledSweep() {
        try { sweep(); } catch (RuntimeException e) { log.warn("retention sweep failed: {}", e.toString()); }
        scheduler.schedule(this::scheduledSweep, delayUntilSweepMs(), TimeUnit.MILLISECONDS);
    }

    /** Reads the list of stored rooms. Until it succeeds, unknown codes cannot be classified. */
    boolean loadIndex() {
        try {
            for (String code : store.list()) entries.computeIfAbsent(RoomCodes.key(code), k -> new Entry(code));
            indexReady = true;
        } catch (IOException | RuntimeException e) {
            log.warn("persistent room index not loaded ({}); retrying", e.getClass().getSimpleName());
            try { scheduler.schedule(this::loadIndex, 30, TimeUnit.SECONDS); } catch (RuntimeException ignored) { }
        }
        return indexReady;
    }

    private void ensureIndex() {
        if (!indexReady && !loadIndex()) throw new PersistenceException("STORE_UNAVAILABLE", 503);
    }

    // ========================================================================
    //  PersistentRooms (code lookups for the landing flow)
    // ========================================================================

    @Override public boolean exists(String code) { return entries.containsKey(RoomCodes.key(code)); }

    @Override public Optional<String> findByNameIgnoreCase(String code) {
        Entry e = entries.get(RoomCodes.key(code));
        return e == null ? Optional.empty() : Optional.of(e.code);
    }

    // ========================================================================
    //  REST operations
    // ========================================================================

    public Map<String, Object> config() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", true);
        m.put("pinLength", 6);
        m.put("retentionDays", props.getRetentionDays());
        m.put("maxRooms", props.getMaxRooms());
        m.put("sessionIdleMinutes", props.getSessionIdleMinutes());
        m.put("historyMax", Room.HISTORY_LIMIT);
        m.put("sessionsMax", props.getMaxSessions());
        m.put("nameRetentionDays", props.getNameRetentionDays());
        m.put("grantTtlSeconds", props.getGrantTtlSeconds());
        return m;
    }

    /** What is known about a code. Also starts loading a stored room so the PIN prompt does not wait for it. */
    public RoomStatus status(String code, String ip) {
        ensureIndex();
        Entry e = entries.get(RoomCodes.key(code));
        if (e == null) {
            boolean free = RoomCodes.isValid(code) && gameService.findLiveCodeIgnoreCase(code) == null
                    && entries.size() < props.getMaxRooms();
            return new RoomStatus(code, false, free, "none", false, 0);
        }
        long lock = Math.max(roomLimiter.check(pinKey(e.code)).lockSeconds(), ipLimiter.check(ipKey(ip)).lockSeconds());
        synchronized (e) {
            if (e.expired) return new RoomStatus(e.code, false, false, "expired", false, 0); // file still being removed
            if (e.stored != null || e.live != null) return new RoomStatus(e.code, true, false, "ready", e.live != null, lock);
        }
        ensureLoaded(e);
        synchronized (e) {
            if (e.expired) return new RoomStatus(e.code, false, false, "expired", false, 0); // file still being removed
            String state = e.stored != null ? "ready" : "loading";
            return new RoomStatus(e.code, true, false, state, e.live != null, lock);
        }
    }

    /** Landing flow: creates an empty permanent room. The caller joins with the returned grant. */
    public Created create(String code, String pin, String ip) {
        return register(code, pin, null, null, ip);
    }

    /** Host flow: makes the live room permanent, keeping its settings and history. */
    public Created promote(String code, String pin, Credential credential) {
        Room room = gameService.getRoom(code == null ? "" : code.trim());
        if (room == null) throw new PersistenceException("ROOM_NOT_FOUND", 404);
        requireHost(room, credential);
        return register(room.getCode(), pin, room, credential, null);
    }

    private Created register(String code, String pin, Room existing, Credential credential, String ip) {
        ensureIndex();
        if (!RoomCodes.isValid(code)) throw new PersistenceException("CODE_INVALID", 400);
        checkNewPin(pin);
        if (existing == null) checkCreateRate(ip);
        String recovery = RecoveryCodes.generate();
        String pinHash = hasher.hash(pin);
        String recoveryHash = hasher.hash(RecoveryCodes.normalize(recovery));
        Instant now = clock.instant();
        Entry e;
        synchronized (createLock) {
            String key = RoomCodes.key(code);
            String live = gameService.findLiveCodeIgnoreCase(code);
            if (entries.containsKey(key) || (existing == null && live != null)
                    || (existing != null && live != null && !live.equals(existing.getCode()))) {
                throw new PersistenceException("CODE_TAKEN", 409);
            }
            if (entries.size() >= props.getMaxRooms()) throw new PersistenceException("ROOM_LIMIT", 409);

            Capture cap;
            if (existing == null) {
                cap = defaults(code);
            } else {
                // Capture and authorize one room state. Store I/O runs after releasing the room monitor.
                synchronized (existing) {
                    requireHost(existing, credential);
                    cap = capture(existing);
                }
            }
            SessionTracker tracker = newTracker();
            if (existing != null) tracker.activity(cap.present(), cap.rounds(), now);
            StoredRoom initial = new StoredRoom(StoredRoom.SCHEMA_VERSION, code, 1, now, now,
                    now.plus(retention()), pinHash, recoveryHash, cap.settings(), cap.history(), tracker.snapshot());
            try {
                store.save(initial);
            } catch (IOException | RuntimeException ex) {
                log.warn("persistent room not created: store unavailable ({})", ex.getClass().getSimpleName());
                throw new PersistenceException("STORE_UNAVAILABLE", 503);
            }
            e = new Entry(code);
            adopt(e, initial, tracker, now);
            if (existing != null) {
                e.live = existing;
                e.materializedAt = now;
                // Publish "persistent" under the room monitor: joins check the grant under the same monitor
                // (when the identity is issued and when it is activated), so both see one state.
                synchronized (existing) { entries.put(key, e); }
            } else {
                entries.put(key, e);
            }
        }
        if (existing != null) {
            gameService.broadcastRoomState(existing);
            return new Created(code, recovery, null);
        }
        materialize(e);
        return new Created(code, recovery, issueGrant(code));
    }

    /** PIN check. Answers "loading" while the room file is still being read; the client then calls again. */
    public JoinResult join(String code, String pin, String ip) {
        ensureIndex();
        Entry e = require(code);
        String roomKey = pinKey(e.code);
        String ipKey = ipKey(ip);
        AttemptLimiter.Status ipSt = ipLimiter.check(ipKey);
        if (ipSt.locked()) throw locked("PIN_LOCKED", ipSt);
        AttemptLimiter.Status st = roomLimiter.check(roomKey);
        if (st.locked()) throw locked("PIN_LOCKED", st);
        if (pin == null || pin.isBlank()) throw new PersistenceException("PIN_REQUIRED", 401);

        if (!await(e)) return new JoinResult("loading", e.code, null);
        StoredRoom stored = loaded(e);

        // Reserve the attempt before verifying so parallel guesses cannot all pass the check above.
        // Both attempts are reserved before the (slow) check, so parallel guesses cannot all pass one check.
        if (!ipLimiter.acquire(ipKey)) throw locked("PIN_LOCKED", ipLimiter.check(ipKey));
        if (!roomLimiter.acquire(roomKey)) {
            ipLimiter.refund(ipKey);
            throw locked("PIN_LOCKED", roomLimiter.check(roomKey));
        }
        if (!PinPolicy.isFormatValid(pin) || !hasher.matches(pin, stored.pinHash())) {
            roomLimiter.release(roomKey);
            ipLimiter.release(ipKey);
            st = roomLimiter.check(roomKey);
            if (st.locked()) throw locked("PIN_LOCKED", st);
            throw new PersistenceException("PIN_WRONG", 401, Map.of("attemptsLeft", st.attemptsLeft()));
        }
        roomLimiter.succeed(roomKey); // clears completed failures, not guesses still being checked
        ipLimiter.refund(ipKey); // only wrong guesses count against an IP
        materialize(e);
        touchUsed(e);
        return new JoinResult("ready", e.code, issueGrant(e.code));
    }

    public void changePin(String code, String recoveryCode, String newPin, String ip) {
        checkNewPin(newPin);
        Verified v = verifyRecovery(code, recoveryCode, ip);
        Entry e = v.entry();
        String newHash = hasher.hash(newPin);
        e.io.lock();
        try {
            requireUnchanged(v);
            StoredRoom next;
            synchronized (e) {
                next = rebuild(e, newHash, e.stored.recoveryHash());
            }
            if (!write(e, next, true)) throw new PersistenceException("STORE_UNAVAILABLE", 503);
        } finally {
            e.io.unlock();
        }
    }

    /** Issues a new recovery code (also the way to hand the management of a room to someone else). */
    public String newRecoveryCode(String code, String recoveryCode, String ip) {
        Verified v = verifyRecovery(code, recoveryCode, ip);
        Entry e = v.entry();
        String fresh = RecoveryCodes.generate();
        String newHash = hasher.hash(RecoveryCodes.normalize(fresh));
        e.io.lock();
        try {
            requireUnchanged(v);
            StoredRoom next;
            synchronized (e) {
                next = rebuild(e, e.stored.pinHash(), newHash);
            }
            if (!write(e, next, true)) throw new PersistenceException("STORE_UNAVAILABLE", 503);
        } finally {
            e.io.unlock();
        }
        return fresh;
    }

    public void delete(String code, String recoveryCode, String ip) {
        Verified v = verifyRecovery(code, recoveryCode, ip);
        Entry e = v.entry();
        Room live;
        e.io.lock();
        try {
            requireUnchanged(v);
            try {
                store.delete(e.code);
            } catch (IOException | RuntimeException ex) {
                log.warn("persistent room not deleted: store unavailable ({})", ex.getClass().getSimpleName());
                throw new PersistenceException("STORE_UNAVAILABLE", 503);
            }
            synchronized (e) {
                e.deleted = true;
                if (e.flushTask != null) e.flushTask.cancel(false);
                live = e.live;
                e.live = null;
            }
            entries.remove(RoomCodes.key(e.code), e);
            grants.values().removeIf(g -> g.code().equals(e.code));
        } finally {
            e.io.unlock();
        }
        if (live != null) gameService.closeRoom(live);
    }

    /** The room file for the host of the live room (no PIN/recovery hashes). Reflects the current live state. */
    public StoredRoom export(String code, Credential credential) {
        Entry e = require(code);
        Room room;
        synchronized (e) { room = e.live; }
        if (room == null) throw new PersistenceException("ROOM_NOT_FOUND", 404);
        synchronized (room) {
            requireHost(room, credential);
            Capture cap = capture(room);
            synchronized (e) {
                if (e.deleted || e.live != room || entries.get(RoomCodes.key(e.code)) != e
                        || e.stored == null || e.tracker == null) {
                    throw new PersistenceException("ROOM_NOT_FOUND", 404);
                }
                e.tracker.activity(List.of(), cap.rounds(), clock.instant()); // only closes an idle session
                return new StoredRoom(StoredRoom.SCHEMA_VERSION, e.code, e.stored.version(), e.stored.createdAt(),
                        e.lastUsed, e.lastUsed.plus(retention()), null, null, cap.settings(), cap.history(),
                        e.tracker.snapshot());
            }
        }
    }

    // ========================================================================
    //  PersistenceHook (called by the live game)
    // ========================================================================

    @Override public void onChange(Room room) { update(room, null, null, null); }

    @Override public void onJoin(Room room, String name) { update(room, name, null, null); }

    @Override public void onRename(Room room, String from, String to) { update(room, null, from, to); }

    @Override
    public void onClosed(Room room) {
        Entry e = entryOf(room);
        if (e == null) return;
        Capture cap = capture(room);
        Instant now = clock.instant();
        synchronized (e) {
            if (e.live != room) return;
            e.live = null;
            if (e.deleted) return;
            e.settings = cap.settings();
            e.history = cap.history();
            if (e.tracker != null) e.tracker.end();
            e.lastUsed = now;
            e.dirty = true;
            e.status = SaveStatus.SAVING;
            if (e.flushTask != null) e.flushTask.cancel(false);
            e.flushTask = null;
            scheduleFlush(e, 0);
        }
    }

    @Override
    public Map<String, Object> roomState(Room room) {
        Map<String, Object> m = new LinkedHashMap<>();
        Entry e = entryOf(room);
        if (e == null) {
            m.put("persistent", false);
            return m;
        }
        synchronized (e) {
            m.put("persistent", true);
            m.put("status", e.status.name().toLowerCase(java.util.Locale.ROOT));
            Instant used = e.lastUsed != null ? e.lastUsed : clock.instant();
            m.put("keptUntil", used.plus(retention()).toString());
            if (e.gapDays != null && e.gapDays >= LONG_PAUSE_DAYS) m.put("lastUsedDaysAgo", e.gapDays);
            m.put("attendanceRecorded", true);
            Map<String, Object> session = new LinkedHashMap<>();
            boolean open = e.tracker != null && e.tracker.isOpen();
            session.put("active", open);
            if (open) {
                session.put("startedAt", e.tracker.openStart().toString());
                session.put("rounds", e.tracker.currentRounds());
                session.put("participants", e.tracker.currentParticipants());
            }
            m.put("session", session);
            Map<String, Object> limits = new LinkedHashMap<>();
            limits.put("historyMax", Room.HISTORY_LIMIT);
            limits.put("sessionsMax", props.getMaxSessions());
            limits.put("nameRetentionDays", props.getNameRetentionDays());
            limits.put("retentionDays", props.getRetentionDays());
            m.put("limits", limits);
        }
        return m;
    }

    @Override
    public JoinDecision gateNewJoin(String requestedCode, String joinGrant) {
        String code = requestedCode == null ? "" : requestedCode.trim();
        Entry e = entries.get(RoomCodes.key(code));
        if (e == null && !indexReady) {
            loadIndex();
            e = entries.get(RoomCodes.key(code));
            // Fail closed: without the index a code cannot be classified (it might be a persistent room).
            if (e == null && !indexReady) return new JoinDecision(false, code, "storeUnavailable");
        }
        if (e == null) return new JoinDecision(true, code, null); // quick room
        Grant g = joinGrant == null ? null : grants.get(joinGrant);
        if (g == null || g.expires().isBefore(clock.instant()) || !g.code().equalsIgnoreCase(e.code)) {
            return new JoinDecision(false, e.code, "pinRequired");
        }
        try {
            if (!await(e)) return new JoinDecision(false, e.code, "storeUnavailable");
            materialize(e); // recreates the live room if it was evicted between PIN check and join
        } catch (PersistenceException ex) {
            return new JoinDecision(false, e.code, "storeUnavailable");
        }
        return new JoinDecision(true, e.code, null);
    }

    @Override
    public JoinDecision recheckNewJoin(Room room, String joinGrant) {
        String code = room.getCode();
        Entry e = entries.get(RoomCodes.key(code));
        if (e == null) {
            // Quick room, unless the index is unknown (then the code cannot be classified).
            return indexReady ? new JoinDecision(true, code, null) : new JoinDecision(false, code, "storeUnavailable");
        }
        Grant g = joinGrant == null ? null : grants.get(joinGrant);
        if (g == null || g.expires().isBefore(clock.instant()) || !g.code().equalsIgnoreCase(e.code)) {
            return new JoinDecision(false, e.code, "pinRequired");
        }
        synchronized (e) {
            if (e.deleted || e.live != room) return new JoinDecision(false, e.code, "pinRequired");
        }
        return new JoinDecision(true, e.code, null);
    }

    // ========================================================================
    //  Maintenance
    // ========================================================================

    /** Once a minute: end idle meetings, evict idle live rooms, drop cold caches, forget old grants/limits. */
    void tick() {
        try {
            Instant now = clock.instant();
            for (Entry e : List.copyOf(entries.values())) tickEntry(e, now);
            grants.values().removeIf(g -> g.expires().isBefore(now));
            roomLimiter.purge();
            ipLimiter.purge();
        } catch (RuntimeException ex) {
            log.warn("persistent room maintenance failed: {}", ex.toString());
        }
    }

    private void tickEntry(Entry e, Instant now) {
        Room room;
        synchronized (e) { room = e.live; }
        if (room != null) {
            Capture cap = capture(room);
            boolean evict = false;
            synchronized (e) {
                if (e.live != room || e.tracker == null) return;
                if (e.tracker.tick(now)) {
                    e.settings = cap.settings();
                    e.history = cap.history();
                    forceDirty(e);
                }
                if (e.tracker.purgeNames(now, Duration.ofDays(props.getNameRetentionDays()))) {
                    e.dropBackup = true;
                    forceDirty(e);
                }
                evict = !e.tracker.isOpen() && cap.present().isEmpty()
                        && Duration.between(e.materializedAt, now).compareTo(CACHE_TTL) > 0;
            }
            if (evict) gameService.closeRoom(room); // onClosed writes the final state
            return;
        }
        synchronized (e) {
            if (e.stored != null && !e.dirty && e.flushTask == null && e.status == SaveStatus.SAVED
                    && e.loadedAt != null && Duration.between(e.loadedAt, now).compareTo(CACHE_TTL) > 0) {
                dropCache(e);
            }
        }
    }

    /**
     * Retention sweep: deletes rooms unused for the retention time and removes old names from the session lists.
     * Live rooms are skipped (they are in use).
     */
    void sweep() {
        if (!indexReady && !loadIndex()) return;
        Instant now = clock.instant();
        for (Entry e : List.copyOf(entries.values())) {
            boolean retryDelete;
            synchronized (e) {
                if (e.live != null || e.deleted) continue;
                retryDelete = e.expired;
            }
            if (retryDelete) { deleteExpired(e); continue; }
            try {
                if (!await(e)) continue;
            } catch (PersistenceException ex) { continue; }
            e.io.lock();
            try {
                StoredRoom next = null;
                boolean drop = false;
                synchronized (e) {
                    if (e.live != null || e.deleted || e.stored == null) continue;
                    if (e.stored.expiresAt().isBefore(now)) next = null;
                    else if (e.tracker != null && e.tracker.purgeNames(now, Duration.ofDays(props.getNameRetentionDays()))) {
                        next = rebuild(e, e.stored.pinHash(), e.stored.recoveryHash());
                        e.dropBackup = false;
                        drop = true;
                    }
                }
                if (next != null) write(e, next, drop);
                else expireIfDue(e, now);
            } finally {
                e.io.unlock();
            }
            synchronized (e) { if (e.live == null && !e.dirty && e.flushTask == null) dropCache(e); }
        }
        roomLimiter.purge();
            ipLimiter.purge();
    }

    /** Deletes the file of an expired room and forgets it; on failure it stays flagged and the sweep retries. */
    private void deleteExpired(Entry e) {
        e.io.lock();
        try {
            synchronized (e) { e.expired = true; }
            store.delete(e.code);
            synchronized (e) { e.deleted = true; }
            entries.remove(RoomCodes.key(e.code), e);
            log.info("persistent room expired and deleted");
        } catch (IOException | RuntimeException ex) {
            log.warn("expired room not deleted: {}", ex.getClass().getSimpleName());
        } finally {
            e.io.unlock();
        }
    }

    /** Deletes the file of an expired room (io lock held by the caller). */
    private void expireIfDue(Entry e, Instant now) {
        synchronized (e) {
            if (e.stored == null || e.live != null || !e.stored.expiresAt().isBefore(now)) return;
        }
        deleteExpired(e); // the io lock is reentrant
    }

    // ========================================================================
    //  Loading and materializing
    // ========================================================================

    private Entry require(String code) {
        Entry e = entries.get(RoomCodes.key(code));
        if (e == null) throw new PersistenceException("ROOM_NOT_FOUND", 404);
        return e;
    }

    /** Starts loading (once) and returns the pending result. The outcome is read from the entry. */
    private CompletableFuture<Void> ensureLoaded(Entry e) {
        synchronized (e) {
            if (e.stored != null || e.deleted || e.expired) return CompletableFuture.completedFuture(null);
            if (e.loading != null) return e.loading;
            CompletableFuture<Void> f = new CompletableFuture<>();
            e.loading = f;
            io.execute(() -> {
                try { doLoad(e); } finally { f.complete(null); }
            });
            return f;
        }
    }

    private void doLoad(Entry e) {
        boolean expiredNow = false;
        try {
            Optional<StoredRoom> r = store.load(e.code);
            Instant now = clock.instant();
            synchronized (e) {
                if (r.isEmpty()) {
                    // "Not found" frees the code only if a fresh listing agrees; anything else is an outage.
                    if (store.list().contains(e.code)) throw new IOException("room listed but not readable");
                    e.deleted = true; // vanished from the store
                    entries.remove(RoomCodes.key(e.code), e);
                } else if (r.get().expiresAt().isBefore(now)) {
                    expiredNow = true;
                } else {
                    adopt(e, r.get(), null, now);
                }
            }
        } catch (IOException | RuntimeException ex) {
            log.warn("persistent room not loaded ({})", ex.getClass().getSimpleName());
        } finally {
            synchronized (e) { e.loading = null; }
        }
        if (expiredNow) deleteExpired(e);
    }

    /** Waits for the load; false if it takes longer than the configured timeout ("loading"). */
    private boolean await(Entry e) {
        try {
            ensureLoaded(e).get(props.getLoadTimeoutMs(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            return false;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new PersistenceException("STORE_UNAVAILABLE", 503);
        } catch (java.util.concurrent.ExecutionException ex) {
            throw new PersistenceException("STORE_UNAVAILABLE", 503);
        }
        return true;
    }

    /** The loaded file, or the matching error if the room is gone, expired or could not be read. */
    private StoredRoom loaded(Entry e) {
        synchronized (e) {
            if (e.expired) throw new PersistenceException("ROOM_EXPIRED", 410);
            if (e.deleted) throw new PersistenceException("ROOM_NOT_FOUND", 404);
            if (e.stored == null) throw new PersistenceException("STORE_UNAVAILABLE", 503);
            return e.stored;
        }
    }

    /** Fills the in-memory state of an entry from a file (caller holds the entry lock or owns the entry). */
    private void adopt(Entry e, StoredRoom stored, SessionTracker tracker, Instant now) {
        e.stored = stored;
        e.loadedAt = now;
        e.settings = stored.settings();
        e.history = stored.history();
        e.lastUsed = stored.lastUsedAt();
        e.lastUsedSaved = stored.lastUsedAt();
        e.tracker = tracker != null ? tracker : newTracker();
        if (tracker == null) e.tracker.load(stored.sessions());
        e.knownKey = key(e.settings, e.history, e.tracker.snapshot());
        e.dirty = false;
        e.status = SaveStatus.SAVED;
        e.failures = 0;
    }

    private void dropCache(Entry e) {
        e.stored = null;
        e.tracker = null;
        e.settings = null;
        e.history = List.of();
        e.loadedAt = null;
    }

    /** Makes sure the live room exists with the stored settings and history. */
    private void materialize(Entry e) {
        synchronized (e.materializeLock) { materializeLocked(e); }
    }

    private void materializeLocked(Entry e) {
        Settings settings;
        List<HistoryItem> history;
        synchronized (e) {
            if (e.deleted) throw new PersistenceException("ROOM_NOT_FOUND", 404);
            if (e.live != null && gameService.getRoom(e.code) == e.live) {
                e.materializedAt = clock.instant(); // a recent grant keeps the room from being evicted
                return;
            }
            if (e.stored == null) throw new PersistenceException("STORE_UNAVAILABLE", 503);
            settings = e.settings;
            history = e.history;
        }
        // A quick room that was admitted under this code earlier must never be taken over: close it.
        String clash = gameService.findLiveCodeIgnoreCase(e.code);
        if (clash != null) gameService.closeRoom(clash);
        Room room = gameService.getOrCreateRoom(e.code);
        synchronized (room) {
            room.setSequenceId(settings.sequenceId());
            room.setAllowSpecials(settings.allowSpecials());
            room.setAutoRevealEnabled(settings.autoReveal());
            room.setHistoryEnabled(settings.historyEnabled());
            List<Room.HistoryEntry> entries = new ArrayList<>();
            for (HistoryItem h : history) entries.add(toEntry(h));
            room.restoreHistory(entries);
        }
        gameService.restoreSpecials(room, settings.specials());
        synchronized (e) {
            e.live = room;
            e.materializedAt = clock.instant();
            if (e.tracker == null) {
                e.tracker = newTracker();
                e.tracker.load(e.stored.sessions());
            }
        }
    }

    // ========================================================================
    //  Updates from the live room, writing
    // ========================================================================

    private Entry entryOf(Room room) {
        return room == null ? null : entries.get(RoomCodes.key(room.getCode()));
    }

    /** Folds the current room state into the entry and schedules a write if a durable value changed. */
    private void update(Room room, String joined, String renamedFrom, String renamedTo) {
        Entry e = entryOf(room);
        if (e == null) return;
        Capture cap = capture(room);
        Instant now = clock.instant();
        boolean notify;
        synchronized (e) {
            if (e.deleted || e.live != room || e.tracker == null) return;
            e.settings = cap.settings();
            e.history = cap.history();
            if (joined != null) {
                e.tracker.join(joined, cap.rounds(), now);
                e.lastUsed = now;
            }
            if (renamedFrom != null) e.tracker.rename(renamedFrom, renamedTo);
            e.tracker.activity(cap.present(), cap.rounds(), now);
            if (!cap.present().isEmpty()) e.lastUsed = now;
            Object k = key(e.settings, e.history, e.tracker.snapshot());
            boolean lastUsedDue = e.lastUsedSaved != null
                    && Duration.between(e.lastUsedSaved, e.lastUsed).compareTo(Duration.ofMinutes(props.getLastUsedThrottleMinutes())) >= 0;
            notify = false;
            if (!k.equals(e.knownKey) || lastUsedDue) {
                e.knownKey = k;
                notify = markDirty(e);
            }
        }
        if (notify) broadcast(e);
    }

    /** Successful PIN check counts as a use of the room. */
    private void touchUsed(Entry e) {
        Instant now = clock.instant();
        boolean notify = false;
        synchronized (e) {
            // The pause before a new meeting; within a meeting (recent use) the value stays as it was.
            if (e.lastUsed == null || Duration.between(e.lastUsed, now)
                    .compareTo(Duration.ofMinutes(props.getSessionIdleMinutes())) >= 0) {
                e.gapDays = daysBetween(e.lastUsed, now);
            }
            e.lastUsed = now;
            if (e.lastUsedSaved != null && Duration.between(e.lastUsedSaved, now)
                    .compareTo(Duration.ofMinutes(props.getLastUsedThrottleMinutes())) >= 0) {
                notify = markDirty(e);
            }
        }
        if (notify) broadcast(e);
    }

    /** Marks content as unsaved and schedules the debounced write. Returns true if the status changed. */
    private boolean markDirty(Entry e) {
        e.dirty = true;
        boolean changed = e.status == SaveStatus.SAVED;
        if (changed) e.status = SaveStatus.SAVING;
        scheduleFlush(e, props.getDebounceMs());
        return changed;
    }

    private void forceDirty(Entry e) {
        e.knownKey = null;
        e.dirty = true;
        if (e.status == SaveStatus.SAVED) e.status = SaveStatus.SAVING;
        scheduleFlush(e, props.getDebounceMs());
    }

    private void scheduleFlush(Entry e, long delayMs) {
        if (e.flushTask != null && !e.flushTask.isDone()) return;
        try {
            e.flushTask = scheduler.schedule(() -> io.execute(() -> flush(e)), delayMs, TimeUnit.MILLISECONDS);
        } catch (RuntimeException rejected) { // shutting down
            log.debug("flush not scheduled: {}", rejected.toString());
        }
    }

    /** Writes the newest content of a room (debounced task, final write, shutdown). */
    void flush(Entry e) {
        e.io.lock();
        try {
            StoredRoom next;
            boolean drop;
            synchronized (e) {
                e.flushTask = null;
                if (e.deleted || e.stored == null) return;
                next = rebuild(e, e.stored.pinHash(), e.stored.recoveryHash());
                drop = e.dropBackup;
                e.dropBackup = false;
            }
            write(e, next, drop);
        } finally {
            e.io.unlock();
        }
    }

    /** Test seam: writes all rooms with unsaved content now. */
    void flushAll() {
        for (Entry e : List.copyOf(entries.values())) {
            e.io.lock(); // also waits for a write that is already running
            try {
                boolean due;
                synchronized (e) { due = e.dirty && e.stored != null; }
                if (due) flush(e);
            } finally {
                e.io.unlock();
            }
        }
    }

    /** Builds the next file version from the in-memory state (entry lock held). */
    private StoredRoom rebuild(Entry e, String pinHash, String recoveryHash) {
        if (e.stored == null) throw new PersistenceException("STORE_UNAVAILABLE", 503); // cache dropped meanwhile
        e.dirty = false;
        Instant used = e.lastUsed != null ? e.lastUsed : e.stored.lastUsedAt();
        List<Session> sessions = e.tracker != null ? e.tracker.snapshot() : e.stored.sessions();
        Settings settings = e.settings != null ? e.settings : e.stored.settings();
        e.knownKey = key(settings, e.history, sessions);
        return new StoredRoom(StoredRoom.SCHEMA_VERSION, e.code, e.stored.version() + 1, e.stored.createdAt(),
                used, used.plus(retention()), pinHash, recoveryHash, settings, e.history, sessions);
    }

    /** Stores a version (io lock held). On failure the room stays dirty and a retry is scheduled. */
    private boolean write(Entry e, StoredRoom next, boolean dropBackup) {
        // A deleted room must never be written again: check before touching the store (delete holds the io lock).
        synchronized (e) { if (e.deleted) return false; }
        boolean saved = false;
        try {
            if (dropBackup) store.saveDroppingBackup(next); else store.save(next);
            saved = true;
        } catch (IOException | RuntimeException ex) {
            log.warn("persistent room not saved ({})", ex.getClass().getSimpleName());
        }
        boolean changed;
        synchronized (e) {
            if (e.deleted) return saved;
            SaveStatus before = e.status;
            if (saved) {
                e.stored = next;
                e.lastUsedSaved = next.lastUsedAt();
                e.failures = 0;
                if (e.dirty) {
                    e.status = SaveStatus.SAVING;
                    scheduleFlush(e, props.getDebounceMs());
                } else {
                    e.status = SaveStatus.SAVED;
                }
            } else {
                e.failures++;
                e.dirty = true;
                if (dropBackup) e.dropBackup = true;
                e.knownKey = null;
                e.status = SaveStatus.ERROR;
                long backoff = Math.min(300_000L, 5_000L << Math.min(6, e.failures - 1));
                scheduleFlush(e, backoff);
            }
            changed = before != e.status;
        }
        if (changed) broadcast(e);
        return saved;
    }

    private void broadcast(Entry e) {
        Room room;
        synchronized (e) { room = e.live; }
        if (room != null) {
            try { gameService.broadcastRoomState(room); } catch (RuntimeException ex) { log.debug("broadcast failed: {}", ex.toString()); }
        }
    }

    // ========================================================================
    //  Helpers
    // ========================================================================

    private Duration retention() { return Duration.ofDays(props.getRetentionDays()); }

    private SessionTracker newTracker() {
        return new SessionTracker(Duration.ofMinutes(props.getSessionIdleMinutes()), props.getMaxSessions());
    }

    private static Integer daysBetween(Instant from, Instant to) {
        return from == null ? null : (int) Math.max(0, Duration.between(from, to).toDays());
    }

    private static String pinKey(String code) { return "pin:" + RoomCodes.key(code); }

    private static String ipKey(String ip) { return "ip:" + (ip == null ? "unknown" : ip); }

    /** Content key without durations: only durable changes (not every activity tick) trigger a write. */
    private static Object key(Settings settings, List<HistoryItem> history, List<Session> sessions) {
        List<Session> noDuration = new ArrayList<>(sessions.size());
        for (Session s : sessions) noDuration.add(new Session(s.start(), 0, s.rounds(), s.participants(), s.names()));
        return new StoredRoom.Content(settings, history, noDuration);
    }

    private Capture capture(Room room) {
        synchronized (room) {
            Settings settings = new Settings(room.getSequenceId(), room.isAllowSpecials(),
                    gameService.selectedSpecials(room), room.isAutoRevealEnabled(), room.isHistoryEnabled());
            List<HistoryItem> history = new ArrayList<>();
            for (Room.HistoryEntry h : room.getHistory()) history.add(toItem(h));
            List<String> present = new ArrayList<>();
            for (Participant p : room.getParticipants()) if (p.isActive()) present.add(p.getName());
            return new Capture(settings, history, present, room.getRoundsPlayed());
        }
    }

    private static Capture defaults(String code) {
        Room fresh = new Room(code);
        return new Capture(new Settings(fresh.getSequenceId(), fresh.isAllowSpecials(), List.of(),
                fresh.isAutoRevealEnabled(), fresh.isHistoryEnabled()), List.of(), List.of(), 0);
    }

    private static HistoryItem toItem(Room.HistoryEntry h) {
        return new HistoryItem(h.seq, h.topicLabel, h.topicUrl, h.average, h.median, h.min, h.max,
                h.distribution, h.voted, h.eligible, h.consensus, h.rounds, h.revealedAt);
    }

    private static Room.HistoryEntry toEntry(HistoryItem i) {
        Room.HistoryEntry h = new Room.HistoryEntry();
        h.seq = i.seq();
        h.topicLabel = i.label();
        h.topicUrl = i.url();
        h.average = i.avg();
        h.median = i.median();
        h.min = i.min();
        h.max = i.max();
        h.distribution = new LinkedHashMap<>(i.dist());
        h.voted = i.voted();
        h.eligible = i.eligible();
        h.consensus = i.consensus();
        h.rounds = i.rounds();
        h.revealedAt = i.at() != null ? i.at() : Instant.EPOCH;
        return h;
    }

    private static void checkNewPin(String pin) {
        switch (PinPolicy.check(pin)) {
            case FORMAT -> throw new PersistenceException("PIN_INVALID", 400);
            case WEAK -> throw new PersistenceException("PIN_WEAK", 400);
            case OK -> { }
        }
    }

    /** The caller must hold a valid identity credential of the room's current host. */
    private void requireHost(Room room, Credential credential) {
        boolean host;
        synchronized (room) {
            if (gameService.getRoom(room.getCode()) != room) throw new PersistenceException("ROOM_NOT_FOUND", 404);
            host = credential != null && room.identities().validates(credential)
                    && room.getParticipantByCid(credential.participantId().toString())
                    .map(Participant::isHost).orElse(false);
        }
        if (!host) throw new PersistenceException("NOT_HOST", 403);
    }

    /** A checked recovery code: the entry and the recovery hash it was checked against. */
    private record Verified(Entry entry, String recoveryHash) {}

    /**
     * Under {@code e.io}, right before the state change: the entry is still the registered one (not deleted and not
     * re-created under the same code) and the recovery code that was checked is still the valid one (no rotation
     * happened while this request was waiting).
     */
    private void requireUnchanged(Verified v) {
        Entry e = v.entry();
        if (entries.get(RoomCodes.key(e.code)) != e) throw new PersistenceException("ROOM_NOT_FOUND", 404);
        StoredRoom current = loaded(e);
        if (!current.recoveryHash().equals(v.recoveryHash())) throw new PersistenceException("RECOVERY_INVALID", 403);
    }

    private Verified verifyRecovery(String code, String recoveryCode, String ip) {
        ensureIndex();
        Entry e = require(code);
        String roomKey = "rec:" + RoomCodes.key(e.code);
        String ipKey = ipKey(ip);
        AttemptLimiter.Status ipSt = ipLimiter.check(ipKey);
        if (ipSt.locked()) throw locked("RECOVERY_LOCKED", ipSt);
        AttemptLimiter.Status st = roomLimiter.check(roomKey);
        if (st.locked()) throw locked("RECOVERY_LOCKED", st);
        if (!await(e)) throw new PersistenceException("STORE_UNAVAILABLE", 503);
        StoredRoom stored = loaded(e);
        if (!ipLimiter.acquire(ipKey)) throw locked("RECOVERY_LOCKED", ipLimiter.check(ipKey));
        if (!roomLimiter.acquire(roomKey)) {
            ipLimiter.refund(ipKey);
            throw locked("RECOVERY_LOCKED", roomLimiter.check(roomKey));
        }
        if (!RecoveryCodes.isWellFormed(recoveryCode)
                || !hasher.matches(RecoveryCodes.normalize(recoveryCode), stored.recoveryHash())) {
            roomLimiter.release(roomKey);
            ipLimiter.release(ipKey);
            st = roomLimiter.check(roomKey);
            if (st.locked()) throw locked("RECOVERY_LOCKED", st);
            throw new PersistenceException("RECOVERY_INVALID", 403, Map.of("attemptsLeft", st.attemptsLeft()));
        }
        roomLimiter.succeed(roomKey);
        ipLimiter.refund(ipKey);
        return new Verified(e, stored.recoveryHash());
    }

    /** At most {@code creates-per-hour-per-ip} permanent rooms per client IP and hour. */
    private void checkCreateRate(String ip) {
        Instant now = clock.instant();
        java.util.ArrayDeque<Instant> times = creations.computeIfAbsent(ipKey(ip), k -> new java.util.ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && times.peekFirst().isBefore(now.minus(Duration.ofHours(1)))) times.pollFirst();
            if (times.size() >= props.getCreatesPerHourPerIp()) {
                long wait = Math.max(1, Duration.between(now, times.peekFirst().plus(Duration.ofHours(1))).toSeconds());
                throw new PersistenceException("RATE_LIMITED", 429, Map.of("lockSeconds", wait));
            }
            times.addLast(now);
        }
    }

    private static PersistenceException locked(String code, AttemptLimiter.Status st) {
        return new PersistenceException(code, 429, Map.of("lockSeconds", st.lockSeconds()));
    }

    private String issueGrant(String code) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        grants.put(token, new Grant(code, clock.instant().plusSeconds(props.getGrantTtlSeconds())));
        return token;
    }
}
