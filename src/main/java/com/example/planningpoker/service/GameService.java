package com.example.planningpoker.service;

import com.example.planningpoker.persistence.RoomCodes;
import com.example.planningpoker.model.CardSequences;
import com.example.planningpoker.model.Participant;
import com.example.planningpoker.model.Room;
import com.example.planningpoker.persistence.PersistenceHook;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.JacksonException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import jakarta.annotation.PostConstruct;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Game service: room state, participants, voting, topic, auto-reveal, host rotation & presence toasts. */
@Service
public class GameService {

    private static final Logger log = LoggerFactory.getLogger(GameService.class);

    // --- optional persistence hook (only present when persistent rooms are enabled) ---
    private final ObjectProvider<PersistenceHook> hookProvider;
    private java.util.function.LongSupplier identityClock = System::nanoTime;

    /** Monotonic clock seam for deterministic identity/lifecycle tests. */
    public GameService(java.util.function.LongSupplier identityClock) {
        this();
        this.identityClock = Objects.requireNonNull(identityClock);
    }

    public GameService(java.util.function.LongSupplier identityClock, ScheduledExecutorService scheduler) {
        this(identityClock);
        this.scheduler.shutdownNow();
        this.scheduler = Objects.requireNonNull(scheduler);
    }

    /** Default ctor for tests (no Spring context): no persistence hook. */
    public GameService() {
        this.hookProvider = null;
    }

    /** Spring-injected provider (resolved lazily: the hook itself depends on this service). */
    @Autowired
    public GameService(ObjectProvider<PersistenceHook> hookProvider) {
        this.hookProvider = hookProvider;
    }

    /** Test seam: a hook supplied late, because the hook itself needs the service (no Spring). */
    public static GameService withHook(java.util.function.Supplier<PersistenceHook> hook) {
        return new GameService(new ObjectProvider<PersistenceHook>() {
            @Override public PersistenceHook getObject() { return hook.get(); }
            @Override public PersistenceHook getObject(Object... args) { return hook.get(); }
            @Override public PersistenceHook getIfAvailable() { return hook.get(); }
            @Override public PersistenceHook getIfUnique() { return hook.get(); }
        });
    }

    private PersistenceHook hook() {
        return hookProvider == null ? null : hookProvider.getIfAvailable();
    }

    /** A failing hook must never break the game; the room keeps running in memory. */
    private void snapshot(Room room, String actor) {
        PersistenceHook h = hook();
        if (h == null || room == null) return;
        try { h.onChange(room); } catch (RuntimeException e) { log.warn("persistence hook failed: {}", e.toString()); }
    }

    // --- in-memory state ---
    private final Map<String, Room> rooms = new ConcurrentHashMap<>();
    private final Map<WebSocketSession, Room> sessionToRoomMap = new ConcurrentHashMap<>();
    private final Map<WebSocketSession, String> sessionToParticipantMap = new ConcurrentHashMap<>();

    // Specials selection per room (optional; falls back to boolean allowSpecials)
    private final Map<String, List<String>> roomSpecialsSelected = new ConcurrentHashMap<>();

    // Stable client-id per tab -> last known name in that room
    private final Map<String, String> clientToName = new ConcurrentHashMap<>();
    private static String mapKey(String roomCode, String cid) { return roomCode.length() + ":" + roomCode + "|" + cid; }
    public String getClientName(String roomCode, String cid) {
        if (cid == null) return null;
        return clientToName.get(mapKey(roomCode, cid));
    }
    public void rememberClientName(String roomCode, String cid, String name) {
        if (cid != null && name != null && !name.isBlank()) {
            clientToName.put(mapKey(roomCode, cid), name);
        }
    }

    // Defer network I/O until the identity/game-state transaction releases Room.
    private final ThreadLocal<List<Runnable>> outbound = new ThreadLocal<>();
    public void roomTransaction(Room room, Runnable action) {
        if (outbound.get() != null) {
            synchronized (room) { action.run(); }
            return;
        }
        List<Runnable> pending = new ArrayList<>();
        outbound.set(pending);
        try { synchronized (room) { action.run(); } }
        finally {
            outbound.remove();
            for (Runnable send : pending) send.run();
        }
    }

    public void closeSocket(WebSocketSession session, CloseStatus status) {
        Runnable close = () -> { try { session.close(status); } catch (IOException ignored) {} };
        if (outbound.get() != null) outbound.get().add(close);
        else close.run();
    }


    private final JsonMapper objectMapper = new JsonMapper();

    // --- disconnect & host grace ---
    private static final long LEAVE_GRACE_MS = 2_000L;
    private static final long HOST_GRACE_UNEXPECTED_MS = 5_000L;
    private static final long HOST_GRACE_INTENTIONAL_MS = 2_000L;

    @Value("${app.presence.host-watchdog.interval-ms:10000}")
    private long hostWatchdogIntervalMs = 10_000L;
    @Value("${app.presence.host-watchdog.grace-ms:15000}")
    private long hostWatchdogGraceMs = 15_000L;

    /** Quick rooms live in memory only; this is how long an abandoned one is kept (privacy page: 48 hours). */
    @Value("${app.rooms.quick-retention-hours:48}")
    private long quickRetentionHours = 48L;
    private static final long QUICK_ROOM_SWEEP_MINUTES = 5L;

