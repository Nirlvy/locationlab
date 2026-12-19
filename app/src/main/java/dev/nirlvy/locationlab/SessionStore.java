package dev.nirlvy.locationlab;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.DeliveryCheck;
import dev.nirlvy.locationlab.core.LocationMode;
import dev.nirlvy.locationlab.core.ModuleClients;
import dev.nirlvy.locationlab.core.SessionLatch;

public final class SessionStore {
  private static final SessionLatch latch = new SessionLatch();
  private static volatile long beat, longestGap;

  // Main-thread state is shared only by the local service and its UI.
  static boolean homeVisible, trialUsesExample;
  static volatile DeliveryCheck trial;
  static volatile ModuleClients clients = new ModuleClients();
  static String screenStatus = "";

  // Service, controller and ContentProvider share one process. Persisting two heartbeats
  // per second creates unnecessary disk I/O and a stale heartbeat cannot survive a restart.
  public static void pulse() {
    long now = SystemClock.elapsedRealtime();
    if (beat > 0) longestGap = Math.max(longestGap, now - beat);
    beat = now;
  }

  static long beat() {
    return beat;
  }

  static long longestGap() {
    return longestGap;
  }

  public static final String PACKAGE = "dev.nirlvy.locationlab", PROBE = PACKAGE + ".probe";

  public static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("session", Context.MODE_PRIVATE);
  }

  public static boolean active(Context c) {
    SharedPreferences p = prefs(c);
    return latch.alive(p.getBoolean("active", false), beat, SystemClock.elapsedRealtime(), 3500);
  }

  static boolean running() {
    return latch.owned();
  }

  public static Coordinate point(Context c) {
    SharedPreferences p = prefs(c);
    return new Coordinate(
        Double.longBitsToDouble(p.getLong("lat", Double.doubleToLongBits(31.237))),
        Double.longBitsToDouble(p.getLong("lon", Double.doubleToLongBits(121.487))));
  }

  public static void update(Context c, Coordinate point, LocationMode mode, boolean isolate) {
    if (!running()) {
      longestGap = 0;
      clients = new ModuleClients();
      prefs(c)
          .edit()
          .putLong("hook_seen", 0)
          .putLong("hook_used", 0)
          .putLong("hook_callback_seen", 0)
          .putLong("hook_callbacks", 0)
          .putLong("hook_objects", 0)
          .putString("hook_version", "未连接")
          .putLong("hook_radio_reads", 0)
          .putLong("hook_raw_events", 0)
          .putInt("hook_source_routes", 0)
          .remove("hook_clients")
          .putStringSet("hook_isolated_clients", java.util.Set.of())
          .putInt("sdk_routes", 0)
          .putLong("sdk_rewrites", 0)
          .putLong("sdk_skipped", 0)
          .putLong("sdk_delivered_at", 0)
          .putString("sdk_last_package", "")
          .putString("sdk_error", "")
          .putString("sdk_coord_type", "")
          .remove("sdk_lat")
          .remove("sdk_lon")
          .putLong("system_replacements", 0)
          .putLong("system_used", 0)
          .putLong("started", SystemClock.elapsedRealtime())
          .apply();
    }
    prefs(c)
        .edit()
        .putLong("lat", Double.doubleToLongBits(point.latitude()))
        .putLong("lon", Double.doubleToLongBits(point.longitude()))
        .putString("mode", mode.id)
        .putLong("applied", SystemClock.elapsedRealtime())
        .remove("target")
        .putString("scope", "all")
        .putBoolean("source_isolation", isolate && mode == LocationMode.ROOT)
        .putBoolean("active", true)
        .remove("beat")
        .putString("error", "")
        .apply();
    pulse();
    latch.start();
  }

  public static void stop(Context c, String error) {
    latch.stop();
    clients = new ModuleClients();
    beat = 0;
    prefs(c)
        .edit()
        .putBoolean("active", false)
        .putStringSet("hook_isolated_clients", java.util.Set.of())
        .remove("beat")
        .putString("error", error)
        .apply();
  }
}
