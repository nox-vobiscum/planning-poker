package com.example.planningpoker.model;

import java.util.Objects;
import java.util.UUID;

/** Simple participant model used by GameService and Room. */
public class Participant {

    private final String name;
    /** Stable identity that survives a rename (the name is immutable, a rename creates a replacement). */
    private String uid = UUID.randomUUID().toString();
    private String vote;                 // current vote token
    private boolean active = true;       // considered connected/active by server
    private volatile long inactiveSince; // epoch ms of the last active->inactive change, 0 while active
    private boolean participating = true;// false => Spectator
    private boolean host = false;        // host flag
    private volatile long lastSeenAt = System.currentTimeMillis(); // heartbeat

    public Participant(String name) {
        this.name = Objects.requireNonNull(name, "name");
    }

    // identity
    public String getName() { return name; }
    public String getUid() { return uid; }
    /** Used by a rename: the replacement stays the same person. */
    public void inheritUid(Participant from) { this.uid = from.uid; }

    // vote
    public String getVote() { return vote; }
    public void setVote(String vote) { this.vote = vote; }

    // presence
    public boolean isActive() { return active; }
    public void setActive(boolean active) {
        if (this.active && !active) inactiveSince = System.currentTimeMillis();
        else if (active) inactiveSince = 0L;
        this.active = active;
    }
    /** Used by a rename: the replacement keeps presence state and the original inactive timestamp. */
    public void inheritPresence(Participant from) {
        this.active = from.active;
        this.inactiveSince = from.inactiveSince;
    }
    /** Epoch ms when this participant became inactive; 0 while active. */
    public long getInactiveSince() { return inactiveSince; }

    public long getLastSeenAt() { return lastSeenAt; }
    public void bumpLastSeen() { this.lastSeenAt = System.currentTimeMillis(); }

    // roles
    public boolean isParticipating() { return participating; }
    public void setParticipating(boolean participating) { this.participating = participating; }

    public boolean isHost() { return host; }
    public void setHost(boolean host) { this.host = host; }

    // --- aliases for handler compatibility ---
    /** Spectator is the inverse of participating. */
    public boolean isSpectator() { return !participating; }
    /** Connected maps to our 'active' flag. */
    public boolean isConnected() { return active; }

    @Override
    public String toString() {
        return "Participant{" +
                "name='" + name + '\'' +
                ", vote='" + vote + '\'' +
                ", active=" + active +
                ", participating=" + participating +
                ", host=" + host +
                ", lastSeenAt=" + lastSeenAt +
                '}';
    }
}
