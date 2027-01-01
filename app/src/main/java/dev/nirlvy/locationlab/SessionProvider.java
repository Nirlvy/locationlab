package dev.nirlvy.locationlab;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.SystemClock;
import dev.nirlvy.locationlab.access.DebugOptions;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.GlobalScope;
import dev.nirlvy.locationlab.core.LocationMode;
import dev.nirlvy.locationlab.core.RootAvailability;
import java.util.HashSet;

/** Read-only active test coordinates. Only the owner's built-in diagnostics can read detail. */
public final class SessionProvider extends ContentProvider {
  public static final Uri URI = Uri.parse("content://" + SessionStore.PACKAGE + ".session");
  public static final String SIGNAL_TOKEN =
      BuildConfig.APPLICATION_ID + ":" + BuildConfig.VERSION_CODE + ":" + BuildConfig.VERSION_NAME;

  @Override
  public boolean onCreate() {
    return true;
  }

  @Override
  public Bundle call(String method, String arg, Bundle extras) {
    synchronized (SessionProvider.class) {
      return read(method, extras);
    }
  }

  static synchronized void setDebug(android.content.Context context, boolean enabled) {
    DebugOptions.setEnabled(context, enabled);
    if (!enabled) SessionStore.clearDiagnostics(context);
  }

  private Bundle read(String method, Bundle extras) {
    boolean diagnostic = "diagnose".equals(method);
    if (!"read".equals(method) && !diagnostic) throw new IllegalArgumentException("只允许读取会话或诊断");
    int caller = Binder.getCallingUid(), owner = getContext().getApplicationInfo().uid;
    String callerPackage =
        getCallingPackage(); // Android validates this name against the calling UID.
    boolean system = caller == android.os.Process.SYSTEM_UID;
    boolean debug = DebugOptions.enabled(getContext());
    if (diagnostic
        ? caller != owner || !debug
        : caller != owner
            && !system
            && !GlobalScope.application(caller, owner, callerPackage, SessionStore.PACKAGE))
      throw new SecurityException("不允许读取此会话");
    var audience = SessionStore.audience;
    var p = SessionStore.prefs(getContext());
    boolean live = SessionStore.active(getContext());
    LocationMode mode = LocationMode.from(p.getString("mode", ""));
    boolean hasSignalToken =
        !diagnostic && extras != null && SIGNAL_TOKEN.equals(extras.getString("signal_token"));
    boolean currentModule =
        !diagnostic
            && extras != null
            && BuildConfig.VERSION_NAME.equals(extras.getString("module_version"));
    if (!system
        && caller != owner
        && (audience.restricted()
            || !RootTestScope.trustedReader(getContext(), caller, callerPackage))) {
      if (!hasSignalToken || (audience.restricted() && !audience.permits(caller, callerPackage)))
        return new Bundle();
      boolean mask =
          live && currentModule && (mode == LocationMode.MOCK || mode == LocationMode.ROOT);
      boolean isolate =
          GlobalScope.isolateSources(mask, p.getBoolean("source_isolation", false), callerPackage);
      boolean isolateWifi =
          GlobalScope.isolateSources(mask, p.getBoolean("wifi_isolation", false), callerPackage);
      if (debug && mask) {
        var isolatedClients =
            new HashSet<>(p.getStringSet("hook_isolated_clients", java.util.Set.of()));
        if (isolate || isolateWifi) isolatedClients.add(callerPackage);
        else isolatedClients.remove(callerPackage);
        p.edit().putStringSet("hook_isolated_clients", isolatedClients).apply();
      }
      Bundle signal = new Bundle();
      signal.putBoolean("mock_mask", mask);
      if (mask) signal.putLong("beat", SessionStore.beat());
      signal.putBoolean("source_isolation", isolate);
      signal.putBoolean("wifi_isolation", isolateWifi);
      return signal;
    }
    var clients = SessionStore.clients;
    // In a restricted test only Android may obtain the point for normal location delivery.
    // This also closes direct session reads by app modules, including the chosen test client.
    if (!diagnostic && !system && audience.restricted()) return new Bundle();
    long now = SystemClock.elapsedRealtime();
    boolean report =
        !diagnostic && extras != null && !extras.getString("module_version", "").isBlank();
    if (system && report) {
      String version = extras.getString("module_version");
      if (!extras.containsKey("system_safe"))
        SessionStore.modules.rejectSystem(now, version, RootAvailability.State.CHECK_REQUIRED);
      else if (!extras.getBoolean("system_safe"))
        SessionStore.modules.rejectSystem(now, version, RootAvailability.State.UNSUPPORTED);
      else if (extras.getBoolean("system_fault")) {
        SessionStore.modules.rejectSystem(now, version, RootAvailability.State.SYSTEM_ERROR);
        if (debug) {
          String faultDetail = reportText(extras, "system_error");
          if (!faultDetail.isBlank()) p.edit().putString("system_error", faultDetail).apply();
        }
      } else
        SessionStore.modules.system(
            now, version, extras.getInt("system_routes", 0), extras.getBoolean("system_periodic"));
    } else if (report && caller != owner) {
      SessionStore.modules.application(
          now, extras.getString("module_version"), SessionStore.moduleLoaded);
    }
    boolean current = report && BuildConfig.VERSION_NAME.equals(extras.getString("module_version"));
    boolean active =
        live
            && mode == LocationMode.ROOT
            && current
            && (system
                ? SessionStore.currentConnection().state() == RootAvailability.State.SYSTEM
                : caller != owner && SessionStore.currentConnection().allows(LocationMode.ROOT));
    boolean mockMask =
        live
            && mode == LocationMode.MOCK
            && current
            && (system
                ? SessionStore.currentConnection().state() == RootAvailability.State.SYSTEM
                : hasSignalToken && caller != owner);
    // Resolve by Binder-validated caller identity, not a caller-provided package name.
    boolean isolate =
        GlobalScope.isolateSources(
            active || mockMask, p.getBoolean("source_isolation", false), callerPackage);
    boolean isolateWifi =
        GlobalScope.isolateSources(
            active || mockMask, p.getBoolean("wifi_isolation", false), callerPackage);
    boolean collect = debug && active;
    if (collect && system) {
      int count = Math.max(0, extras.getInt("system_replacements", 0));
      int accepted =
          extras.getLong("periodic_session", -1) == p.getLong("started", 0)
              ? Math.max(0, extras.getInt("periodic_count", 0))
              : 0;
      var edit =
          p.edit()
              .putLong("system_seen", SystemClock.elapsedRealtime())
              .putString("system_version", extras.getString("module_version", "未知"))
              .putInt("system_routes", extras.getInt("system_routes", 0))
              .putBoolean("system_periodic", extras.getBoolean("system_periodic"))
              .putString("system_error", extras.getString("system_error", ""))
              .putLong("system_replacements", p.getLong("system_replacements", 0) + count)
              .putLong("periodic_count", p.getLong("periodic_count", 0) + accepted);
      // Older reports can still contribute to this session, never to a different target.
      if (accepted > 0 && extras.getLong("periodic_applied", -1) == p.getLong("applied", 0))
        edit.putLong("periodic_point_count", p.getLong("periodic_point_count", 0) + accepted);
      if (count > 0 || accepted > 0) edit.putLong("system_used", SystemClock.elapsedRealtime());
      edit.apply();
    } else if (collect && caller != owner) {
      var edit = p.edit().putLong("hook_seen", SystemClock.elapsedRealtime());
      var isolatedClients =
          new HashSet<>(p.getStringSet("hook_isolated_clients", java.util.Set.of()));
      if (isolate || isolateWifi) isolatedClients.add(callerPackage);
      else isolatedClients.remove(callerPackage);
      edit.putStringSet("hook_isolated_clients", isolatedClients);
      if (extras.getBoolean("used", false))
        edit.putLong("hook_used", SystemClock.elapsedRealtime());
      edit.putString("hook_version", reportText(extras, "module_version"));
      edit.putLong(
          "hook_radio_reads",
          p.getLong("hook_radio_reads", 0) + Math.max(0, extras.getInt("radio_reads", 0)));
      edit.putLong(
          "hook_raw_events",
          p.getLong("hook_raw_events", 0) + Math.max(0, extras.getInt("raw_events", 0)));
      edit.putInt("hook_source_routes", extras.getInt("source_routes", 0));
      int callbacks = Math.max(0, extras.getInt("callbacks", 0));
      int objects = Math.max(0, extras.getInt("objects", 0));
      if (callbacks > 0) edit.putLong("hook_callback_seen", SystemClock.elapsedRealtime());
      edit.putLong("hook_callbacks", p.getLong("hook_callbacks", 0) + callbacks);
      edit.putLong("hook_objects", p.getLong("hook_objects", 0) + objects);
      int sdkRewrites = Math.max(0, extras.getInt("sdk_rewrites", 0));
      clients.record(
          callerPackage,
          reportText(extras, "module_version"),
          SystemClock.elapsedRealtime(),
          callbacks > 0 || (extras.getBoolean("used", false)) || sdkRewrites > 0);
      edit.putInt(
          "sdk_routes", Math.max(p.getInt("sdk_routes", 0), extras.getInt("sdk_routes", 0)));
      edit.putLong("sdk_rewrites", p.getLong("sdk_rewrites", 0) + sdkRewrites);
      edit.putLong(
          "sdk_skipped",
          p.getLong("sdk_skipped", 0) + Math.max(0, extras.getInt("sdk_skipped", 0)));
      if (!extras.getString("sdk_error", "").isBlank())
        edit.putString("sdk_error", reportText(extras, "sdk_error"));
      // Diagnostics need the datum, never a second persistent copy of the test point.
      if (sdkRewrites > 0) edit.putString("sdk_coord_type", reportText(extras, "sdk_coord_type"));
      edit.apply();
    }
    Bundle result = new Bundle();
    if (system && report && current && !live && !SessionStore.running())
      result.putBoolean("reset_fault", true);
    result.putBoolean("active", active);
    result.putBoolean("debug", collect);
    if (system || hasSignalToken) result.putBoolean("mock_mask", mockMask);
    // Never return a previous session’s coordinates.
    if (active || (diagnostic && live)) {
      Coordinate point = SessionStore.point(getContext());
      result.putDouble("lat", point.latitude());
      result.putDouble("lon", point.longitude());
      long beat = SessionStore.beat();
      result.putLong("beat", beat);
      if (active)
        SessionStore.issuedRootPoint(
            beat,
            system
                && extras.getBoolean("system_periodic")
                && extras.getBoolean("point_accepted")
                && extras.getLong("periodic_session", -1) == p.getLong("started", 0)
                && extras.getLong("periodic_applied", -1) == p.getLong("applied", 0));
    } else if (mockMask) {
      result.putLong("beat", SessionStore.beat());
      if (system) {
        Coordinate point = SessionStore.point(getContext());
        result.putDouble("lat", point.latitude());
        result.putDouble("lon", point.longitude());
      }
    }
    result.putString("scope", "all");
    result.putInt("owner_uid", owner);
    if (system && active) {
      audience.writeTo(result);
      result.putBoolean("periodic", true);
      result.putLong("started", p.getLong("started", 0));
      result.putLong("applied", p.getLong("applied", 0));
    }
    result.putBoolean("source_isolation", isolate);
    result.putBoolean("wifi_isolation", isolateWifi);
    if (diagnostic) {
      // A normal diagnostic read must never count as a module handshake / usage report.
      result.putBoolean("session_active", live);
      result.putBoolean("session_stalled", !live && SessionStore.running());
      result.putString("mode", p.getString("mode", "root"));
      result.putString(
          "coordinate_system",
          getContext()
              .getSharedPreferences("config", android.content.Context.MODE_PRIVATE)
              .getString("coordinate_system", "GCJ02"));
      result.putLong("started", p.getLong("started", 0));
      result.putLong("applied", p.getLong("applied", 0));
      result.putLong("hook_seen", p.getLong("hook_seen", 0));
      result.putLong("hook_used", p.getLong("hook_used", 0));
      result.putLong("hook_callback_seen", p.getLong("hook_callback_seen", 0));
      result.putLong("hook_callbacks", p.getLong("hook_callbacks", 0));
      result.putLong("hook_objects", p.getLong("hook_objects", 0));
      result.putString("hook_version", p.getString("hook_version", "未连接"));
      result.putLong("system_seen", p.getLong("system_seen", 0));
      result.putLong("system_used", p.getLong("system_used", 0));
      if (live && mode == LocationMode.ROOT) {
        var connection = SessionStore.currentConnection();
        result.putString("root_progress", SessionStore.rootProgress(p, connection));
        result.putInt("system_routes", connection.routes());
        result.putBoolean("system_periodic", connection.periodic());
      }
      result.putLong("periodic_count", p.getLong("periodic_count", 0));
      result.putLong("periodic_point_count", p.getLong("periodic_point_count", 0));
      result.putLong("system_replacements", p.getLong("system_replacements", 0));
      result.putLong("longest_gap", SessionStore.longestGap());
      result.putString("provider_warning", p.getString("provider_warning", ""));
    }
    return result;
  }

  private static String reportText(Bundle extras, String key) {
    String text = extras.getString(key, "");
    return text.length() <= 120 ? text : text.substring(0, 120);
  }

  @Override
  public Cursor query(Uri u, String[] p, String s, String[] a, String sort) {
    throw new UnsupportedOperationException();
  }

  @Override
  public String getType(Uri u) {
    return "vnd.android.cursor.item/vnd.locus.session";
  }

  @Override
  public Uri insert(Uri u, ContentValues v) {
    throw new SecurityException("只读");
  }

  @Override
  public int delete(Uri u, String s, String[] a) {
    throw new SecurityException("只读");
  }

  @Override
  public int update(Uri u, ContentValues v, String s, String[] a) {
    throw new SecurityException("只读");
  }
}
