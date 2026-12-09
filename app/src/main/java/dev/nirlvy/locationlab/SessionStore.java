package dev.nirlvy.locationlab;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.SessionLatch;

public final class SessionStore {
  private static final SessionLatch latch = new SessionLatch();
  public static final String PACKAGE = "dev.nirlvy.locationlab", PROBE = PACKAGE + ".probe";

  public static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("session", Context.MODE_PRIVATE);
  }

  public static boolean active(Context c) {
    SharedPreferences p = prefs(c);
    return latch.alive(
        p.getBoolean("active", false), p.getLong("beat", 0), SystemClock.elapsedRealtime(), 3500);
  }

  public static Coordinate point(Context c) {
    SharedPreferences p = prefs(c);
    return new Coordinate(
        Double.longBitsToDouble(p.getLong("lat", Double.doubleToLongBits(31.237))),
        Double.longBitsToDouble(p.getLong("lon", Double.doubleToLongBits(121.487))));
  }

  public static void update(Context c, Coordinate point, String mode, boolean isolate) {
    if (!active(c)) {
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
          .putStringSet("hook_clients", java.util.Set.of())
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
          .commit();
    }
    prefs(c)
        .edit()
        .putLong("lat", Double.doubleToLongBits(point.latitude()))
        .putLong("lon", Double.doubleToLongBits(point.longitude()))
        .putString("mode", mode)
        .remove("target")
        .putString("scope", "all")
        .putBoolean("source_isolation", isolate && "root".equals(mode))
        .putBoolean("active", true)
        .putLong("beat", SystemClock.elapsedRealtime())
        .putString("error", "")
        .commit();
    latch.start();
  }

  public static void stop(Context c, String error) {
    latch.stop();
    prefs(c)
        .edit()
        .putBoolean("active", false)
        .putStringSet("hook_isolated_clients", java.util.Set.of())
        .putLong("beat", 0)
        .putString("error", error)
        .commit();
  }
}
