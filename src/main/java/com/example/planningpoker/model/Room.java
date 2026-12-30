package com.example.planningpoker.model;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Room model: participants, sequence/deck, topic, specials, and reveal/host state.
 * GameService synchronizes on Room instances, so this class itself does not add extra locking.
 */
public class Room {

    // ---------------------------------------------------------------------
    // Core identity
    // ---------------------------------------------------------------------

    /** Room ID (see RoomCodes); unique and fixed. */
    private final String code;
    /** Name given by the host, or null. Free text, not unique. */
    private String name;

    /** Last moment somebody was connected to this room; quick rooms are removed a fixed time after it. */
    private volatile long lastActivityAt = System.currentTimeMillis();

    public long getLastActivityAt() { return lastActivityAt; }
    public void markActivity(long epochMillis) { lastActivityAt = epochMillis; }

    // Pending grants share the live Room monitor and are never snapshot state.
    private final Map<String, String> pendingNames = new HashMap<>();

    public synchronized boolean nameUnavailable(String name) {
        return nameInUse(name) || pendingNames.containsKey(name);
    }

    public synchronized boolean reserveName(String name, String connectionId) {
        if (nameUnavailable(name)) return false;
        pendingNames.put(name, connectionId);
        return true;
    }

    public synchronized void releaseName(String name, String connectionId) {
        pendingNames.remove(name, connectionId);
    }
    private final com.example.planningpoker.service.RoomIdentityRegistry identities;

    public com.example.planningpoker.service.RoomIdentityRegistry identities() { return identities; }

    /** Participants by canonical name (insertion order preserved to keep a stable roster order). */
    private final Map<String, Participant> participants = new LinkedHashMap<>();

    /** cid (client-id per tab) → participant name. */
    private final Map<String, String> cidToName = new ConcurrentHashMap<>();

    // ---------------------------------------------------------------------
    // Estimation state
    // ---------------------------------------------------------------------

    /** Sequence identifier (normalized by CardSequences). */
    private String sequenceId = CardSequences.DEFAULT_SEQUENCE_ID;

    /** Sequence queued for the next round while a result is shown (null = none). Not persisted. */
    private String pendingSequenceId;

    /** Whether votes are currently revealed. */
    private boolean cardsRevealed = false;

    /** Auto-reveal toggle. */
    private boolean autoRevealEnabled = false;

    // ---------------------------------------------------------------------
    // Specials toggles (server-wide selection lives in GameService; room keeps the allow flag)
    // ---------------------------------------------------------------------

    /** Legacy flag: whether any specials are allowed (question card might still be rendered by clients). */
    private boolean allowSpecials = false;

    // ---------------------------------------------------------------------
    // Topic
    // ---------------------------------------------------------------------

    private String topicLabel;
    private String topicUrl;
    /** Topic at the moment of the reveal; only meaningful while a result is shown. */
    private String playedTopicLabel;
    private String playedTopicUrl;
    /** Legacy: the topic panel is always visible now; kept only so stored snapshots stay readable. */
    private boolean topicVisible = false;

    // ---------------------------------------------------------------------
    // History (in memory only; no names, no individual votes)
    // ---------------------------------------------------------------------

    /** Maximum number of remembered rounds; the oldest entry is dropped beyond this. */
    public static final int HISTORY_LIMIT = 100;

