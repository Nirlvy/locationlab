package dev.nirlvy.locationlab.access;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Refreshed by the host on resume / permission result and while its UI is visible. */
public final class AccessDialog {
  private final Activity activity;
  private final boolean controller;
  private final Supplier<Boolean> mockMode;
  private final Supplier<String> moduleInfo;
  private final Runnable openTarget;
  private final List<Runnable> updates = new ArrayList<>();
  private AlertDialog dialog;
  private LinearLayout content;
  private final UiKit ui;

  public AccessDialog(
      Activity activity,
      boolean controller,
      Supplier<Boolean> mockMode,
      Supplier<String> moduleInfo,
      Runnable openTarget) {
    this.activity = activity;
    this.ui = new UiKit(activity);
    this.controller = controller;
    this.mockMode = mockMode;
    this.moduleInfo = moduleInfo;
    this.openTarget = openTarget;
  }

  public void show() {
    if (dialog != null && dialog.isShowing()) {
      refresh();
      return;
    }
    updates.clear();
    ScrollView scroll = new ScrollView(activity);
    content = new LinearLayout(activity);
    content.setOrientation(LinearLayout.VERTICAL);
    int padding = Math.round(20 * activity.getResources().getDisplayMetrics().density);
    content.setPadding(padding, padding / 2, padding, padding / 2);
    scroll.addView(content);
    TextView intro = ui.text("", 14);
    intro.setTextColor(ui.muted);
    intro.setLineSpacing(ui.dp(3), 1f);
    intro.setText(controller ? "按当前模式检查。处理后返回会自动刷新，再点击开始定位。" : "内置诊断与定点共用位置权限。");
    content.addView(intro);
    row(
        "精确位置 · 必需",
        () -> {
          var s = AccessChecks.read(activity);
          if (s.precise()) return "已允许精确位置";
          String reason = s.approximate() ? "仅允许大致位置，请开启精确位置" : "尚未允许位置权限";
          return reason
              + (AccessChecks.needsSettings(activity, Manifest.permission.ACCESS_FINE_LOCATION)
                  ? "；请前往应用权限设置"
                  : "；点击下方按钮申请");
        },
        "申请 / 设置定位权限",
        () -> AccessChecks.requestLocation(activity));
    row(
        "系统定位开关 · 必需",
        () -> AccessChecks.read(activity).locationEnabled() ? "已开启" : "已关闭，请在系统设置中打开",
        "定位设置",
        () -> AccessChecks.open(activity, new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
    if (controller) {
      row(
          "模拟位置应用 · 无 Root 和 Root 兼容必需",
          () -> {
            boolean selected = AccessChecks.mockAllowed(activity);
            return (selected ? "已选择定点" : "未选择定点")
                + (mockMode.get() ? " · 用于持续输出系统模拟位置" : " · 仅 Root 模块无需此授权，清理残留模拟通道时需要");
          },
          "选择模拟位置应用",
          () -> AccessChecks.mockAppSettings(activity));
      var help = ui.button("找不到模拟位置入口？查看 ADB 方法");
      help.setTextColor(ui.accent);
      help.setTextSize(13);
      help.setBackground(ui.ripple(ui.surface, 12));
      help.setOnClickListener(v -> AccessChecks.mockHelp(activity));
      content.addView(help, new LinearLayout.LayoutParams(-1, -2));
      row(
          "通知 · 可选", () -> AccessChecks.notificationStatus(activity),
          "申请 / 设置通知", () -> AccessChecks.requestNotifications(activity));
    }
    row(
        "电池优化 · 可选",
            () -> {
              boolean restricted =
                  activity
                      .getSystemService(android.app.ActivityManager.class)
                      .isBackgroundRestricted();
              boolean exempt =
                  activity
                      .getSystemService(PowerManager.class)
                      .isIgnoringBatteryOptimizations(activity.getPackageName());
              String power = restricted ? "系统限制后台活动" : (exempt ? "已豁免标准电池优化" : "标准电池优化生效中");
              return power
                  + (controller
                      ? "。切到后台后定位停更，可在应用耗电管理里允许定点后台运行。"
                      : "。限时后台验证若出现回调空档，可在应用耗电管理里检查定点的后台运行设置。");
            },
        "电池优化设置",
            () ->
                AccessChecks.open(
                    activity, new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)));
    if (DebugOptions.enabled(activity))
      row(
          controller ? "定位通道与模块诊断" : "模块与会话诊断",
          moduleInfo,
          controller ? "打开内置诊断" : "返回定点",
          openTarget);
    TextView note = ui.text("", 12);
    note.setTextColor(ui.muted);
    note.setLineSpacing(ui.dp(3), 1f);
    note.setText(
        controller
            ? mockMode.get()
                ? "部分手机在模拟期间会提示「定位功能不可用」。可在首页点「核对模拟位置」查看系统结果，再到地图点「我的位置」核对。"
                : "Root 模式使用 LSPosed / Vector。系统定位通常只需勾选系统框架并重启，独立 SDK 的应用内适配需要额外勾选相应应用，再重开该应用。"
            : "isMock=false 只表示该字段为"
                + " false；确认替换效果还需要模块报告与坐标一致。普通读取在离开界面时结束。限时后台验证从前台手动开启，跟随本次测试停止，无需始终允许定位。");
    note.setPadding(0, padding / 2, 0, padding / 2);
    content.addView(note);
    dialog =
        ui.dialog()
            .setTitle("权限与运行检查")
            .setView(scroll)
            .setPositiveButton("完成", null)
            .setNeutralButton("应用设置", (d, w) -> AccessChecks.appSettings(activity))
            .create();
    dialog.show();
    ui.styleDialog(dialog);
    refresh();
  }

  private void row(String title, Supplier<String> value, String action, Runnable onClick) {
    LinearLayout card = new LinearLayout(activity);
    card.setOrientation(LinearLayout.VERTICAL);
    card.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
    card.setBackground(ui.shape(ui.control, 20));
    LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
    cardParams.topMargin = ui.dp(12);
    content.addView(card, cardParams);
    TextView label = ui.text("", 16), status = ui.text("", 13);
    label.setText(title);
    label.setTextSize(16);
    ui.medium(label);
    label.setPadding(0, 0, 0, ui.dp(8));
    status.setTextSize(13);
    status.setTextColor(ui.muted);
    status.setLineSpacing(ui.dp(3), 1f);
    card.addView(label);
    card.addView(status);
    Button button = ui.button(action);
    button.setTextColor(ui.accent);
    button.setBackground(ui.ripple(ui.tint, 14));
    button.setAllCaps(false);
    button.setText(action);
    button.setOnClickListener(v -> onClick.run());
    LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-1, -2);
    actionParams.topMargin = ui.dp(12);
    card.addView(button, actionParams);
    updates.add(() -> status.setText(value.get()));
  }

  public void refresh() {
    if (dialog != null && dialog.isShowing()) for (Runnable update : updates) update.run();
  }

  public void close() {
    if (dialog != null) dialog.dismiss();
    updates.clear();
  }
}
