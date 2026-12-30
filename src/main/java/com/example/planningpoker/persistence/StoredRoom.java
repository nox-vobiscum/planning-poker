package com.example.planningpoker.persistence;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Versioned, storage-neutral snapshot of one persistent room (the content of the room file).
 *
 * <p>Never contains individual votes, participants, tokens or the host role. Names appear only inside
 * {@link Session#names()} as attendance. Stores may serialize it with {@link #toJson()} / {@link #fromJson(byte[])}.
 */
public record StoredRoom(
        int schemaVersion,
        String code,
        /** Monotonic save counter (also used to recognise a stale file). */
        long version,
        Instant createdAt,
        Instant lastUsedAt,
        Instant expiresAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) String pinHash,
        @JsonInclude(JsonInclude.Include.NON_NULL) String recoveryHash,
        Settings settings,
        List<HistoryItem> history,
        List<Session> sessions) {

    public static final int SCHEMA_VERSION = 1;

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES) // newer files with extra fields stay readable
            .build();

    public StoredRoom {
        history = history == null ? List.of() : List.copyOf(history);
        sessions = sessions == null ? List.of() : List.copyOf(sessions);
    }

    /** Room settings that survive between meetings. */
    public record Settings(String sequenceId, boolean allowSpecials, List<String> specials,
                           boolean autoReveal, boolean historyEnabled,
                           /** Room name, or null. */ String name) {
        public Settings {
            specials = specials == null ? List.of() : List.copyOf(specials);
        }
    }

    /** One revealed round, exactly as the in-memory history holds it (no names, no votes). */
    public record HistoryItem(int seq, String label, String url, Double avg, Double median, Double min, Double max,
                              Map<String, Integer> dist, int voted, int eligible, boolean consensus, int rounds,
                              Instant at) {
        public HistoryItem {
            dist = dist == null ? Map.of() : Map.copyOf(dist);
        }
    }

    /** One meeting: attendance only. Names are never linked to rounds or votes. */
    public record Session(Instant start, long durationSeconds, int rounds, int participants, List<String> names) {
        public Session {
            names = names == null ? List.of() : List.copyOf(names);
        }
    }

    /** Settings + history + sessions: what changes through durable events (used to detect "needs a write"). */
    public record Content(Settings settings, List<HistoryItem> history, List<Session> sessions) {}

    public byte[] toJson() {
        return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(this);
    }

    static final class UnsupportedSchemaException extends IOException {
        UnsupportedSchemaException(int version) {
            super("room file uses unsupported schemaVersion " + version);
        }
    }

    /** Parses a room file; rejects files written by a newer schema instead of silently dropping fields. */
    public static StoredRoom fromJson(byte[] json) throws IOException {
        StoredRoom room;
        try {
            var tree = MAPPER.readTree(json);
            if (tree == null || tree.isNull()) throw new IOException("room file is incomplete");
            var schema = tree.path("schemaVersion");
            if (schema.isIntegralNumber() && schema.bigIntegerValue().compareTo(java.math.BigInteger.valueOf(SCHEMA_VERSION)) > 0) {
                throw new UnsupportedSchemaException(schema.asInt(Integer.MAX_VALUE));
            }
            room = MAPPER.treeToValue(tree, StoredRoom.class);
        } catch (RuntimeException e) {
            throw new IOException("room file is not readable: " + e.getClass().getSimpleName());
        }
        if (room == null || room.code() == null || room.settings() == null) {
            throw new IOException("room file is incomplete");
        }
        if (room.schemaVersion() > SCHEMA_VERSION) {
            throw new UnsupportedSchemaException(room.schemaVersion());
        }
        return room;
    }

    /** The same file without the PIN and recovery hashes (for the host's export). */
    public StoredRoom withoutSecrets() {
        return new StoredRoom(schemaVersion, code, version, createdAt, lastUsedAt, expiresAt, null, null,
                settings, history, sessions);
    }
}