    /** Result of one revealed round. Written once at the reveal (an identical repeated topic overwrites it, see {@link #recordRound}). */
    public static final class HistoryEntry {
        public int seq;
        public String topicLabel;
        public String topicUrl;
        public Double average;
        public Double median;
        public Double min;
        public Double max;
        /** Vote value (number or special card) → count; numbers ascending, then specials. */
        public Map<String, Integer> distribution = new LinkedHashMap<>();
        public int voted;
        public int eligible;
        public boolean consensus;
        public int rounds = 1;
        public java.time.Instant revealedAt = java.time.Instant.now();

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("seq", seq);
            m.put("label", topicLabel);
            m.put("url", topicUrl);
            m.put("avg", average);
            m.put("median", median);
            m.put("min", min);
            m.put("max", max);
            m.put("dist", distribution);
            m.put("voted", voted);
            m.put("eligible", eligible);
            m.put("consensus", consensus);
            m.put("rounds", rounds);
            m.put("at", revealedAt.toString());
            return m;
        }
    }

    private final List<HistoryEntry> history = new ArrayList<>();
    private boolean historyEnabled = true;
    /** Result of the revealed round: eligible name -> vote (null = no vote); fixed at reveal, null otherwise. */
    private volatile Map<String, Counted> frozenResult;
    /** Sequence number of the history entry written at the current reveal; 0 = none this round. */
    private int currentHistorySeq = 0;
    private int historySeq = 0;
    /** Revealed rounds with at least one vote since this live room was created (feeds the session log). */
    private int roundsPlayed = 0;

    // ---------------------------------------------------------------------
    // Construction
    // ---------------------------------------------------------------------

    public Room(String code) { this(code, System::nanoTime); }

    public Room(String code, java.util.function.LongSupplier identityClock) {
        identities = new com.example.planningpoker.service.RoomIdentityRegistry(
                this, identityClock, com.example.planningpoker.service.RoomIdentityRegistry.DEFAULT_LEASE);
        this.code = (code == null || code.isBlank()) ? "demo" : code.trim();
    }

    // ---------------------------------------------------------------------
    // Basic accessors
    // ---------------------------------------------------------------------

    public String getCode() {
        return code;
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = RoomNames.clean(name); }

    public String getSequenceId() {
        return sequenceId;
    }

    public void setSequenceId(String sequenceId) {
        this.sequenceId = CardSequences.normalizeSequenceId(sequenceId);
    }

    /**
     * Sequence chosen by the host while a result is shown; null = none. It is activated by the next
     * {@link #reset()} and is deliberately not part of the persisted room data.
     */
    public String getPendingSequenceId() {
        return pendingSequenceId;
    }

    /** Stores (or with null clears) the pending sequence; a value equal to the active one is dropped. */
    public void setPendingSequenceId(String pendingSequenceId) {
        if (pendingSequenceId == null) {
            this.pendingSequenceId = null;
            return;
        }
        String normalized = CardSequences.normalizeSequenceId(pendingSequenceId);
        this.pendingSequenceId = normalized.equals(this.sequenceId) ? null : normalized;
    }

    public boolean areVotesRevealed() {
        return cardsRevealed;
    }

    public void setCardsRevealed(boolean revealed) {
        if (revealed && !cardsRevealed) {
            freezeResult();
            playedTopicLabel = topicLabel;
            playedTopicUrl = topicUrl;
        } else if (!revealed) { frozenResult = null; currentHistorySeq = 0; }
        this.cardsRevealed = revealed;
    }

    /** A member whose vote is part of the revealed result (identified by the stable participant uid). */
    public static final class Counted {
        public String name;
        public final String vote;
        Counted(String name, String vote) { this.name = name; this.vote = vote; }
    }

    /** History entry written at the current reveal, 0 if none (recording off, no votes or no round revealed). */
    public int getCurrentHistorySeq() { return currentHistorySeq; }

    /**
     * The result of a revealed round is fixed at the moment of the reveal: it contains every active, participating
     * member (with their vote or none) and is not changed by later sleep, leave, kick or vote changes.
     * Returns {@code null} while no round is revealed.
     */
    public Map<String, Counted> getFrozenResult() {
        Map<String, Counted> f = frozenResult; // read once: non-null exactly while a round is revealed
        return f == null ? null : Collections.unmodifiableMap(f);
    }

    /** Keeps the frozen entry of a renamed member (looked up by uid) and updates the displayed name. */
    public void renameFrozen(String uid, String newName) {
        Map<String, Counted> f = frozenResult;
        Counted c = (f == null) ? null : f.get(uid);
        if (c != null) c.name = newName;
    }

    private void freezeResult() {
        Map<String, Counted> m = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        for (Participant p : participants.values()) {
            if (p != null && p.isActive() && p.isParticipating() && names.add(p.getName())) {
                m.put(p.getUid(), new Counted(p.getName(), p.getVote()));
            }
        }
        frozenResult = m;
    }

    public boolean isAutoRevealEnabled() {
        return autoRevealEnabled;
    }

    public void setAutoRevealEnabled(boolean autoRevealEnabled) {
        this.autoRevealEnabled = autoRevealEnabled;
    }

    public boolean isAllowSpecials() {
        return allowSpecials;
    }

    public void setAllowSpecials(boolean allowSpecials) {
        this.allowSpecials = allowSpecials;
    }

    public String getTopicLabel() {
        return topicLabel;
    }

    public void setTopicLabel(String topicLabel) {
        this.topicLabel = (topicLabel == null || topicLabel.isBlank()) ? null : topicLabel.trim();
    }

    public String getTopicUrl() {
        return topicUrl;
    }

    public void setTopicUrl(String topicUrl) {
        this.topicUrl = (topicUrl == null || topicUrl.isBlank()) ? null : topicUrl.trim();
    }

    /**
     * True while a result is shown and the topic is no longer the one that was estimated: the host has already
     * entered (or removed) the topic for the next round.
     */
    public boolean isTopicChangedSinceReveal() {
        return cardsRevealed
                && !(Objects.equals(topicLabel, playedTopicLabel) && Objects.equals(topicUrl, playedTopicUrl));
    }

    public boolean isTopicVisible() {
        return topicVisible;
    }

    public void setTopicVisible(boolean topicVisible) {
        this.topicVisible = topicVisible;
    }

    // ---------------------------------------------------------------------
    // History API
    // ---------------------------------------------------------------------

    public boolean isHistoryEnabled() { return historyEnabled; }

    public void setHistoryEnabled(boolean historyEnabled) { this.historyEnabled = historyEnabled; }

    public List<HistoryEntry> getHistory() { return Collections.unmodifiableList(history); }

    /**
     * Records a revealed round.
     * <ul>
     *   <li>Overwrites the previous entry (rounds+1) when topic label and url are identical and the label is not
     *       empty; otherwise appends a new entry. Does nothing while recording is off.</li>
     *   <li>Written once at the reveal; the result is final for the round.</li>
     * </ul>
     * The topic is taken from the room at reveal time; {@code e} carries only the computed result.
     */
    public void recordRound(HistoryEntry e) {
        if (e == null) return;
        if (!historyEnabled) return;
        e.topicLabel = topicLabel;
        e.topicUrl = topicUrl;
        HistoryEntry last = history.isEmpty() ? null : history.get(history.size() - 1);
        if (last != null && last.topicLabel != null
                && last.topicLabel.equals(e.topicLabel) && Objects.equals(last.topicUrl, e.topicUrl)) {
            e.seq = last.seq;
            e.rounds = last.rounds + 1;
            history.set(history.size() - 1, e);
        } else {
            e.seq = ++historySeq;
            history.add(e);
            if (history.size() > HISTORY_LIMIT) history.remove(0);
        }
        currentHistorySeq = e.seq;
    }

    /** Counts a revealed round that had votes (also while history recording is off). */
    public void countRound() { roundsPlayed++; }

    public int getRoundsPlayed() { return roundsPlayed; }

    /** Replaces the history with a stored one (room wake-up); continues the sequence after the highest entry. */
    public void restoreHistory(List<HistoryEntry> entries) {
        history.clear();
        int max = 0;
        for (HistoryEntry e : entries) {
            history.add(e);
            max = Math.max(max, e.seq);
        }
        while (history.size() > HISTORY_LIMIT) history.remove(0);
        historySeq = max;
    }

    // ---------------------------------------------------------------------
    // Participants API (used by GameService/GameWebSocketHandler)
    // ---------------------------------------------------------------------

    /** Returns a snapshot list of participants, preserving insertion order. */
    public List<Participant> getParticipants() {
        return new ArrayList<>(participants.values());
    }

    /** Convenience: names snapshot; used as a reflection fallback in the handler. */
    public Collection<String> getParticipantNames() {
        return new ArrayList<>(participants.keySet());
    }

    /** Optional active participants accessor (reflection-friendly fallback). */
    public Collection<Participant> getActiveParticipants() {
        List<Participant> out = new ArrayList<>();
        for (Participant p : participants.values()) {
            if (p != null && p.isActive()) out.add(p);
        }
        return out;
    }

    public Participant getParticipant(String name) {
        if (name == null) return null;
        return participants.get(name);
    }

    public Optional<Participant> getParticipantByCid(String cid) {
        if (cid == null) return Optional.empty();
        String name = cidToName.get(cid);
        return (name == null) ? Optional.empty() : Optional.ofNullable(participants.get(name));
    }

    public void addParticipant(Participant p) {
        if (p == null || p.getName() == null || p.getName().isBlank()) return;
        participants.put(p.getName(), p);
    }

    public void removeParticipant(String name) {
        if (name == null) return;
        participants.remove(name);
        // purge cid links pointing to this name
        Iterator<Map.Entry<String, String>> it = cidToName.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, String> e = it.next();
            if (name.equals(e.getValue())) it.remove();
        }
    }

    /** Link/overwrite a cid to the given participant name. */
    public void linkCid(String cid, String name) {
        if (cid == null || name == null) return;
        cidToName.put(cid, name);
    }

    /** Current host, if any. */
    public Participant getHost() {
        for (Participant p : participants.values()) {
            if (p != null && p.isHost()) return p;
        }
        return null;
    }

    /**
     * Assign a new host if none exists or the previous host left.
     * Returns the new host name or null if none can be assigned.
     */
    public String assignNewHostIfNecessary(String previousHostName) {
        Participant current = getHost();
        if (current != null) return null; // host already present

        // Priority: active & participating → active → any
        Participant candidate = null;

        // pass 1: active + participating
        for (Participant p : participants.values()) {
            if (p == null) continue;
            if (p.isActive() && p.isParticipating() && !Objects.equals(p.getName(), previousHostName)) {
                candidate = p;
                break;
            }
        }
        // pass 2: active (any)
        if (candidate == null) {
            for (Participant p : participants.values()) {
                if (p == null) continue;
                if (p.isActive() && !Objects.equals(p.getName(), previousHostName)) {
                    candidate = p;
                    break;
                }
            }
        }
        // pass 3: any participant
        if (candidate == null) {
            for (Participant p : participants.values()) {
                if (p == null) continue;
                if (!Objects.equals(p.getName(), previousHostName)) {
                    candidate = p;
                    break;
                }
            }
        }

        if (candidate != null) {
            candidate.setHost(true);
            return candidate.getName();
        }
        return null;
    }

    /**
     * Host watchdog decision (pure, no mutation): the name of the active participant that should take over the host
     * role, or empty. A present host is only replaced when it has been inactive for at least {@code graceMs}; an
     * active host is never replaced. The candidate is always active (prefer participating over spectators), so a
     * room without any active candidate is left untouched.
     */
    public Optional<String> hostHandoverCandidate(long now, long graceMs) {
        return hostHandoverCandidate(now, graceMs, p -> false);
    }

    /** As above, but participants matching {@code excluded} (e.g. "active" without any connection) are skipped. */
    public Optional<String> hostHandoverCandidate(long now, long graceMs, java.util.function.Predicate<Participant> excluded) {
        Participant host = getHost();
        if (host != null) {
            if (host.isActive()) return Optional.empty();
            long since = host.getInactiveSince();
            if (since <= 0 || Math.max(0, now - since) < graceMs) return Optional.empty(); // clamp: the clock may tick between the caller capturing now and setActive(false)
        }
        Participant spectator = null;
        for (Participant p : participants.values()) {
            if (p == null || p == host || !p.isActive() || excluded.test(p)) continue;
            if (p.isParticipating()) return Optional.of(p.getName());
            if (spectator == null) spectator = p;
        }
        return Optional.ofNullable(spectator).map(Participant::getName);
    }

    // ---------------------------------------------------------------------
    // Deck helpers
    // ---------------------------------------------------------------------

    /**
     * Returns the current deck (sequence + global specials).
     * GameService will filter specials according to per-room selection.
     */
    public List<String> getCurrentCards() {
        return CardSequences.buildDeck(sequenceId);
    }

    // ---------------------------------------------------------------------
    // Room-level actions
    // ---------------------------------------------------------------------

    /**
     * Clears all votes and hides cards (keeps participants and host).
     * Starts the next round, so a pending sequence becomes the active one here.
     */
    public void reset() {
        if (pendingSequenceId != null) {
            sequenceId = pendingSequenceId;
            pendingSequenceId = null;
        }
        for (Participant p : participants.values()) {
            if (p == null) continue;
            p.setVote(null);
            // Do not change participating/active/host flags here.
        }
        setCardsRevealed(false);
    }

    // ---------------------------------------------------------------------
    // Back-compat helpers for controllers/tests
    // ---------------------------------------------------------------------

    /** Returns true if a participant with the given name exists (case-sensitive). */
    public boolean nameInUse(String raw) {
        if (raw == null) return false;
        String name = raw.trim();
        if (name.isEmpty()) return false;
        return getParticipant(name) != null;
    }

    /**
     * Ensures a unique participant name within this room.
     * - null/empty -> "Guest"
     * - Dedupes as "Name (2)", "Name (3)", ...
     */
    public String ensureUniqueName(String requested) {
        String base = (requested == null || requested.trim().isEmpty()) ? "Guest" : requested.trim();
        String candidate = base;
        int suffix = 2;
        while (true) {
            Participant clash = getParticipant(candidate);
            if (clash == null) return candidate;
            candidate = base + " (" + suffix + ")";
            suffix++;
        }
    }

    /**
     * Rename an existing participant. Returns the final unique name.
     * If "from" does not exist, it creates the "to" (unique) entry if missing.
     * NOTE: This is a back-compat shim; orchestration (CID mapping, broadcasts, snapshots)
     *       is handled in GameService.
     */
    public String renameParticipant(String from, String to) {
        if (Objects.equals(from, to)) return (to == null ? null : to);

        String desired = (to == null ? "" : to.trim());
        if (desired.isEmpty()) desired = "Guest";
        String finalName = ensureUniqueName(desired);

        Participant cur = getParticipant(from);
        if (cur == null) {
            // No existing "from": ensure target exists
            if (getParticipant(finalName) == null) {
                Participant p = new Participant(finalName);
                addParticipant(p);
            }
            // Update any cids pointing to "from" (defensive)
            if (from != null) {
                for (Map.Entry<String, String> e : cidToName.entrySet()) {
                    if (from.equals(e.getValue())) e.setValue(finalName);
                }
            }
            return finalName;
        }

        if (from.equals(finalName)) return finalName;

        // Copy state to a new participant with the final name
        Participant repl = new Participant(finalName);
        repl.inheritUid(cur);
        renameFrozen(cur.getUid(), finalName);
        repl.inheritPresence(cur);
        repl.setParticipating(cur.isParticipating());
        repl.setHost(cur.isHost());
        repl.setVote(cur.getVote());

        addParticipant(repl);

        // Reassign cids that pointed to the old name before removing the old participant.
        // removeParticipant() also purges matching cid entries, so the order matters here.
        for (Map.Entry<String, String> e : cidToName.entrySet()) {
            if (from.equals(e.getValue())) e.setValue(finalName);
        }

        removeParticipant(from);
        return finalName;
    }
}
