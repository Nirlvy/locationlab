package dev.nirlvy.locationlab.core;

/** Never persisted: a restarted controller process must not revive an old session. */
public final class SessionLatch {
  private volatile boolean owned;

  public void start() {
    owned = true;
  }

  public void stop() {
    owned = false;
  }

  public boolean alive(boolean active, long heartbeat, long now, long ttl) {
    return owned && Lease.alive(active, heartbeat, now, ttl);
  }
}
