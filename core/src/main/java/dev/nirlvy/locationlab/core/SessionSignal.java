package dev.nirlvy.locationlab.core;

/**
 * Parsed app-side session state separating coordinate delivery from coordinate-free mock masking
 * and source isolation.
 */
public record SessionSignal(
    Coordinate point, boolean mockMask, long beat, boolean isolate, boolean isolateWifi) {
  public static final long TTL_MILLIS = 3500;
  public static final SessionSignal OFF = new SessionSignal(null, false, 0, false, false);

  public static SessionSignal parse(
      boolean hasScopeAll,
      boolean active,
      boolean hasCoordinates,
      double lat,
      double lon,
      boolean mockMask,
      long beat,
      boolean isolate) {
    return parse(hasScopeAll, active, hasCoordinates, lat, lon, mockMask, beat, isolate, false);
  }

  public static SessionSignal parse(
      boolean hasScopeAll,
      boolean active,
      boolean hasCoordinates,
      double lat,
      double lon,
      boolean mockMask,
      long beat,
      boolean isolate,
      boolean isolateWifi) {
    Coordinate point = null;
    if (hasScopeAll && active && hasCoordinates) {
      try {
        point = new Coordinate(lat, lon);
      } catch (IllegalArgumentException ignored) {
      }
    }
    boolean mask = point != null || mockMask;
    if (point == null && !mask) return OFF;
    return new SessionSignal(point, mask, beat, mask && isolate, mask && isolateWifi);
  }

  public boolean hasPoint(long now) {
    return point != null && Lease.alive(true, beat, now, TTL_MILLIS);
  }

  public boolean isMasking(long now) {
    return mockMask && Lease.alive(true, beat, now, TTL_MILLIS);
  }

  public boolean isIsolating(long now) {
    return isolate && isMasking(now);
  }

  public boolean isIsolatingWifi(long now) {
    return isolateWifi && isMasking(now);
  }
}
