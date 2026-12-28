package dev.nirlvy.locationlab.core;

/** Volatile, process-local capability. A saved preference must never authorize a Root session. */
public final class RootAvailability {
  private static final long TTL = 4000;

  public enum State {
    UNAVAILABLE,
    VERSION_MISMATCH,
    CHECK_REQUIRED,
    UNSUPPORTED,
    SYSTEM_ERROR,
    NO_ROUTES,
    APP,
    SYSTEM;

    public boolean ready() {
      return this == APP || this == SYSTEM;
    }
  }

  /** One observation for all decisions in the same service tick or UI refresh. */
  public record Snapshot(State state, boolean periodic, int routes) {
    public boolean allows(LocationMode mode) {
      return mode != null && (!mode.usesModule || state.ready());
    }
  }

  private final String version;
  private long systemSeen, appSeen;
  private State systemState = State.UNAVAILABLE;
  private boolean periodic;
  private int routes;

  public RootAvailability(String version) {
    this.version = version;
  }

  // Only SessionProvider's SYSTEM_UID branch is allowed to record this report.
  public synchronized void system(long now, String reported, int routes, boolean periodic) {
    this.systemSeen = now;
    this.routes = Math.max(0, routes);
    this.periodic = periodic;
    systemState =
        !version.equals(reported)
            ? State.VERSION_MISMATCH
            : this.routes > 0 || periodic ? State.SYSTEM : State.NO_ROUTES;
  }

  /**
   * A failed safety check invalidates the previous heartbeat, even if the module still reports
   * routes.
   */
  public synchronized void rejectSystem(long now, String reported, State reason) {
    if (reason != State.CHECK_REQUIRED
        && reason != State.UNSUPPORTED
        && reason != State.SYSTEM_ERROR) throw new IllegalArgumentException("无效的系统兼容性状态");
    systemSeen = now;
    systemState = version.equals(reported) ? reason : State.VERSION_MISMATCH;
    periodic = false;
    routes = 0;
  }

  // An ordinary app's self-reported version alone is insufficient. The framework must
  // also have loaded our module in the controller's own process for app-only operation.
  public synchronized void application(long now, String reported, boolean controllerLoaded) {
    if (controllerLoaded && version.equals(reported)) appSeen = now;
  }

  public synchronized State state(long now) {
    boolean system = Lease.alive(true, systemSeen, now, TTL);
    if (system) return systemState;
    if (Lease.alive(true, appSeen, now, TTL)) return State.APP;
    return State.UNAVAILABLE;
  }

  public synchronized Snapshot snapshot(long now) {
    State current = state(now);
    boolean system = current == State.SYSTEM;
    return new Snapshot(current, system && periodic, system ? routes : 0);
  }

  public boolean allows(LocationMode mode, long now) {
    return snapshot(now).allows(mode);
  }

  public boolean periodic(long now) {
    return snapshot(now).periodic();
  }

  public int routes(long now) {
    return snapshot(now).routes();
  }
}
