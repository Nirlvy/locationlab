package dev.nirlvy.locationlab.access;

import android.Manifest;
import android.app.Activity;
import android.app.AppOpsManager;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;
import dev.nirlvy.locationlab.core.AccessState;
import dev.nirlvy.locationlab.core.ModuleState;
import java.util.ArrayList;

public final class AccessChecks {
  public static final int LOCATION_REQUEST = 701, NOTIFICATION_REQUEST = 702;

  private AccessChecks() {}

  public static boolean granted(Context c, String permission) {
    return c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
  }

  public static boolean mockAllowed(Context c) {
    try {
      AppOpsManager ops = c.getSystemService(AppOpsManager.class);
      int result = Build.VERSION.SDK_INT >= 29
          ? ops.unsafeCheckOpNoThrow("android:mock_location", android.os.Process.myUid(), c.getPackageName())
          : ops.checkOpNoThrow("android:mock_location", android.os.Process.myUid(), c.getPackageName());
      return result == AppOpsManager.MODE_ALLOWED;
    } catch (RuntimeException e) {
      return false;
    }
  }

  public static AccessState read(Context c) {
    return new AccessState(
        granted(c, Manifest.permission.ACCESS_FINE_LOCATION),
        granted(c, Manifest.permission.ACCESS_COARSE_LOCATION),
        c.getSystemService(LocationManager.class).isLocationEnabled(),
        mockAllowed(c));
  }

  public static String summary(AccessState state, boolean requireMock) {
    var items = new ArrayList<String>();
    for (var missing : state.missing(requireMock)) {
      items.add(
          switch (missing) {
            case PRECISE_LOCATION -> state.approximate() ? "仅大致定位" : "定位未授权";
            case LOCATION_SWITCH -> "系统定位关闭";
            case MOCK_APP -> "未选择模拟应用";
          });
    }
    return items.isEmpty() ? "启动所需权限已具备" : String.join(" · ", items);
  }

  public static boolean needsSettings(Activity a, String permission) {
    return AccessState.needsSettings(
        granted(a, permission),
        a.getSharedPreferences("access_requests", Context.MODE_PRIVATE)
            .getBoolean(permission, false),
        a.shouldShowRequestPermissionRationale(permission));
  }

  public static void requestLocation(Activity a) {
    if (needsSettings(a, Manifest.permission.ACCESS_FINE_LOCATION)
        || granted(a, Manifest.permission.ACCESS_FINE_LOCATION)) {
      appSettings(a);
      return;
    }
    markRequested(a, Manifest.permission.ACCESS_FINE_LOCATION);
    a.requestPermissions(
        new String[] {
          Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
        },
        LOCATION_REQUEST);
  }

  private static void markRequested(Activity a, String permission) {
    a.getSharedPreferences("access_requests", Context.MODE_PRIVATE)
        .edit()
        .putBoolean(permission, true)
        .apply();
  }

  public static void requestNotifications(Activity a) {
    if (Build.VERSION.SDK_INT >= 33
        && !granted(a, Manifest.permission.POST_NOTIFICATIONS)
        && !needsSettings(a, Manifest.permission.POST_NOTIFICATIONS)) {
      markRequested(a, Manifest.permission.POST_NOTIFICATIONS);
      a.requestPermissions(
          new String[] {Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
    } else {
      var nm = a.getSystemService(NotificationManager.class);
      var channel = nm.getNotificationChannel("simulation");
      Intent intent;
      if (channel != null
          && channel.getImportance() == NotificationManager.IMPORTANCE_NONE
          && nm.areNotificationsEnabled()) {
        intent =
            new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, a.getPackageName())
                .putExtra(Settings.EXTRA_CHANNEL_ID, "simulation");
      } else
        intent =
            new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, a.getPackageName());
      open(a, intent);
    }
  }

  public static String notificationStatus(Context c) {
    var nm = c.getSystemService(NotificationManager.class);
    if ((Build.VERSION.SDK_INT >= 33 && !granted(c, Manifest.permission.POST_NOTIFICATIONS))
        || !nm.areNotificationsEnabled()) return "未允许 · 可选，不影响启动；通知栏停止入口可能不可见";
    var channel = nm.getNotificationChannel("simulation");
    if (channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE)
      return "定位通知渠道已关闭 · 可选，可前往开启停止入口";
    return "已允许 · 可在通知栏查看运行状态并停止";
  }

  public static void appSettings(Activity a) {
    open(
        a,
        new Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:" + a.getPackageName())));
  }

  public static void mockAppSettings(Activity a) {
    Intent intent = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
    intent.putExtra(":settings:fragment_args_key", "mock_location_app");
    android.os.Bundle args = new android.os.Bundle();
    args.putString(":settings:fragment_args_key", "mock_location_app");
    intent.putExtra(":settings:show_fragment_args", args);
    open(a, intent);
  }

  /** Resolve one missing prerequisite per explicit start attempt; never loop on returning. */
  public static boolean resolveMissingForStart(Activity a, boolean requireMock) {
    var state = read(a);
    if (!state.precise()) {
      Toast.makeText(a, "请允许定点使用精确位置，返回后点击开始定位", Toast.LENGTH_LONG).show();
      requestLocation(a);
    } else if (!state.locationEnabled()) {
      Toast.makeText(a, "请打开系统定位，返回后点击开始定位", Toast.LENGTH_LONG).show();
      open(a, new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
    } else if (requireMock && !state.mockSelected()) {
      Toast.makeText(a, "请选择定点为模拟位置应用，返回后点击开始定位", Toast.LENGTH_LONG).show();
      mockAppSettings(a);
    } else {
      return false;
    }
    return true;
  }

  public static void open(Activity a, Intent intent) {
    try {
      a.startActivity(intent);
    } catch (RuntimeException e) {
      try {
        a.startActivity(new Intent(Settings.ACTION_SETTINGS));
      } catch (RuntimeException ignored) {
        Toast.makeText(a, "无法打开系统设置，请手动进入设置处理", Toast.LENGTH_LONG).show();
      }
    }
  }

  public static String moduleText(ModuleState state) {
    return switch (state) {
      case INACTIVE -> "尚未开始 Root 会话 · 启动后再验证模块";
      case WAITING -> "尚未收到模块连接 · 在 LSPosed / Vector 启用定点，勾选目标后重新打开目标 App";
      case CONNECTED -> "模块已连接 · 等待目标实际读取位置";
      case USED -> "模块已报告读取替换坐标 · 请同时核对接收端坐标";
    };
  }
}
