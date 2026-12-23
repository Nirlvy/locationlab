package dev.nirlvy.locationlab.core;

/** Volatile, process-local capability. A saved preference must never authorize a Root session. */
public final class RootAvailability {
  private static final long TTL = 4000;

  public enum State {
    UNAVAILABLE,
    VERSION_MISMATCH,
    NO_ROUTES,
    APP,
    SYSTEM;

    public boolean ready() {
      return this == APP || this == SYSTEM;
    }
  }

  private final String version;
  private long systemSeen, appSeen;
  private boolean compatible, periodic;
  private int routes;

  public RootAvailability(String version) {
    this.version = version;
  }

  // Only SessionProvider's SYSTEM_UID branch is allowed to record this report.
  public synchronized void system(long now, String reported, int routes, boolean periodic) {
    this.systemSeen = now;
    this.compatible = version.equals(reported);
    this.routes = Math.max(0, routes);
    this.periodic = periodic;
  }

  // An ordinary app's self-reported version alone is insufficient. The framework must
  // also have loaded our module in the controller's own process for app-only operation.
  public synchronized void application(long now, String reported, boolean controllerLoaded) {
    if (controllerLoaded && version.equals(reported)) appSeen = now;
  }

  public synchronized State state(long now) {
    boolean system = Lease.alive(true, systemSeen, now, TTL);
    if (system && compatible && (routes > 0 || periodic)) return State.SYSTEM;
    if (Lease.alive(true, appSeen, now, TTL)) return State.APP;
    if (!system) return State.UNAVAILABLE;
    return compatible ? State.NO_ROUTES : State.VERSION_MISMATCH;
  }

  public boolean allows(LocationMode mode, long now) {
    return mode != null && (!mode.usesModule || state(now).ready());
  }

  public synchronized boolean periodic(long now) {
    return state(now) == State.SYSTEM && periodic;
  }

  public synchronized int routes(long now) {
    return state(now) == State.SYSTEM ? routes : 0;
  }
}
