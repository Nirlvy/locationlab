package dev.nirlvy.locationlab;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import dev.nirlvy.locationlab.core.GlobalScope;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/** Restrict an existing Root session to one explicitly participating development app. */
public record RootTestScope(String pkg, int uid, long installed) {
  static final String ACTION = BuildConfig.APPLICATION_ID + ".action.TEST_RECEIVER";
  public static final RootTestScope ALL = new RootTestScope("", -1, 0);

  public boolean restricted() {
    return !equals(ALL);
  }

  public boolean permits(int caller, String name) {
    return !restricted() || (caller == uid && pkg.equals(name));
  }

  static RootTestScope selected(Context context) {
    var config = context.getSharedPreferences("config", Context.MODE_PRIVATE);
    if (!config.contains("test_package")) return ALL;
    return new RootTestScope(
        config.getString("test_package", ""),
        config.getInt("test_uid", -1),
        config.getLong("test_install", -1));
  }

  void save(Context context) {
    if (SessionStore.running() || SessionStore.rootWaitMillis(context) > 0)
      throw new IllegalStateException("请等待定位会话结束后再更改测试范围");
    var edit = context.getSharedPreferences("config", Context.MODE_PRIVATE).edit();
    if (restricted()) {
      edit.putString("test_package", pkg)
          .putInt("test_uid", uid)
          .putLong("test_install", installed);
    } else {
      edit.remove("test_package").remove("test_uid").remove("test_install");
    }
    edit.apply();
  }

  /** Direct IPC carries precise coordinates. Android location delivery uses a separate path. */
  static boolean trustedReader(Context context, int uid, String pkg) {
    try {
      var pm = context.getPackageManager();
      if (pkg == null
          || pm.checkSignatures(context.getPackageName(), pkg) != PackageManager.SIGNATURE_MATCH
          || pm.checkPermission(Manifest.permission.ACCESS_FINE_LOCATION, pkg)
              != PackageManager.PERMISSION_GRANTED) return false;
      for (RootTestScope candidate : participants(context, pkg)) {
        if (candidate.uid == uid && candidate.pkg.equals(pkg)) return true;
      }
    } catch (RuntimeException unavailable) {
      // No identity or permission evidence, no access.
      return false;
    }
    return false;
  }

  // Query only apps that explicitly opt in. Never offer arbitrary installed apps or a text field.
  static List<RootTestScope> participants(Context context, String onlyPackage) {
    var pm = context.getPackageManager();
    var found = new TreeMap<String, RootTestScope>();
    Intent optIn = new Intent(ACTION).setPackage(onlyPackage);
    for (var match : pm.queryIntentActivities(optIn, 0)) {
      var entry = match.activityInfo;
      if (entry == null || !entry.exported || !entry.enabled) continue;
      try {
        var info = pm.getPackageInfo(entry.packageName, 0);
        var app = info.applicationInfo;
        if (app == null
            || !app.enabled
            || (app.flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0
            || info.sharedUserId != null
            || !GlobalScope.application(
                app.uid, context.getApplicationInfo().uid, info.packageName, SessionStore.PACKAGE))
          continue;
        found.put(
            info.packageName, new RootTestScope(info.packageName, app.uid, info.firstInstallTime));
      } catch (PackageManager.NameNotFoundException removed) {
        // An uninstalled or no longer visible participant is ineligible.
      }
    }
    return new ArrayList<>(found.values());
  }

  void requireAvailable(Context context) {
    if (!restricted()) return;
    if (!participants(context, pkg).contains(this))
      throw new IllegalStateException("测试应用已变更或未安装，请在设置中重新选择 Root 测试范围");
    if (context.getPackageManager().checkPermission(Manifest.permission.ACCESS_FINE_LOCATION, pkg)
        != PackageManager.PERMISSION_GRANTED) throw new IllegalStateException("请先向选中的测试应用授予精确位置权限");
  }

  void writeTo(Bundle result) {
    result.putString("scope", restricted() ? "test" : "all");
    if (restricted()) {
      result.putString("test_package", pkg);
      result.putInt("test_uid", uid);
    }
  }

  /** Older modules already reject unknown scope values. Missing or partial data fails closed. */
  public static RootTestScope readFrom(Bundle result, int owner) {
    String kind = result.getString("scope");
    if ("all".equals(kind)) return ALL;
    String name = result.getString("test_package");
    int target = result.getInt("test_uid", -1);
    if (!"test".equals(kind) || !GlobalScope.application(target, owner, name, SessionStore.PACKAGE))
      return null;
    return new RootTestScope(name, target, 0);
  }
}
