package dev.nirlvy.locationlab;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import dev.nirlvy.locationlab.access.DebugOptions;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.LocationMode;
import dev.nirlvy.locationlab.core.ModuleClients;
import dev.nirlvy.locationlab.core.RootAvailability;
import dev.nirlvy.locationlab.core.RootUpdates;
import dev.nirlvy.locationlab.core.SessionLatch;

public final class SessionStore {
  private static final SessionLatch latch = new SessionLatch();
  private static volatile long beat, longestGap;

  // Main-thread state is shared only by the local service and its UI.
  static volatile ModuleClients clients = new ModuleClients();
  static String screenStatus = "";
  static RootUpdates rootUpdates;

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

  public static final String PACKAGE = BuildConfig.APPLICATION_ID;
  static final RootAvailability modules = new RootAvailability(BuildConfig.VERSION_NAME);
  // Set by the framework in the controller's class loader, never by a remote caller.
  static volatile boolean moduleLoaded;

  static String moduleIssue(RootAvailability.State state) {
    return switch (state) {
      case VERSION_MISMATCH -> "系统模块版本不同，请重启手机加载新版";
      case NO_ROUTES -> "系统模块已连接，但没有可用的定位接口";
      case UNAVAILABLE -> "未检测到可用的 Root 模块";
      default -> "";
    };
  }

  /** Retire the old hybrid preference without starting a session or moving the saved point. */
  static boolean migrateSettings(Context context) {
    var config = context.getSharedPreferences("config", Context.MODE_PRIVATE);
    boolean retired = "root_compat".equals(config.getString("mode", ""));
    if (retired) config.edit().putString("mode", LocationMode.MOCK.id).apply();
    var session = prefs(context);
    if ("root_compat".equals(session.getString("mode", ""))) session.edit().remove("mode").apply();
    if (session.contains("last_delivery_check"))
      session.edit().remove("last_delivery_check").apply();
    var probe = context.getSharedPreferences("probe", Context.MODE_PRIVATE);
    if (probe.contains("summary")) probe.edit().remove("summary").apply();
    return retired;
  }

  static void clearDiagnostics(Context context) {
    clients = new ModuleClients();
    var prefs = prefs(context);
    var edit = prefs.edit().remove("periodic_count");
    for (String key : prefs.getAll().keySet()) {
      if (key.startsWith("hook_") || key.startsWith("sdk_") || key.startsWith("system_"))
        edit.remove(key);
    }
    edit.apply();
  }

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

  static boolean periodic(long now) {
    return modules.periodic(now);
  }

  static String rootStatus(SharedPreferences p, long now, boolean detailed) {
    if (periodic(now)) {
      long count = p.getLong("periodic_count", 0);
      return count == 0 ? "定时更新已就绪 · 等待有效定位请求" : "系统定时更新 · 已受理 " + count + " 次";
    }
    if (rootUpdates == null) return "正在连接";
    return detailed ? rootUpdates.report(now) : rootUpdates.summary(now);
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
      if (DebugOptions.enabled(c)) clearDiagnostics(c);
      prefs(c).edit().putLong("started", SystemClock.elapsedRealtime()).apply();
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
        .remove("hook_isolated_clients")
        .remove("beat")
        .putString("error", error)
        .apply();
  }
}