    private ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "presence-grace");
                t.setDaemon(true);
                return t;
            });

    private final Map<String, ScheduledFuture<?>> pendingDisconnects = new ConcurrentHashMap<>();
    private final Map<String, ScheduledFuture<?>> pendingHostTransfers = new ConcurrentHashMap<>();

    private static String key(Room room, String name) { return room.getCode() + "|" + name; }

    // --- rooms ---
    public Room getOrCreateRoom(String roomCode) { return rooms.computeIfAbsent(roomCode, code -> new Room(code, identityClock)); }
    public Room getRoom(String roomCode) { return rooms.get(roomCode); }
    public Room room(String roomCode) { return getRoom(roomCode); }

    /** Opens an empty room with a new ID that is neither live nor {@code taken}. The first one to join becomes host. */
    public Room createRoom(String name, Predicate<String> taken) {
        for (;;) {
            String code = RoomCodes.random();
            if (rooms.containsKey(code) || taken.test(code)) continue;
            Room room = new Room(code, identityClock);
            room.setName(name);
            if (rooms.putIfAbsent(code, room) == null) return room;
        }
    }

    /** Selected specials of a room (empty when specials are off); used to persist the room settings. */
    public List<String> selectedSpecials(Room room) { return List.copyOf(getSelectedSpecials(room)); }

    /** Restores a stored specials selection on a freshly created room (no broadcast). */
    public void restoreSpecials(Room room, List<String> specials) {
        roomSpecialsSelected.put(room.getCode(), List.copyOf(specials));
    }

    public record NameAvailability(boolean available, String suggestion) {}

    /** Advisory only: the WebSocket handshake performs the final atomic reservation. */
    public NameAvailability nameAvailability(String roomCode, String requestedName) {
        String code = roomCode == null ? "" : roomCode.trim();
        String name = requestedName == null ? "" : requestedName.trim();
        Room room = getRoom(code); // Never create a room or read a persisted snapshot.
        if (room == null || name.isEmpty()) return new NameAvailability(true, name);
        synchronized (room) {
            if (!room.nameUnavailable(name)) return new NameAvailability(true, name);
            String base = name.replaceFirst(" \\([0-9]+\\)$", "");
            String suggestion = base;
            for (int suffix = 2; room.nameUnavailable(suggestion); suffix++) {
                suggestion = base + " (" + suffix + ")";
            }
            return new NameAvailability(false, suggestion);
        }
    }

    // --- ws session tracking ---
    public void addSession(WebSocketSession session, Room room) {
        sessionToRoomMap.put(session, room);
        room.markActivity(System.currentTimeMillis());
    }
    public void trackParticipant(WebSocketSession session, String participantName) { sessionToParticipantMap.put(session, participantName); }
    public Room getRoomForSession(WebSocketSession session) { return sessionToRoomMap.get(session); }
    public String getParticipantName(WebSocketSession session) { return sessionToParticipantMap.get(session); }
    public void removeSession(WebSocketSession session) {
        Room room = sessionToRoomMap.remove(session);
        if (room != null) room.markActivity(System.currentTimeMillis());
        sessionToParticipantMap.remove(session);
    }

    public boolean hasOpenSession(Room room, String participantName) {
        if (room == null || participantName == null) return false;
        for (Map.Entry<WebSocketSession, Room> entry : sessionToRoomMap.entrySet()) {
            WebSocketSession session = entry.getKey();
            if (entry.getValue() == room
                    && session.isOpen()
                    && participantName.equals(sessionToParticipantMap.get(session))) {
                return true;
            }
        }
        return false;
    }

    // ========================================================================
    //  JOIN / RENAME
    // ========================================================================

    public Room join(String roomCode, String cid, String requestedName) {
        Room room = getOrCreateRoom(roomCode);
        String desired = normalizeName(requestedName);
        String actor = null;
        boolean created = false; // announce "participantJoined" only when a brand-new participant is created

        synchronized (room) {
            Participant byCid = room.getParticipantByCid(cid).orElse(null);
            if (byCid != null) {
                byCid.setActive(true);
                byCid.bumpLastSeen();
                if (room.getHost() == null) byCid.setHost(true);
                rememberClientName(roomCode, cid, byCid.getName());
                cancelPresenceTimers(room, byCid.getName());
                actor = byCid.getName();
            } else {
                String unique = uniqueNameFor(room, desired, null);
                Participant p = new Participant(unique);
                p.setActive(true);
                p.setParticipating(true);
                p.bumpLastSeen();
                if (room.getHost() == null) p.setHost(true);

                room.addParticipant(p);
                room.linkCid(cid, unique);
                rememberClientName(roomCode, cid, unique);
                cancelPresenceTimers(room, unique);
                actor = unique;
                created = true;
            }
        }

        // Send full state to everyone
        broadcastRoomState(room);

        // Additionally announce a JSON participantJoined to all current sessions
        if (created && actor != null && !actor.isBlank()) {
            broadcastParticipantJoined(room, actor);
        }

        PersistenceHook h = hook();
        if (h != null && actor != null) {
            try { h.onJoin(room, actor); } catch (RuntimeException e) { log.warn("persistence hook failed: {}", e.toString()); }
        }
        snapshot(room, actor);
        return room;
    }

    public String renameParticipant(String roomCode, String cid, String requestedName) {
        Room room = getRoom(roomCode);
        if (room == null || cid == null) return null;

        String oldName = null;
        String finalName;

        synchronized (room) {
            Participant cur = room.getParticipantByCid(cid).orElse(null);
            String desired = (requestedName == null ? "" : requestedName.trim());
            if (desired.isEmpty()) desired = "Guest";

            if (cur == null) {
                String unique = uniqueNameFor(room, desired, null);
                Participant p = room.getParticipant(unique);
                if (p == null) {
                    p = new Participant(unique);
                    p.setActive(true);
                    p.setParticipating(true);
                    p.bumpLastSeen();
                    if (room.getHost() == null) p.setHost(true);
                    room.addParticipant(p);
                }
                room.linkCid(cid, p.getName());
                finalName = p.getName();
            } else {
                oldName = cur.getName();
                String unique = uniqueNameFor(room, desired, oldName);
                if (unique.equals(oldName)) {
                    finalName = oldName;
                } else {
                    Participant repl = new Participant(unique);
                    repl.inheritUid(cur);
                    room.renameFrozen(cur.getUid(), unique);
                    repl.inheritPresence(cur);
                    repl.setParticipating(cur.isParticipating());
                    repl.setHost(cur.isHost());
                    repl.setVote(cur.getVote());

                    room.addParticipant(repl);
                    room.linkCid(cid, unique);
                    room.removeParticipant(oldName);

                    finalName = unique;
                }
            }

            rememberClientName(roomCode, cid, finalName);
        }

        if (oldName != null && !Objects.equals(oldName, finalName)) {
            broadcastParticipantRenamed(room, oldName, finalName);
            PersistenceHook h = hook();
            if (h != null) {
                try { h.onRename(room, oldName, finalName); } catch (RuntimeException e) { log.warn("persistence hook failed: {}", e.toString()); }
            }
        }
        broadcastRoomState(room);
        snapshot(room, finalName);
        return finalName;
    }

    private static String uniqueNameFor(Room room, String desired, String selfName) {
        String base = (desired == null || desired.isBlank()) ? "Guest" : desired.trim();
        String candidate = base;
        int suffix = 2;

        while (true) {
            Participant clash = room.getParticipant(candidate);
            if (clash == null || (selfName != null && selfName.equals(candidate))) {
                return candidate;
            }
            candidate = base + " (" + suffix + ")";
            suffix++;
        }
    }

    private static String normalizeName(String s) {
        String t = (s == null) ? "" : s.trim();
        if (t.isEmpty()) t = "Guest";
        if (t.length() > 80) t = t.substring(0, 80);
        return t;
    }

    // ========================================================================
    //  PRESENCE / VOTE / TOPIC / SEQUENCE / HOSTING
    // ========================================================================

    public void setVote(String roomCode, String nameOrCid, String value) {
        Room room = getOrCreateRoom(roomCode);
        String actor;
        synchronized (room) {
            Participant p = room.getParticipantByCid(nameOrCid).orElse(null);
            if (p == null) p = room.getParticipant(nameOrCid);
            if (room.areVotesRevealed()) {
                // The result is final at the reveal: late votes are ignored until the next round.
                if (p != null) p.bumpLastSeen();
                return;
            }
            if (p == null) {
                p = new Participant(nameOrCid);
                room.addParticipant(p);
            }
            p.setVote(value);
            p.bumpLastSeen();
            actor = p.getName();

            if (room.isAutoRevealEnabled() && allActiveParticipantsHaveValidVotes(room)) {
                room.setCardsRevealed(true);
                recordHistory(room);
            }
        }
        broadcastRoomState(room);
        snapshot(room, actor);
    }

    public void reveal(String roomCode) {
        Room room = getOrCreateRoom(roomCode);
        String actor = null;
        synchronized (room) {
            if (!room.areVotesRevealed()) {
                room.setCardsRevealed(true);
                recordHistory(room);
            }
            Participant host = room.getHost();
            actor = (host != null ? host.getName() : null);
        }
        broadcastRoomState(room);
        snapshot(room, actor);
    }

    /** Starts the next round for the same topic. */
    public void reset(String roomCode) { startNextRound(roomCode, false); }

    /** Starts the next round without a topic (label and link of the estimated topic are removed together with the votes). */
    public void resetAndClearTopic(String roomCode) { startNextRound(roomCode, true); }

    /**
     * Only a revealed round can be followed by a new one. A repeated or late command is ignored, so a double
     * activation neither clears votes of the round that has just started nor removes a topic entered for it.
     */
    private void startNextRound(String roomCode, boolean clearTopic) {
        Room room = getOrCreateRoom(roomCode);
        String actor = null;
        synchronized (room) {
            if (!room.areVotesRevealed()) return;
            // A topic entered while the result is shown belongs to the next round: never remove it.
            boolean clear = clearTopic && !room.isTopicChangedSinceReveal();
            room.reset();
            if (clear) {
                room.setTopicLabel(null);
                room.setTopicUrl(null);
            }
            Participant host = room.getHost();
            actor = (host != null ? host.getName() : null);
        }
        broadcastRoomState(room);
        snapshot(room, actor);
    }

    public void saveTopic(String roomCode, String input) {
        Room room = getOrCreateRoom(roomCode);
        synchronized (room) {
            String[] parsed = parseTopic(input);
            room.setTopicLabel(parsed[0]);
            room.setTopicUrl(parsed[1]);
        }
        broadcastRoomState(room);
        snapshot(room, "ws");
    }

    /** Changes the room name; a blank name removes it (the room then shows its ID). */
    public void renameRoom(String roomCode, String name) {
        Room room = getRoom(roomCode);
        if (room == null) return;
        synchronized (room) { room.setName(name); }
        broadcastRoomState(room);
        snapshot(room, "ws");
    }

    public void clearTopic(String roomCode) {
        Room room = getOrCreateRoom(roomCode);
        synchronized (room) {
            room.setTopicLabel(null);
            room.setTopicUrl(null);
        }
        broadcastRoomState(room);
        snapshot(room, "ws");
    }

    public void setHistoryEnabled(String roomCode, boolean enabled) {
        Room room = getOrCreateRoom(roomCode);
        synchronized (room) { room.setHistoryEnabled(enabled); }
        broadcastRoomState(room);
        snapshot(room, "ws");
    }

    public void setAutoRevealEnabled(String roomCode, boolean enabled) {
        Room room = getOrCreateRoom(roomCode);
        boolean flippedToRevealed = false;
        synchronized (room) {
            room.setAutoRevealEnabled(enabled);
            if (enabled && !room.areVotesRevealed() && allActiveParticipantsHaveValidVotes(room)) {
                room.setCardsRevealed(true);
                recordHistory(room);
                flippedToRevealed = true;
            }
        }
        if (flippedToRevealed && log.isDebugEnabled()) {
            log.debug("Auto-reveal: immediately revealing (all votes present)");
        }
        broadcastRoomState(room);
        snapshot(room, "ws");
    }

    /**
     * Legacy boolean API (compatibility).
     * When disabled → clear selection and remove special votes.
     * When enabled and no selection present → default to global SPECIALS.
     */
    public void setAllowSpecials(String roomCode, boolean allow) {
        Room room = getOrCreateRoom(roomCode);
        synchronized (room) {
            room.setAllowSpecials(allow);
            if (!allow) {
                roomSpecialsSelected.put(room.getCode(), Collections.emptyList());
                for (Participant p : room.getParticipants()) {
                    String v = p.getVote();
                    if (CardSequences.isSpecial(v)) p.setVote(null);
                }
            } else {
                roomSpecialsSelected.computeIfAbsent(room.getCode(), k -> new ArrayList<>(CardSequences.SPECIALS));
            }
        }
        broadcastRoomState(room);
        snapshot(room, "ws");
    }

    /**
     * Normalize incoming special identifiers: try IDs→emojis first, then accept emojis.
     */
    private List<String> normalizeSpecials(List<String> in) {
        if (in == null || in.isEmpty()) return List.of();
        // First, try to interpret as IDs and map to emojis.
        List<String> byId = CardSequences.idsToEmojis(in);
        if (!byId.isEmpty()) return byId;
        // Otherwise assume emojis and filter to known specials.
        List<String> emojis = new ArrayList<>();
        for (String s : in) {
            if (CardSequences.isSpecial(s)) emojis.add(s);
        }
        return emojis;
    }

    /**
     * New API: set selected specials (empty list = disable all specials).
     * Accepts either IDs (e.g., "coffee") or emojis ("☕").
     * Invalid values are filtered. Any vote using a now-disallowed special is cleared.
     */
    public void setSpecialsSelected(String roomCode, List<String> specials) {
        Room room = getOrCreateRoom(roomCode);
        List<String> cleaned = normalizeSpecials(specials);
        boolean allow = !cleaned.isEmpty();

        synchronized (room) {
            room.setAllowSpecials(allow);
            roomSpecialsSelected.put(room.getCode(), Collections.unmodifiableList(cleaned));

            // Remove votes that are no longer allowed
            if (!allow) {
                for (Participant p : room.getParticipants()) {
                    if (CardSequences.isSpecial(p.getVote())) p.setVote(null);
                }
            } else {
                for (Participant p : room.getParticipants()) {
                    String v = p.getVote();
                    if (CardSequences.isSpecial(v) && !cleaned.contains(v)) {
                        p.setVote(null);
                    }
                }
            }
        }

        broadcastRoomState(room);
        snapshot(room, "ws");
    }

    /** Core method used by both "self" (by cid) and "host" (by name) spectator toggles. */
    public void setSpectator(String roomCode, String nameOrCid, boolean spectator) {
        Room room = getOrCreateRoom(roomCode);
        String actor = null;
        synchronized (room) {
            Participant p = room.getParticipantByCid(nameOrCid).orElse(null);
            if (p == null) p = room.getParticipant(nameOrCid);

            if (p == null) {
                p = new Participant(nameOrCid);
                room.addParticipant(p);
            }
            boolean participating = !spectator;
            p.setParticipating(participating);
            if (!participating) p.setVote(null);
            p.bumpLastSeen();
            actor = p.getName();
        }
        broadcastRoomState(room);
        snapshot(room, actor);
    }

    /** Host action convenience: set a target's participating flag by name. */
    public void setParticipatingFor(String roomCode, String targetName, boolean participating) {
        setSpectator(roomCode, targetName, !participating);
    }

    /** Keep-alive ping to keep presence fresh (no snapshot). */
    public void touch(String roomCode, String nameOrCid) {
        Room room = getOrCreateRoom(roomCode);
        synchronized (room) {
            Participant p = room.getParticipantByCid(nameOrCid).orElse(null);
            if (p == null) p = room.getParticipant(nameOrCid);
            if (p != null) {
                p.setActive(true);
                p.bumpLastSeen();
            }
        }
    }

    /**
     * Host action: choose the card sequence.
     * - Revealed: the choice is queued as pending (or cancelled when it equals the active one); the result stays.
     * - Voting: a different sequence applies immediately and clears the votes (they do not fit another deck);
     *   choosing the active one is a no-op.
     */
    public void setSequence(String roomCode, String sequenceId) {
        Room room = getOrCreateRoom(roomCode);
        synchronized (room) {
            String normalized = sanitizeSequenceId(sequenceId);
            boolean same = normalized.equals(room.getSequenceId());
            if (room.areVotesRevealed()) {
                room.setPendingSequenceId(same ? null : normalized);
            } else if (!same) {
                room.setPendingSequenceId(null);
                room.setSequenceId(normalized);
                room.reset();
            } else {
                return; // nothing changed, no broadcast
            }
        }
        broadcastRoomState(room);
        snapshot(room, "ws");
    }

    public void makeHost(String roomCode, String targetName) {
        Room room = getRoom(roomCode);
        if (room == null || targetName == null) return;

        String oldHost = null;
        synchronized (room) {
            Participant target = room.getParticipant(targetName);
            if (target == null) return;
            Participant cur = room.getHost();
            if (cur != null) {
                oldHost = cur.getName();
                cur.setHost(false);
            }
            target.setHost(true);
            target.bumpLastSeen();
        }
        broadcastHostChange(room, oldHost, targetName);
        broadcastRoomState(room);
        snapshot(room, targetName);
    }

    public boolean shouldAutoReveal(String roomCode) {
        Room room = getRoom(roomCode);
        if (room == null) return false;
        synchronized (room) {
            return room.isAutoRevealEnabled()
                    && !room.areVotesRevealed()
                    && allActiveParticipantsHaveValidVotes(room);
        }
    }

    /**
     * Safety net behind the regular disconnect path: hands the host role to an active participant when the host has
     * been inactive longer than the grace (or is missing). Never demotes an active host; idempotent with the regular
     * transfer (a pending transfer for the same participant is left to that path).
     */
    void ensureHostRoles() {
        try {
            for (Room room : rooms.values()) {
                try {
                    roomTransaction(room, () -> ensureHost(room, System.currentTimeMillis()));
                } catch (RuntimeException e) {
                    log.warn("host watchdog failed for one room: {}", e.getClass().getSimpleName());
                }
            }
        } catch (Throwable t) {
            // A thrown exception would cancel all further runs of the fixed-delay task.
            log.error("host watchdog run failed", t);
        }
    }

    private void ensureHost(Room room, long now) {
        if (getRoom(room.getCode()) != room) return;
        Participant host = room.getHost();
        if (host != null && pendingHostTransfers.containsKey(key(room, host.getName()))) return;
        long graceMs = hostWatchdogGraceMs;
        boolean ghost = host != null && host.isActive() && isOwnerless(room, host, graceMs);
        if (ghost) {
            // "Active" host without any live connection for the whole grace: the regular disconnect path never
            // flipped it (e.g. a resume race). Mark it inactive like the regular path and hand over right away.
            host.setActive(false);
            broadcastParticipantLeft(room, host.getName());
            broadcastRoomState(room);
            graceMs = 0;
        }
        // A candidate must really be connected: "active" alone may be stale. Participants without a registry
        // entry (never claimed) keep the plain rule.
        // The host grace applies to the old host only; a successor must be connected right now (no grace).
        Set<Participant> ownerless = ownerlessParticipants(room, 0);
        String next = room.hostHandoverCandidate(now, graceMs, ownerless::contains).orElse(null);
        if (next == null) return;
        String old = host == null ? null : host.getName();
        if (host != null) host.setHost(false);
        Participant target = room.getParticipant(next);
        target.setHost(true);
        target.bumpLastSeen();
        log.info("host watchdog: host role handed over{}", ghost ? " (ownerless host)" : "");
        broadcastHostChange(room, old, next);
        broadcastRoomState(room);
        snapshot(room, next);
    }

    /** True when the participant's server-issued identity has had no live connection owner for at least graceMs. */
    private boolean isOwnerless(Room room, Participant p, long graceMs) {
        return ownerlessParticipants(room, graceMs).contains(p);
    }

    private Set<Participant> ownerlessParticipants(Room room, long graceMs) {
        Set<Participant> out = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (UUID id : room.identities().ownerlessParticipantIds(TimeUnit.MILLISECONDS.toNanos(graceMs))) {
            room.getParticipantByCid(id.toString()).ifPresent(out::add);
        }
        return out;
    }

    /** Closes quick rooms nobody has been connected to for the retention time. */
    void sweepQuickRooms(long now) {
        try {
            Set<Room> connected = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            sessionToRoomMap.forEach((session, room) -> { if (session.isOpen()) connected.add(room); });
            long retentionMs = TimeUnit.HOURS.toMillis(quickRetentionHours);
            for (Room room : rooms.values()) {
                try {
                    if (connected.contains(room)) { room.markActivity(now); continue; }
                    if (now - room.getLastActivityAt() < retentionMs || isPersistent(room)) continue;
                    // Joins run in the same transaction and re-check that their room is still the live one.
                    roomTransaction(room, () -> {
                        if (now - room.getLastActivityAt() >= retentionMs) closeRoom(room);
                    });
                } catch (RuntimeException e) {
                    log.warn("quick room cleanup failed for one room: {}", e.getClass().getSimpleName());
                }
            }
        } catch (Throwable t) {
            // A thrown exception would cancel all further runs of the fixed-delay task.
            log.error("quick room cleanup run failed", t);
        }
    }

    /** Persistent rooms have their own life cycle (idle eviction with a final save). */
    private boolean isPersistent(Room room) {
        PersistenceHook h = hook();
        return h != null && Boolean.TRUE.equals(h.roomState(room).get("persistent"));
    }

    @PostConstruct
    void startQuickRoomCleanup() {
        if (quickRetentionHours > 0) {
            scheduler.scheduleWithFixedDelay(() -> sweepQuickRooms(System.currentTimeMillis()),
                    QUICK_ROOM_SWEEP_MINUTES, QUICK_ROOM_SWEEP_MINUTES, TimeUnit.MINUTES);
        }
    }

    @PostConstruct
    void startHostWatchdog() {
        // Never faster than the regular hand-over, so a reconnecting host is not dropped by the safety net.
        hostWatchdogGraceMs = Math.max(hostWatchdogGraceMs, HOST_GRACE_UNEXPECTED_MS);
        if (hostWatchdogIntervalMs > 0) {
            scheduler.scheduleWithFixedDelay(this::ensureHostRoles,
                    hostWatchdogIntervalMs, hostWatchdogIntervalMs, TimeUnit.MILLISECONDS);
        }
    }

    // ========================================================================
    //  CALCULATIONS
    // ========================================================================

    /** Computes the current result (no names, no individual votes) and hands it to the room history. */
    private void recordHistory(Room room) {
        Room.HistoryEntry e = new Room.HistoryEntry();
        List<String> votes = new ArrayList<>();
        for (String v : countedVotes(room).values()) {
            e.eligible++;
            if (v != null) { e.voted++; votes.add(v); }
        }
        if (e.voted == 0) return;
        room.countRound();
        Map<String, Double> numeric = collectNumericVotes(room);
        if (!numeric.isEmpty()) {
            e.average = round2(calculateAverageVote(room).orElse(Double.NaN));
            e.median = round2(calculateMedian(room).orElse(Double.NaN));
            e.min = round2(numeric.values().stream().mapToDouble(Double::doubleValue).min().orElse(Double.NaN));
            e.max = round2(numeric.values().stream().mapToDouble(Double::doubleValue).max().orElse(Double.NaN));
        }
        Map<String, Integer> counts = new HashMap<>();
        for (String v : votes) counts.merge(v, 1, Integer::sum);
        counts.entrySet().stream()
                .sorted(Comparator.comparing((Map.Entry<String, Integer> en) -> CardSequences.parseNumeric(en.getKey()).isPresent() ? 0 : 1)
                        .thenComparing(en -> CardSequences.parseNumeric(en.getKey()).orElse(0)))
                .forEach(en -> e.distribution.put(en.getKey(), en.getValue()));
        e.consensus = isConsensus(room);
        room.recordRound(e);
    }

    private static Double round2(double d) {
        return Double.isNaN(d) ? null : Math.round(d * 100.0) / 100.0;
    }

    public OptionalDouble calculateAverageVote(Room room) {
        Map<String, Double> nv = collectNumericVotes(room);
        return nv.values().stream().mapToDouble(Double::doubleValue).average();
    }

    public OptionalDouble calculateMedian(Room room) {
        Map<String, Double> nv = collectNumericVotes(room);
        if (nv.isEmpty()) return OptionalDouble.empty();
        List<Double> sorted = new ArrayList<>(nv.values());
        sorted.sort(Comparator.naturalOrder());
        int n = sorted.size();
        if (n % 2 == 1) return OptionalDouble.of(sorted.get(n / 2));
        double m = (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
        return OptionalDouble.of(m);
    }

    public String calculateRange(Room room, Locale locale) {
        Map<String, Double> nv = collectNumericVotes(room);
        if (nv.isEmpty()) return null;
        double min = nv.values().stream().mapToDouble(Double::doubleValue).min().orElse(Double.NaN);
        double max = nv.values().stream().mapToDouble(Double::doubleValue).max().orElse(Double.NaN);
        if (Double.isNaN(min) || Double.isNaN(max)) return null;

        String minS = CardSequences.formatAverage(OptionalDouble.of(min), locale);
        String maxS = CardSequences.formatAverage(OptionalDouble.of(max), locale);
        return minS + "–" + maxS;
    }

    /**
     * Consensus: every active, participating member voted the same number and there are at least two.
     * Abstentions (no vote), special cards, "?" and ∞ all prevent consensus.
     */
    public boolean isConsensus(Room room) {
        if (room == null) return false;

        return CardSequences.isConsensus(new ArrayList<>(countedVotes(room).values())); // null = abstention
    }

    /** Detects at least one active, participating vote of ∞. */
    private boolean hasInfinityVote(Room room) {
        if (room == null) return false;
        for (String v : countedVotes(room).values()) {
            if (v == null) continue;
            if ("∞".equals(v) || "♾".equals(v) || "♾️".equals(v)) return true;
        }
        return false;
    }

    private Map<String, Double> collectNumericVotes(Room room) {
        Map<String, Double> out = new LinkedHashMap<>();
        if (room == null) return out;
        for (Map.Entry<String, String> e : countedVotes(room).entrySet()) {
            OptionalDouble num = CardSequences.parseNumeric(e.getValue()); // specials (incl. ∞) -> empty
            if (num.isPresent()) out.put(e.getKey(), num.getAsDouble());
        }
        return out;
    }

    /**
     * Votes that count for the current result, name -> vote (null = eligible but no vote). While a round is
     * revealed this is the result fixed at the reveal; before that it is the live set of active, participating members.
     */
    private Map<String, String> countedVotes(Room room) {
        Map<String, Room.Counted> frozen = room.getFrozenResult();
        Map<String, String> out = new LinkedHashMap<>();
        if (frozen != null) {
            frozen.forEach((uid, c) -> out.put(uid, c.vote));
            return out;
        }
        Set<String> names = new HashSet<>();
        for (Participant p : room.getParticipants()) {
            if (p.isActive() && p.isParticipating() && names.add(p.getName())) out.put(p.getUid(), p.getVote());
        }
        return out;
    }

    /** Display names of the counted members (uid -> name); see {@link #countedVotes}. */
    private Map<String, String> countedNames(Room room) {
        Map<String, Room.Counted> frozen = room.getFrozenResult();
        Map<String, String> out = new LinkedHashMap<>();
        if (frozen != null) {
            frozen.forEach((uid, c) -> out.put(uid, c.name));
            return out;
        }
        for (Participant p : room.getParticipants()) out.putIfAbsent(p.getUid(), p.getName());
        return out;
    }

    public boolean isValidVote(String v) {
        return v != null && !CardSequences.SPECIALS.contains(v);
    }

    public boolean allActiveParticipantsHaveValidVotes(Room room) {
        if (room == null) return false;
        for (Participant p : room.getParticipants()) {
            if (p.isActive() && p.isParticipating()) {
                String v = p.getVote();
                if (v == null || !isValidVote(v)) return false;
            }
        }
        return true;
    }

    // ========================================================================
    //  ROOM STATE JSON / SENDERS
    // ========================================================================

    private List<String> getSelectedSpecials(Room room) {
        if (room == null) return Collections.emptyList();
        List<String> sel = roomSpecialsSelected.get(room.getCode());
        if (!room.isAllowSpecials()) return Collections.emptyList();
        if (sel == null) return new ArrayList<>(CardSequences.SPECIALS);
        return sel;
    }

    /** Build the full room-state JSON payload once so both broadcast and targeted send can reuse it. */
    private String buildRoomStateJson(Room room) {
        synchronized (room) { // one consistent view (reveal/reset flip several fields)
            return buildRoomStateJsonLocked(room);
        }
    }

    private String buildRoomStateJsonLocked(Room room) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("type", "voteUpdate");
        payload.put("roomName", room.getName());

        List<Participant> ordered = getOrderedParticipants(room);
        Map<String, Map<String, Object>> byName = new LinkedHashMap<>();
        for (Participant p : ordered) {
            Map<String, Object> cur = byName.get(p.getName());
            boolean away = pendingDisconnects.containsKey(key(room, p.getName()));
            if (cur == null) {
                cur = new HashMap<>();
                cur.put("name", p.getName());
                cur.put("vote", p.getVote());
                cur.put("disconnected", !p.isActive());
                cur.put("away", away);
                cur.put("isHost", p.isHost());
                cur.put("participating", p.isParticipating());
                // Optional convenience (UI can also derive this): spectator = !participating
                cur.put("spectator", !p.isParticipating());
                byName.put(p.getName(), cur);
            } else {
                if (p.getVote() != null) cur.put("vote", p.getVote());
                if (p.isHost()) cur.put("isHost", true);
                if (p.isParticipating()) cur.put("participating", true);
                if (p.isActive()) cur.put("disconnected", false);
                if (!away) cur.put("away", false);
                cur.put("spectator", !Boolean.TRUE.equals(cur.get("participating")));
            }
        }
        Map<String, Room.Counted> frozen = room.getFrozenResult(); // read once: non-null while revealed
        boolean revealed = frozen != null;
        if (frozen != null) {
            // Revealed round: only the votes counted at the reveal are shown (even for members who went inactive
            // since). Matched by participant uid, so a new member with a reused name never inherits a vote.
            for (Participant p : ordered) {
                Map<String, Object> cur = byName.get(p.getName());
                if (cur == null || Boolean.TRUE.equals(cur.get("counted"))) continue;
                Room.Counted c = frozen.get(p.getUid());
                cur.put("counted", c != null);
                cur.put("vote", c != null ? c.vote : null);
            }
            for (Map<String, Object> cur : byName.values()) cur.putIfAbsent("counted", false);
        }
        payload.put("participants", new ArrayList<>(byName.values()));
        payload.put("votesRevealed", revealed);
        if (frozen != null) {
            Map<String, Integer> dist = new LinkedHashMap<>();
            int voted = 0;
            for (Room.Counted c : frozen.values()) { String v = c.vote; if (v != null) { voted++; dist.merge(v, 1, Integer::sum); } }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("voted", voted);
            result.put("eligible", frozen.size());
            result.put("dist", dist);
            payload.put("result", result);
        }

        Locale loc = Locale.getDefault();

        OptionalDouble avg = calculateAverageVote(room);
        String avgDisplay = avg.isPresent()
                ? CardSequences.formatAverage(avg, loc)
                : "-";
        payload.put("averageVote", revealed ? avgDisplay : null);

        Map<String, Double> numeric = collectNumericVotes(room);
        int n = numeric.size();

        if (revealed && n >= 2) {
            OptionalDouble med = calculateMedian(room);
            payload.put("medianVote", med.isPresent() ? CardSequences.formatAverage(med, loc) : null);

            String range = calculateRange(room, loc);
            payload.put("range", range);
        } else {
            payload.put("medianVote", null);
            payload.put("range", null);
        }

        boolean consensus = revealed && isConsensus(room);
        payload.put("consensus", consensus);

        if (revealed && n >= 3) {
            List<String> outliers = farthestFromAverageNames(room);
            payload.put("outliers", outliers);
        } else {
            payload.put("outliers", List.of());
        }

        // Infinity annotation for UI "(+ ♾️)"
        payload.put("hasInfinity", revealed && hasInfinityVote(room));

        payload.put("sequenceId", room.getSequenceId());
        // Host-only in the UI; null when nothing is queued. Never persisted.
        payload.put("pendingSequenceId", room.getPendingSequenceId());

        // Deck: start with room's base deck and filter specials depending on selection
        List<String> baseDeck = new ArrayList<>(room.getCurrentCards());
        Set<String> specialsAll = new HashSet<>(CardSequences.SPECIALS);
        List<String> sel = getSelectedSpecials(room);
        if (!sel.isEmpty()) {
            Set<String> allowed = new HashSet<>(sel);
            baseDeck.removeIf(c -> specialsAll.contains(c) && !allowed.contains(c));
        } else {
            // no specials allowed
            baseDeck.removeIf(specialsAll::contains);
        }
        payload.put("cards", baseDeck);

        payload.put("specials", sel); // selected specials (client has back-compat)
        payload.put("autoRevealEnabled", room.isAutoRevealEnabled());
        payload.put("allowSpecials", room.isAllowSpecials());

        payload.put("topicLabel", room.getTopicLabel());
        payload.put("topicChanged", room.isTopicChangedSinceReveal());
        payload.put("topicUrl", room.getTopicUrl());
        payload.put("historyEnabled", room.isHistoryEnabled());
        payload.put("currentHistorySeq", revealed ? room.getCurrentHistorySeq() : 0);
        List<Map<String, Object>> hist = new ArrayList<>();
        for (Room.HistoryEntry he : room.getHistory()) hist.add(he.toMap());
        payload.put("history", hist);

        payload.put("specialsEnabled", room.isAllowSpecials()); // legacy alias

        PersistenceHook h = hook();
        if (h != null) payload.put("persistence", h.roomState(room));

        return objectMapper.writeValueAsString(payload);
    }

    /** Send full room state to everyone in the room. */
    public void broadcastRoomState(Room room) {
        try {
            String json = buildRoomStateJson(room);
            broadcastToRoom(room, json);
        } catch (JacksonException e) {
            e.printStackTrace();
        }
    }

    /** Targeted: send full room state only to the given session. */
    public void sendRoomState(WebSocketSession session, Room room) {
        if (session == null || room == null) return;
        try {
            String json = buildRoomStateJson(room);
            sendText(session, json);
        } catch (IOException | JacksonException e) {
            e.printStackTrace();
        }
    }

    // Aliases for reflection/back-compat used by GameWebSocketHandler
    public void sendRoomState(Room room, WebSocketSession session) { sendRoomState(session, room); }
    public void sendRoomSnapshot(WebSocketSession session, Room room) { sendRoomState(session, room); }
    public void sendStateTo(WebSocketSession session, Room room) { sendRoomState(session, room); }
    public void sendStateTo(WebSocketSession session, String roomCode) {
        Room r = getRoom(roomCode);
        if (r != null) sendRoomState(session, r);
    }
    public void broadcastRoom(Room room) { broadcastRoomState(room); }
    public void broadcast(Room room) { broadcastRoomState(room); }

    /** Low-level broadcast utility. */
    public void broadcastToRoom(Room room, String message) {
        sessionToRoomMap.entrySet().removeIf(entry -> {
            WebSocketSession session = entry.getKey();
            if (!entry.getValue().equals(room)) return false;

            try {
                return !sendText(session, message);
            } catch (IOException e) {
                e.printStackTrace();
                return true;
            }
        });
    }

    /** Defer transaction output, then serialize writes per connection without changing payloads. */
    public boolean sendText(WebSocketSession session, String message) throws IOException {
        if (outbound.get() != null) {
            outbound.get().add(() -> {
                try { sendText(session, message); }
                catch (IOException ignored) { removeSession(session); }
            });
            return session.isOpen();
        }
        synchronized (session) {
            if (!session.isOpen()) return false;
            session.sendMessage(new TextMessage(message));
            return true;
        }
    }

    public void broadcastHostChange(Room room, String oldHostName, String newHostName) {
        try {
            Map<String, Object> legacy = new HashMap<>();
            legacy.put("type", "hostChanged");
            legacy.put("oldHost", oldHostName);
            legacy.put("newHost", newHostName);
            broadcastToRoom(room, objectMapper.writeValueAsString(legacy));
        } catch (JacksonException ignored) {}

        Map<String, Object> modern = new HashMap<>();
        modern.put("type", "hostTransferred");
        modern.put("from", oldHostName);
        modern.put("to", newHostName);
        try {
            broadcastToRoom(room, objectMapper.writeValueAsString(modern));
        } catch (Exception ignored) { }
    }

    private List<Participant> getOrderedParticipants(Room room) {
        List<Participant> all = new ArrayList<>(room.getParticipants());
        Participant host = room.getHost();
        if (host != null) {
            all.removeIf(p -> p.getName().equals(host.getName()));
            List<Participant> ordered = new ArrayList<>();
            ordered.add(host);
            ordered.addAll(all);
            return ordered;
        }
        return all;
    }

    // ========================================================================
    //  DISCONNECTS / KICK / CLOSE
    // ========================================================================

    private void cancelPresenceTimers(Room room, String participantName) {
        String k = key(room, participantName);
        ScheduledFuture<?> f = pendingDisconnects.remove(k);
        if (f != null) f.cancel(false);

        ScheduledFuture<?> h = pendingHostTransfers.remove(k);
        if (h != null) h.cancel(false);
    }

    public void cancelPendingDisconnect(Room room, String participantName) {
        cancelPresenceTimers(room, participantName);
    }

    public void scheduleDisconnect(Room room, RoomIdentityRegistry.Ownership owner) {
        Runnable inactive = () -> roomTransaction(room, () -> {
            if (getRoom(room.getCode()) != room || !room.identities().isDisconnected(owner)) return;
            Participant p = room.getParticipantByCid(owner.participantId().toString()).orElse(null);
            if (p == null) return;
            p.setActive(false);
            broadcastParticipantLeft(room, p.getName());
            broadcastRoomState(room);
            snapshot(room, p.getName());
        });
        scheduler.schedule(inactive, LEAVE_GRACE_MS, TimeUnit.MILLISECONDS);
        scheduler.schedule(() -> roomTransaction(room, () -> {
            if (getRoom(room.getCode()) != room || !room.identities().isDisconnected(owner)) return;
            Participant p = room.getParticipantByCid(owner.participantId().toString()).orElse(null);
            if (p == null || !p.isHost() || p.isActive()) return;
            p.setHost(false);
            String next = room.assignNewHostIfNecessary(p.getName());
            if (next != null) broadcastHostChange(room, p.getName(), next);
            broadcastRoomState(room);
            snapshot(room, p.getName());
        }), HOST_GRACE_UNEXPECTED_MS, TimeUnit.MILLISECONDS);
    }

    public void scheduleDisconnect(Room room, String participantName) {
        schedulePresence(room, participantName, LEAVE_GRACE_MS, HOST_GRACE_UNEXPECTED_MS);
    }

    public void scheduleIntentionalDisconnect(Room room, String participantName) {
        if (room == null || participantName == null) return;

        cancelPresenceTimers(room, participantName);

        broadcastParticipantLeft(room, participantName);

        synchronized (room) {
            Participant p = room.getParticipant(participantName);
            if (p != null) p.setActive(false);
        }
        broadcastRoomState(room);
        snapshot(room, participantName);

        scheduleHostTransfer(room, participantName, HOST_GRACE_INTENTIONAL_MS);
    }

    public void handleIntentionalLeave(String roomCode, String participantName) {
        Room room = getRoom(roomCode);
        if (room != null && participantName != null) {
            scheduleIntentionalDisconnect(room, participantName);
        }
    }

    private void schedulePresence(Room room, String participantName, long leaveDelayMs, long hostDelayMs) {
        if (room == null || participantName == null) return;
        String k = key(room, participantName);

        cancelPresenceTimers(room, participantName);

        broadcastRoomState(room);

        ScheduledFuture<?> leaveF = scheduler.schedule(() -> {
            try {
                synchronized (room) {
                    Participant participant = room.getParticipant(participantName);
                    if (participant != null) participant.setActive(false);
                }
                broadcastParticipantLeft(room, participantName);
                broadcastRoomState(room);
                snapshot(room, participantName);
            } finally {
                pendingDisconnects.remove(k);
            }
        }, leaveDelayMs, TimeUnit.MILLISECONDS);
        pendingDisconnects.put(k, leaveF);

        scheduleHostTransfer(room, participantName, hostDelayMs);
    }

    private void scheduleHostTransfer(Room room, String leavingName, long delayMs) {
        if (room == null || leavingName == null) return;
        String k = key(room, leavingName);

        ScheduledFuture<?> hostF = scheduler.schedule(() -> {
            try {
                String newHostName = null;
                synchronized (room) {
                    Participant host = room.getHost();
                    Participant leaving = room.getParticipant(leavingName);
                    boolean actuallyGone = (leaving == null) || !leaving.isActive();

                    // Transfer host ONLY if the leaving participant is still the host AND actually gone
                    if (host != null && Objects.equals(host.getName(), leavingName) && actuallyGone) {
                        host.setHost(false);
                        newHostName = room.assignNewHostIfNecessary(leavingName);
                    }
                }
                if (newHostName != null) {
                    broadcastHostChange(room, leavingName, newHostName);
                    broadcastRoomState(room);
                    snapshot(room, newHostName);
                }
            } finally {
                pendingHostTransfers.remove(k);
            }
        }, delayMs, TimeUnit.MILLISECONDS);

        pendingHostTransfers.put(k, hostF);
}

    private void broadcastParticipantLeft(Room room, String name) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("type", "participantLeft");
        payload.put("name", name);
        try {
            broadcastToRoom(room, objectMapper.writeValueAsString(payload));
        } catch (JacksonException ignored) { }
    }

    private void broadcastParticipantRenamed(Room room, String from, String to) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("type", "participantRenamed");
        payload.put("from", from);
        payload.put("to", to);
        try {
            broadcastToRoom(room, objectMapper.writeValueAsString(payload));
        } catch (JacksonException ignored) { }
    }

    private void broadcastParticipantJoined(Room room, String name) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("type", "participantJoined");
        payload.put("name", name);
        try {
            broadcastToRoom(room, objectMapper.writeValueAsString(payload));
        } catch (JacksonException ignored) { }
    }

    public void revokeParticipantIdentity(Room room, String name) {
        clientToName.entrySet().removeIf(entry -> {
            if (!entry.getKey().startsWith(mapKey(room.getCode(), "")) || !entry.getValue().equals(name)) return false;
            String id = entry.getKey().substring(mapKey(room.getCode(), "").length());
            try { room.identities().revoke(UUID.fromString(id)); } catch (IllegalArgumentException ignored) {}
            return true;
        });
    }

    /** Explicit exit is final; invalidate before releasing the name. */
    public void exitParticipant(Room room, String name) {
        cancelPresenceTimers(room, name);
        revokeParticipantIdentity(room, name);
        for (WebSocketSession session : new ArrayList<>(sessionToRoomMap.keySet())) {
            if (sessionToRoomMap.get(session) == room && name.equals(sessionToParticipantMap.get(session))) {
                removeSession(session);
                try { sendText(session, "{\"type\":\"exited\"}"); } catch (IOException ignored) {}
                closeSocket(session, new CloseStatus(4400, "Participation ended"));
            }
        }
        room.removeParticipant(name);
        // Explicit exit removes the row immediately for remaining clients. The
        // later host-transfer task must not be the only signal for roster cleanup.
        broadcastParticipantLeft(room, name);
        // Keep the intentional-leave host grace; the removed host is no longer eligible.
        scheduler.schedule(() -> roomTransaction(room, () -> {
            if (getRoom(room.getCode()) != room) return;
            String next = room.assignNewHostIfNecessary(null);
            if (next != null) broadcastHostChange(room, name, next);
            broadcastRoomState(room);
        }), HOST_GRACE_INTENTIONAL_MS, TimeUnit.MILLISECONDS);
        broadcastRoomState(room);
        snapshot(room, name);
    }

    public void kickParticipant(Room room, String targetName) {
        if (room == null || targetName == null) return;

        revokeParticipantIdentity(room, targetName);
        String json;
        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("type", "kicked");
            payload.put("redirect", "/");
            json = objectMapper.writeValueAsString(payload);
        } catch (JacksonException e) {
            json = "{\"type\":\"kicked\",\"redirect\":\"/\"}";
        }

        List<WebSocketSession> targetSessions = new ArrayList<>();
        for (Map.Entry<WebSocketSession, Room> e : sessionToRoomMap.entrySet()) {
            if (room.equals(e.getValue())) {
                WebSocketSession s = e.getKey();
                String name = sessionToParticipantMap.get(s);
                if (targetName.equals(name)) targetSessions.add(s);
            }
        }
        for (WebSocketSession s : targetSessions) {
            try { sendText(s, json); } catch (IOException ignored) {}
            sessionToRoomMap.remove(s);
            sessionToParticipantMap.remove(s);
            closeSocket(s, new CloseStatus(4001, "Kicked"));
        }

        cancelPresenceTimers(room, targetName);
        room.removeParticipant(targetName);

        String newHost = room.assignNewHostIfNecessary(targetName);
        if (newHost != null) broadcastHostChange(room, targetName, newHost);

        broadcastRoomState(room);
        snapshot(room, targetName);
    }

    public void closeRoom(String roomCode) {
        Room room = getRoom(roomCode);
        closeRoom(room);
    }

    public void closeRoom(Room room) {
        if (room == null) return;
        PersistenceHook h = hook();
        if (h != null) {
            try { h.onClosed(room); } catch (RuntimeException e) { log.warn("persistence hook failed: {}", e.toString()); }
        }
        room.identities().close();
        clientToName.keySet().removeIf(key -> key.startsWith(mapKey(room.getCode(), "")));

        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("type", "roomClosed");
            payload.put("redirect", "/");
            String json = objectMapper.writeValueAsString(payload);
            broadcastToRoom(room, json);
        } catch (JacksonException e) {
            e.printStackTrace();
        }

        List<WebSocketSession> toClose = new ArrayList<>();
        for (Map.Entry<WebSocketSession, Room> e : sessionToRoomMap.entrySet()) {
            if (room.equals(e.getValue())) toClose.add(e.getKey());
        }
        for (WebSocketSession s : toClose) {
            closeSocket(s, new CloseStatus(4000, "Room closed"));
            sessionToRoomMap.remove(s);
            sessionToParticipantMap.remove(s);
        }

        for (Participant p : new ArrayList<>(room.getParticipants())) cancelPresenceTimers(room, p.getName());
        rooms.remove(room.getCode(), room);
        roomSpecialsSelected.remove(room.getCode()); // cleanup selection
    }

    // ========================================================================
    //  IDENTITY PING
    // ========================================================================

    public void sendIdentity(WebSocketSession session, String yourName, String cid) {
        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("type", "you");
            payload.put("yourName", yourName);
            if (cid != null) payload.put("cid", cid);
            String json = objectMapper.writeValueAsString(payload);
            sendText(session, json);
        } catch (IOException | JacksonException e) {
            e.printStackTrace();
        }
    }

    // ========================================================================
    //  TOPIC PARSING
    // ========================================================================

    private static final Pattern JIRA_KEY = Pattern.compile("\\b([A-Z][A-Z0-9]+-\\d+)\\b");

    private static String[] parseTopic(String input) {
        if (input == null) return new String[]{null, null};
        String s = input.trim();
        if (s.isEmpty()) return new String[]{null, null};

        boolean isUrl = s.startsWith("http://") || s.startsWith("https://");
        String url = isUrl ? s : null;

        String label;
        Matcher m = JIRA_KEY.matcher(s);
        if (m.find()) label = m.group(1);
        else label = s.length() > 140 ? s.substring(0, 140) + "…" : s;

        return new String[]{label, url};
    }

    // ========================================================================
    //  MISC HELPERS
    // ========================================================================

    private static String sanitizeSequenceId(String id) {
        if (id == null) return CardSequences.DEFAULT_SEQUENCE_ID;
        String s = id.trim().toLowerCase(Locale.ROOT);
        if (s.equals("fib-scrum")) s = "fib.scrum";
        if (s.equals("fib-enh"))   s = "fib.enh";
        if (s.equals("fib-math"))  s = "fib.math";
        if (s.equals("t-shirt"))   s = "tshirt";
        switch (s) {
            case "fib.scrum":
            case "fib.enh":
            case "fib.math":
            case "pow2":
            case "tshirt":
                return s;
            default:
                return CardSequences.DEFAULT_SEQUENCE_ID;
        }
    }

    // At least this many numeric voters required before returning tied outliers
    private static final int MIN_VOTERS_FOR_TIED_OUTLIERS = 5;

    /**
     * Names farthest from the average (numeric votes only, ≥3 voters required).
     * - If there is a single clear farthest voter → return that one.
     * - If several voters are tied for farthest → only return them when there are ≥ MIN_VOTERS_FOR_TIED_OUTLIERS
     *   numeric voters; otherwise return an empty list (no outliers).
     */
    public List<String> farthestFromAverageNames(Room room) {
        Map<String, Double> nv = collectNumericVotes(room); // keyed by participant uid
        int n = nv.size();
        if (n < 3) return List.of();
        Map<String, String> names = countedNames(room);

        OptionalDouble avgOpt = nv.values().stream().mapToDouble(Double::doubleValue).average();
        if (avgOpt.isEmpty()) return List.of();
        double avg = avgOpt.getAsDouble();

        double maxDist = -1d;
        Map<String, Double> dist = new LinkedHashMap<>();
        for (Map.Entry<String, Double> e : nv.entrySet()) {
            double d = Math.abs(e.getValue() - avg);
            dist.put(e.getKey(), d);
            if (d > maxDist) maxDist = d;
        }
        if (maxDist <= 0) return List.of(); // all equal → no outliers

        final double eps = 1e-9;
        List<String> tied = new ArrayList<>();
        for (Map.Entry<String, Double> e : dist.entrySet()) {
            if (Math.abs(e.getValue() - maxDist) <= eps) tied.add(names.getOrDefault(e.getKey(), e.getKey()));
        }

        if (tied.size() == 1) return tied;                     // exactly one outlier
        return (n >= MIN_VOTERS_FOR_TIED_OUTLIERS) ? tied : List.of(); // multiple: require n >= 5
    }
}
