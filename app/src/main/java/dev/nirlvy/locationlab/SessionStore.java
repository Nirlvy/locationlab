package dev.nirlvy.locationlab;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import dev.nirlvy.locationlab.access.DebugOptions;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.Lease;
import dev.nirlvy.locationlab.core.LocationMode;
import dev.nirlvy.locationlab.core.ModuleClients;
import dev.nirlvy.locationlab.core.RootAvailability;
import dev.nirlvy.locationlab.core.RootUpdates;
import dev.nirlvy.locationlab.core.SessionLatch;

public final class SessionStore {
  private static final SessionLatch latch = new SessionLatch();
  private static volatile long beat, longestGap;
  private static volatile boolean periodicSeen;
  private static final long SESSION_TTL_MS = 3500;
  // Access to the last issued lease is serialized with reads and stops by SessionProvider.
  private static long lastIssuedBeat;
  private static volatile boolean currentPointAccepted;
  private static volatile Coordinate sessionPoint;
  private static long lastRootApply, lastSession;

  // Main-thread state is shared only by the local service and its UI.
  static volatile ModuleClients clients = new ModuleClients();
  static String screenStatus = "";
  static RootUpdates rootUpdates;
  static volatile RootTestScope audience = RootTestScope.ALL;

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
      case CHECK_REQUIRED -> "系统模块缺少兼容检查，请重启手机加载新版";
      case UNSUPPORTED -> "系统定位接口不兼容，无法确认紧急定位保护";
      case SYSTEM_ERROR -> "系统定位接口异常，本次测试已中止";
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
    if (!running() && session.getBoolean("active", false)) stop(context, "上次定位会话已中断，请确认清理状态");
    if ("root_compat".equals(session.getString("mode", ""))) session.edit().remove("mode").apply();
    var migration = session.edit();
    for (String key :
        new String[] {
          "last_delivery_check",
          "lat",
          "lon",
          "sdk_lat",
          "sdk_lon",
          "sdk_last_package",
          "sdk_delivered_at"
        }) {
      if (session.contains(key)) migration.remove(key);
    }
    migration.apply();
    var probe = context.getSharedPreferences("probe", Context.MODE_PRIVATE);
    if (probe.contains("summary")) probe.edit().remove("summary").apply();
    return retired;
  }

  static void clearDiagnostics(Context context) {
    clients = new ModuleClients();
    var prefs = prefs(context);
    var edit = prefs.edit().remove("periodic_count").remove("periodic_point_count");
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
    return sessionPoint != null
        && latch.alive(
            p.getBoolean("active", false), beat, SystemClock.elapsedRealtime(), SESSION_TTL_MS);
  }

  static boolean running() {
    return latch.owned();
  }

  static boolean needsCleanup(Context context) {
    return rootWaitMillis(context) > 0
        || !prefs(context).getStringSet("owned", java.util.Set.of()).isEmpty()
        || GoogleMockController.get(context).needsCleanup();
  }

  static void issuedRootPoint(long issuedBeat, boolean accepted) {
    lastIssuedBeat = issuedBeat;
    if (accepted) currentPointAccepted = true;
  }

  /** The lease is valid at TTL exactly. A repeated stop must never move its deadline. */
  static long rootWaitMillis(Context context) {
    if (running()) return 0;
    var p = prefs(context);
    long last = p.getLong("root_release_beat", 0);
    if (last == 0) return 0;
    long now = SystemClock.elapsedRealtime();
    if (Lease.alive(true, last, now, SESSION_TTL_MS)) return SESSION_TTL_MS + 1 - (now - last);
    // Elapsed time starts again on boot. An invalid old deadline must never become valid later.
    p.edit().remove("root_release_beat").apply();
    return 0;
  }

  static String rootReceipt() {
    return currentPointAccepted ? "系统已受理，接收端待核对" : "系统已连接，等待当前点受理";
  }

  static RootAvailability.Snapshot currentConnection() {
    // Read the clock after acquiring the heartbeat lock. Otherwise a new report may
    // appear to come from the future while the service is checking Android permissions.
    synchronized (modules) {
      return modules.snapshot(SystemClock.elapsedRealtime());
    }
  }

  /** Only the service's running session can establish that periodic updates were available. */
  static boolean observePeriodic(RootAvailability.Snapshot connection) {
    if (connection.periodic()) periodicSeen = true;
    return connection.periodic();
  }

  // This summary is also read by the provider. Keep it independent of main-thread listeners.
  static String rootProgress(SharedPreferences p, RootAvailability.Snapshot connection) {
    if (!connection.state().ready()) return moduleIssue(connection.state());
    if (connection.periodic()) {
      long current = p.getLong("periodic_point_count", 0);
      long total = p.getLong("periodic_count", 0);
      String progress = current == 0 ? "等待当前点受理报告" : "当前点已受理 " + current + " 次";
      return "系统定时更新 · " + progress + (total == 0 ? "" : " · 会话累计 " + total + " 次");
    }
    String source = connection.state() == RootAvailability.State.APP ? "仅应用模块在线" : "依赖定位源更新";
    return periodicSeen ? "定时更新已中断 · " + source : source;
  }

  static String rootStatus(
      SharedPreferences p, RootAvailability.Snapshot connection, boolean detailed) {
    String progress = rootProgress(p, connection);
    if (connection.periodic() || !connection.state().ready()) return progress;
    if (rootUpdates == null || !rootUpdates.subscribed()) return progress + " · 等待定位源";
    long now = SystemClock.elapsedRealtime();
    return progress + "\n" + (detailed ? rootUpdates.report(now) : rootUpdates.summary(now));
  }

  public static Coordinate point(Context c) {
    Coordinate point = sessionPoint;
    if (point == null || !prefs(c).getBoolean("active", false))
      throw new IllegalStateException("没有运行中的定位会话");
    return point;
  }

  public static void update(Context c, Coordinate point, LocationMode mode, boolean isolate) {
    update(c, point, mode, isolate, false);
  }

  public static void update(
      Context c, Coordinate point, LocationMode mode, boolean isolate, boolean isolateWifi) {
    // A report for the previous point must finish before we reset its counters and publish
    // the new coordinates. This is also the lock used by calls and Debug changes.
    synchronized (SessionProvider.class) {
      long now = SystemClock.elapsedRealtime();
      long applied = now;
      if (mode == LocationMode.ROOT) {
        // Keep consecutive Root report IDs distinct even for two commands in the same ms.
        applied = Math.max(now, lastRootApply + 1);
        lastRootApply = applied;
      }
      var edit = prefs(c).edit();
      currentPointAccepted = false;
      if (!running()) {
        lastIssuedBeat = 0;
        edit.remove("root_release_beat");
        audience = mode == LocationMode.ROOT ? RootTestScope.selected(c) : RootTestScope.ALL;
        longestGap = 0;
        periodicSeen = mode == LocationMode.ROOT && currentConnection().periodic();
        if (DebugOptions.enabled(c)) clearDiagnostics(c);
        // A stopped dialog may send a delayed retry even if the next session began in the same ms.
        lastSession = Math.max(applied, lastSession + 1);
        edit.putLong("started", lastSession);
      } else if (mode == LocationMode.ROOT && rootUpdates != null) {
        rootUpdates.pointChangedNanos(SystemClock.elapsedRealtimeNanos());
      }
      // The activity, service and provider share this process. Only a separate map selection
      // or bookmark belongs on disk; a killed service must never restore an output coordinate.
      sessionPoint = point;
      edit.remove("lat")
          .remove("lon")
          .putString("mode", mode.id)
          .putLong("applied", applied)
          .remove("periodic_point_count")
          .remove("target")
          .putBoolean("source_isolation", isolate)
          .putBoolean("wifi_isolation", isolateWifi)
          .putBoolean("active", true)
          .remove("beat")
          .putString("error", "")
          .apply();
      pulse();
      latch.start();
    }
  }

  public static void stop(Context c, String error) {
    synchronized (SessionProvider.class) {
      var p = prefs(c);
      var edit = p.edit();
      if (p.getBoolean("active", false)
          && LocationMode.from(p.getString("mode", "")) == LocationMode.ROOT) {
        // If this process died with a live session, bound recovery by one lease from restart.
        long issued = running() ? lastIssuedBeat : SystemClock.elapsedRealtime();
        if (issued > 0) edit.putLong("root_release_beat", issued);
      }
      lastIssuedBeat = 0;
      currentPointAccepted = false;
      latch.stop();
      sessionPoint = null;
      audience = RootTestScope.ALL;
      clients = new ModuleClients();
      periodicSeen = false;
      beat = 0;
      edit.remove("lat")
          .remove("lon")
          .putBoolean("active", false)
          .remove("wifi_isolation")
          .remove("hook_isolated_clients")
          .remove("beat")
          .putString("error", error)
          .apply();
    }
  }
}
