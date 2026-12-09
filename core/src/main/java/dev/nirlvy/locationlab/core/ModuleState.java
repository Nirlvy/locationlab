package dev.nirlvy.locationlab.core;

public enum ModuleState {
  INACTIVE,
  WAITING,
  CONNECTED,
  USED;

  public static ModuleState from(boolean active, long seen, long used, long now) {
    if (!active) return INACTIVE;
    // A usage report without a live connection must not claim current success.
    if (!Lease.alive(true, seen, now, 4000)) return WAITING;
    return Lease.alive(true, used, now, 4000) ? USED : CONNECTED;
  }
}
