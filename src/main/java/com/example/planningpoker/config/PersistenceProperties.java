package com.example.planningpoker.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Tunables of persistent rooms ({@code app.persistence.*}); defaults follow the approved concept. */
@ConfigurationProperties("app.persistence")
public class PersistenceProperties {

  /** A room is deleted this many days after its last use (use = successful join). */
  private int retentionDays = 180;
  /** Maximum number of persistent rooms (limits code squatting). */
  private int maxRooms = 500;
  /** Wait before a durable change is written, so bursts become one write. */
  private long debounceMs = 2000;
  /** Minutes without activity after which a meeting (session) ends. */
  private int sessionIdleMinutes = 30;
  /** lastUsedAt is written at most this often by itself. */
  private int lastUsedThrottleMinutes = 60;
  /** How long a join grant (the result of a correct PIN) stays valid. */
  private int grantTtlSeconds = 300;
  /** Sessions kept per room. */
  private int maxSessions = 200;
  /** Participant names are removed from sessions older than this. */
  private int nameRetentionDays = 365;
  /** UTC time of the nightly retention sweep, HH:mm. */
  private String sweepTime = "03:30";
  /** Longest wait of the join request for a room to load before it answers "loading". */
  private long loadTimeoutMs = 8000;

  /** Failures from one client IP before the (lenient) IP back-off starts; the per-room limit stays at 5. */
  private int ipFailureThreshold = 30;
  /** Permanent rooms one client IP may create per hour. */
  private int createsPerHourPerIp = 10;

  public int getIpFailureThreshold() { return ipFailureThreshold; }
  public void setIpFailureThreshold(int v) { this.ipFailureThreshold = v; }
  public int getCreatesPerHourPerIp() { return createsPerHourPerIp; }
  public void setCreatesPerHourPerIp(int v) { this.createsPerHourPerIp = v; }
  public int getRetentionDays() { return retentionDays; }
  public void setRetentionDays(int v) { this.retentionDays = v; }
  public int getMaxRooms() { return maxRooms; }
  public void setMaxRooms(int v) { this.maxRooms = v; }
  public long getDebounceMs() { return debounceMs; }
  public void setDebounceMs(long v) { this.debounceMs = v; }
  public int getSessionIdleMinutes() { return sessionIdleMinutes; }
  public void setSessionIdleMinutes(int v) { this.sessionIdleMinutes = v; }
  public int getLastUsedThrottleMinutes() { return lastUsedThrottleMinutes; }
  public void setLastUsedThrottleMinutes(int v) { this.lastUsedThrottleMinutes = v; }
  public int getGrantTtlSeconds() { return grantTtlSeconds; }
  public void setGrantTtlSeconds(int v) { this.grantTtlSeconds = v; }
  public int getMaxSessions() { return maxSessions; }
  public void setMaxSessions(int v) { this.maxSessions = v; }
  public int getNameRetentionDays() { return nameRetentionDays; }
  public void setNameRetentionDays(int v) { this.nameRetentionDays = v; }
  public String getSweepTime() { return sweepTime; }
  public void setSweepTime(String v) { this.sweepTime = v; }
  public long getLoadTimeoutMs() { return loadTimeoutMs; }
  public void setLoadTimeoutMs(long v) { this.loadTimeoutMs = v; }
}
