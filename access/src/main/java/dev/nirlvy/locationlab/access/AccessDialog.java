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
    intro.setText(
        controller ? "按当前模式检查。处理后返回会自动刷新，再点击开始定位。" : "此处检查接收端自身的权限。主 App 的授权需要在主 App 中检查。");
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
          "模拟位置应用 · 无 Root 模式必需",
          () -> {
            boolean selected = AccessChecks.mockAllowed(activity);
            return (selected ? "已选择定点" : "未选择定点")
                + (mockMode.get() ? " · 在开发者选项选择“模拟位置信息应用”" : " · 当前 Root 模式无需此授权；残留模拟资源清理时需要");
          },
          "选择模拟位置应用",
          () -> AccessChecks.mockAppSettings(activity));
      row(
          "通知 · 可选", () -> AccessChecks.notificationStatus(activity),
          "申请 / 设置通知", () -> AccessChecks.requestNotifications(activity));
      row(
          "电池优化 · 可选",
              () ->
                  activity
                          .getSystemService(PowerManager.class)
                          .isIgnoringBatteryOptimizations(activity.getPackageName())
                      ? "标准电池优化已豁免；HyperOS 的额外限制仍需手动检查"
                      : "仍受标准电池优化约束；若后台运行中断，可手动调整",
          "电池优化设置",
              () ->
                  AccessChecks.open(
                      activity, new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)));
    }
    row("Root 模块 / 会话诊断", moduleInfo, controller ? "打开接收端" : "打开定点", openTarget);
    TextView note = ui.text("", 12);
    note.setTextColor(ui.muted);
    note.setLineSpacing(ui.dp(3), 1f);
    note.setText(
        controller
            ? "当前 Root 后端使用 LSPosed / Vector，不直接调用 su，因此没有单独的超级用户授权。\n"
                + "HyperOS 自启动 / 后台限制没有通用查询接口，无法自动判定是否放行。"
            : "isMock=false 只表示该字段为 false；确认替换效果还需要模块报告与坐标一致。接收端仅在前台读取，无需后台定位授权。");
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
