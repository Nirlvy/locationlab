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
  private static final String DENIALS = "access_denials";
  public static final int LOCATION_REQUEST = 701,
      NOTIFICATION_REQUEST = 702,
      MOCK_SETTINGS_REQUEST = 703;

  private AccessChecks() {}

  public static boolean granted(Context c, String permission) {
    return c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
  }

  public static boolean mockAllowed(Context c) {
    try {
      AppOpsManager ops = c.getSystemService(AppOpsManager.class);
      int result =
          Build.VERSION.SDK_INT >= 29
              ? ops.unsafeCheckOpNoThrow(
                  "android:mock_location", android.os.Process.myUid(), c.getPackageName())
              : ops.checkOpNoThrow(
                  "android:mock_location", android.os.Process.myUid(), c.getPackageName());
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
        a.getSharedPreferences(DENIALS, Context.MODE_PRIVATE).getBoolean(permission, false),
        a.shouldShowRequestPermissionRationale(permission));
  }

  public static void requestLocation(Activity a) {
    if (needsSettings(a, Manifest.permission.ACCESS_FINE_LOCATION)
        || granted(a, Manifest.permission.ACCESS_FINE_LOCATION)) {
      appSettings(a);
      return;
    }
    a.requestPermissions(
        new String[] {
          Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
        },
        LOCATION_REQUEST);
  }

  // Previous releases stored "ever requested", which cannot distinguish a refusal
  // from a one-time grant. Only remember explicit denials from completed requests.
  public static void recordResult(Activity a, String[] permissions, int[] results) {
    var edit = a.getSharedPreferences(DENIALS, Context.MODE_PRIVATE).edit();
    for (int i = 0; i < Math.min(permissions.length, results.length); i++) {
      if (results[i] == PackageManager.PERMISSION_DENIED) edit.putBoolean(permissions[i], true);
      else edit.remove(permissions[i]);
    }
    edit.apply();
  }

  public static void refreshGrants(Activity a) {
    var denials = a.getSharedPreferences(DENIALS, Context.MODE_PRIVATE);
    for (String permission : denials.getAll().keySet()) {
      if (granted(a, permission)) denials.edit().remove(permission).apply();
    }
  }

  public static void requestNotifications(Activity a) {
    if (Build.VERSION.SDK_INT >= 33
        && !granted(a, Manifest.permission.POST_NOTIFICATIONS)
        && !needsSettings(a, Manifest.permission.POST_NOTIFICATIONS)) {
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
    try {
      a.startActivityForResult(intent, MOCK_SETTINGS_REQUEST);
    } catch (RuntimeException noDeveloperScreen) {
      mockHelp(a);
    }
  }

  public static void mockHelp(Activity activity) {
    UiKit ui = new UiKit(activity);
    var panel = new android.widget.LinearLayout(activity);
    panel.setOrientation(android.widget.LinearLayout.VERTICAL);
    panel.setPadding(ui.dp(20), ui.dp(6), ui.dp(20), ui.dp(4));
    var scroll = new android.widget.ScrollView(activity);
    scroll.addView(panel);
    var note =
        ui.text(
            "先打开开发者选项，搜索“模拟位置”或“模拟位置信息应用”，选择定点。\n\n"
                + "若系统没有入口，可在自己的设备上开启 USB 调试，连接并授权可信电脑，在电脑的 ADB 终端执行授权命令，再查询结果。"
                + "显示 allow 后返回定点，再点开始定位。",
            14);
    note.setTextColor(ui.muted);
    note.setLineSpacing(ui.dp(3), 1);
    panel.addView(note);
    int user = android.os.Process.myUid() / 100000;
    String target = " --user " + user + " " + activity.getPackageName() + " android:mock_location";
    command(activity, ui, panel, "授权", "adb shell appops set" + target + " allow");
    command(activity, ui, panel, "查询", "adb shell appops get" + target);
    command(activity, ui, panel, "停止模拟并清理后撤销", "adb shell appops set" + target + " deny");
    var hint = ui.text("命令只针对当前用户的定点。厂商或单位策略可能限制 ADB 授权。若命令被拒绝，请先确认设备管理策略。用完可关闭 USB 调试。", 12);
    hint.setTextColor(ui.muted);
    hint.setPadding(0, ui.dp(14), 0, 0);
    panel.addView(hint);
    ui.dialog()
        .setTitle("找不到模拟位置入口？")
        .setView(scroll)
        .setNegativeButton("关闭", null)
        .setPositiveButton(
            "检查授权",
            (d, w) ->
                Toast.makeText(
                        activity,
                        mockAllowed(activity) ? "已授权，返回后可开始定位" : "系统尚未允许定点模拟位置",
                        Toast.LENGTH_LONG)
                    .show())
        .show();
  }

  private static void command(
      Activity activity, UiKit ui, android.widget.LinearLayout panel, String label, String value) {
    var row = new android.widget.LinearLayout(activity);
    row.setGravity(android.view.Gravity.CENTER_VERTICAL);
    var text = ui.text(label, 13);
    ui.medium(text);
    row.addView(text, new android.widget.LinearLayout.LayoutParams(0, -2, 1));
    var copy = ui.button("复制");
    copy.setTextColor(ui.accent);
    copy.setTextSize(13);
    copy.setBackground(ui.ripple(ui.surface, 12));
    copy.setContentDescription("复制" + label + "命令");
    copy.setOnClickListener(
        v -> {
          activity
              .getSystemService(android.content.ClipboardManager.class)
              .setPrimaryClip(android.content.ClipData.newPlainText(label, value));
          if (Build.VERSION.SDK_INT < 33)
            Toast.makeText(activity, "命令已复制", Toast.LENGTH_SHORT).show();
        });
    row.addView(copy);
    panel.addView(row);
    var code = ui.text(value, 12);
    code.setTextIsSelectable(true);
    code.setTypeface(android.graphics.Typeface.MONOSPACE);
    code.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8));
    code.setBackground(ui.shape(ui.control, 12));
    panel.addView(code);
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
      case WAITING -> "尚未收到应用端报告。使用系统定位时，先检查系统框架是否连接";
      case CONNECTED -> "模块已连接 · 等待目标实际读取位置";
      case USED -> "模块已报告读取替换坐标 · 请在目标应用确认位置";
    };
  }
}
