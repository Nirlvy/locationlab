package dev.nirlvy.locationlab;

import android.Manifest;
import android.content.*;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.SystemClock;
import dev.nirlvy.locationlab.access.DebugOptions;
import dev.nirlvy.locationlab.access.LocationSources;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.DeliveryCheck;
import java.util.List;

/** Read the last system fix just before the next write. Store only aggregate counts. */
final class CompatibilityTrial {
  static final String REPORT = "last_delivery_check";
  private static final String CHECK = SessionStore.PACKAGE + ".CHECK_TEST";
  private static final String STOP = SessionStore.PACKAGE + ".STOP_TEST";

  private final Context context;
  private final LocationManager manager;
  private final List<String> sources;
  private final DeliveryCheck counts;
  private final BroadcastReceiver controls;

  CompatibilityTrial(
      Context context, int seconds, boolean useExample, List<String> sources, Runnable stop) {
    this.context = context;
    manager = context.getSystemService(LocationManager.class);
    this.sources = List.copyOf(sources);
    counts = new DeliveryCheck(SystemClock.elapsedRealtime(), seconds);
    // A connected developer can read aggregate counts or end a timed test from the
    // lock screen. There is no remote start, target change or access to coordinates.
    controls =
        new BroadcastReceiver() {
          @Override
          public void onReceive(Context ignored, Intent intent) {
            if (SessionStore.trial != counts || !DebugOptions.enabled(context)) return;
            String action = intent.getAction();
            if (!CHECK.equals(action) && !STOP.equals(action)) return;
            if (isOrderedBroadcast()) setResultData(report().replace("\n", " | "));
            if (STOP.equals(action)) stop.run();
          }
        };
    IntentFilter filter = new IntentFilter(CHECK);
    filter.addAction(STOP);
    int flags = Build.VERSION.SDK_INT >= 33 ? Context.RECEIVER_EXPORTED : 0;
    context.registerReceiver(controls, filter, Manifest.permission.DUMP, null, flags);
    SessionStore.trialUsesExample = useExample;
    SessionStore.trial = counts;
    SessionStore.prefs(context).edit().remove(REPORT).apply();
  }

  void observeScreen(long now, boolean interactive) {
    counts.observeScreen(now, interactive);
  }

  boolean expired(long now) {
    return counts.expired(now);
  }

  void sample(long now, boolean interactive, Coordinate target) {
    if (!counts.sampleDue(now)) return;
    DeliveryCheck.Phase phase =
        !interactive
            ? DeliveryCheck.Phase.SCREEN_OFF
            : SessionStore.homeVisible ? DeliveryCheck.Phase.HOME : DeliveryCheck.Phase.OTHER;
    long applied = SessionStore.prefs(context).getLong("applied", 0);
    for (String source : sources)
      counts.record(phase, source, read(manager, source, applied, target));
  }

  static DeliveryCheck.Result read(
      LocationManager manager, String source, long applied, Coordinate target) {
    try {
      Location fix = manager.getLastKnownLocation(source);
      if (fix == null) return DeliveryCheck.Result.MISSING;
      float[] distance = new float[1];
      Location.distanceBetween(
          target.latitude(), target.longitude(), fix.getLatitude(), fix.getLongitude(), distance);
      return DeliveryCheck.classify(
          SystemClock.elapsedRealtime(),
          applied,
          fix.getElapsedRealtimeNanos() / 1_000_000,
          LocationSources.mock(fix),
          distance[0]);
    } catch (SecurityException | IllegalArgumentException unavailable) {
      return DeliveryCheck.Result.MISSING;
    }
  }

  static String describe(Context context, DeliveryCheck counts, long now) {
    if (SessionStore.rootUpdates == null) return counts.report(now);
    var p = SessionStore.prefs(context);
    return "纯 Root · "
        + counts.timing(now)
        + "\n"
        + SessionStore.rootStatus(p, now, true)
        + "\n系统原有位置处理 "
        + p.getLong("system_replacements", 0)
        + " 次 · 应用模块回调 "
        + p.getLong("hook_callbacks", 0)
        + " 次"
        + (p.getString("system_error", "").isBlank() ? "" : "\n" + p.getString("system_error", ""));
  }

  private String report() {
    return describe(context, counts, SystemClock.elapsedRealtime())
        + "\n"
        + SessionStore.screenStatus;
  }

  void end() {
    SessionStore.trial = null;
    SessionStore.trialUsesExample = false;
    context.unregisterReceiver(controls);
    if (DebugOptions.enabled(context))
      SessionStore.prefs(context).edit().putString(REPORT, report()).apply();
  }
}
