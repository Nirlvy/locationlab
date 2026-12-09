package dev.nirlvy.locationlab.core;

public final class Lease {
  private Lease() {}

  public static boolean alive(boolean active, long heartbeat, long now, long ttl) {
    return active && heartbeat > 0 && now >= heartbeat && now - heartbeat <= ttl;
  }
}
