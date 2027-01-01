package dev.nirlvy.locationlab;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.location.Location;
import android.location.LocationManager;
import android.os.SystemClock;
import android.view.View;
import android.widget.Toast;
import dev.nirlvy.locationlab.access.AccessChecks;
import dev.nirlvy.locationlab.access.LocationSources;
import dev.nirlvy.locationlab.access.UiKit;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.DeliveryCheck;
import dev.nirlvy.locationlab.core.LocationMode;
import java.util.Set;
import java.util.TreeSet;

/** A single user-requested read. No listener or location history. */
final class PositionCheck {
  private PositionCheck() {}

  static final String NOTICE =
      "模拟期间，部分手机会提示「正在使用模拟位置 · 定位功能不可用」。这是系统定位服务的提醒。可核对下方结果，再到地图点「我的位置」确认实际显示。";

  private static DeliveryCheck.Result read(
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

  static String result(Activity activity) {
    var prefs = SessionStore.prefs(activity);
    if (!SessionStore.active(activity) || !LocationMode.hasMockOutput(prefs.getString("mode", "")))
      return "当前没有运行系统模拟。";
    var manager = activity.getSystemService(LocationManager.class);
    var target = SessionStore.point(activity);
    var owned = prefs.getStringSet("owned", Set.of());
    if (owned.isEmpty()) return "当前没有可核对的系统通道，请检查模拟位置授权。";
    // Keep the denominator stable even when an initially available provider disappears.
    var sources = new TreeSet<>(prefs.getStringSet("provider_requested", Set.of()));
    if (sources.isEmpty()) sources.addAll(LocationSources.system(manager));
    sources.addAll(owned);
    StringBuilder lines = new StringBuilder();
    int matches = 0;
    for (String source : sources) {
      lines
          .append("\n")
          .append(
              switch (source) {
                case "gps" -> "GPS";
                case "network" -> "网络定位";
                case "fused" -> "融合定位";
                default -> source;
              })
          .append("  ·  ");
      if (!owned.contains(source)) {
        lines.append("未接入");
        continue;
      }
      var outcome = read(manager, source, prefs.getLong("applied", 0), target);
      if (outcome == DeliveryCheck.Result.MATCH) matches++;
      lines.append(
          switch (outcome) {
            case MATCH -> "与模拟位置一致";
            case UNMARKED -> "缺少模拟标记";
            case STALE -> "数据已过期";
            case DEVIATION -> "偏离模拟位置";
            case MISSING -> "暂未读到位置";
          });
    }
    if (!sources.contains("fused")) lines.append("\n融合定位  ·  设备未提供此通道");
    String warning = prefs.getString("provider_warning", "");
    if (!warning.isBlank()) lines.append("\n").append(warning);
    if (prefs.getBoolean("provider_retryable", false))
      lines.append("\n点「重试」重新连接暂时失败的通道，当前测试位置保持不变。");
    return NOTICE
        + "\n\n"
        + owned.size()
        + " / "
        + sources.size()
        + " 个通道已接入，"
        + matches
        + " 个读数一致"
        + lines
        + "\n\n只核对本次已应用的位置。最近 3.5 秒内带模拟标记、误差 1 米以内计为一致。";
  }

  static void show(Activity activity, UiKit ui) {
    var prefs = SessionStore.prefs(activity);
    long started = prefs.getLong("started", 0);
    var dialog =
        ui.dialog()
            .setTitle("核对模拟位置")
            .setMessage(result(activity))
            .setNeutralButton("重试", null)
            .setNegativeButton("关闭", null)
            .setPositiveButton("刷新", null)
            .show();
    var retry = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
    retry.setVisibility(canRetry(activity, started) ? View.VISIBLE : View.GONE);
    Runnable refresh =
        () -> {
          if (!dialog.isShowing() || activity.isDestroyed() || activity.isFinishing()) return;
          if (prefs.getLong("started", 0) != started) {
            dialog.setMessage("定位会话已切换，请重新打开核对页面。");
            retry.setVisibility(View.GONE);
            return;
          }
          dialog.setMessage(result(activity));
          retry.setVisibility(canRetry(activity, started) ? View.VISIBLE : View.GONE);
        };
    retry.setOnClickListener(
        v -> {
          if (!canRetry(activity, started)) {
            refresh.run();
            return;
          }
          if (!AccessChecks.mockAllowed(activity)) {
            Toast.makeText(activity, "请先恢复栖点的模拟位置授权", Toast.LENGTH_SHORT).show();
            return;
          }
          var intent =
              new Intent(activity, LocationSessionService.class)
                  .setAction(LocationSessionService.RETRY)
                  .putExtra("retry_session", started);
          try {
            if (activity.startService(intent) == null) throw new IllegalStateException();
          } catch (IllegalStateException | SecurityException unavailable) {
            Toast.makeText(activity, "无法重试，请检查定位服务与授权", Toast.LENGTH_SHORT).show();
            return;
          }
          retry.setEnabled(false);
          dialog.setMessage("正在重试暂时失败的通道…");
          retry.postDelayed(
              () -> {
                retry.setEnabled(true);
                refresh.run();
              },
              1000);
        });
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> refresh.run());
  }

  private static boolean canRetry(Activity activity, long started) {
    var prefs = SessionStore.prefs(activity);
    return SessionStore.active(activity)
        && LocationMode.hasMockOutput(prefs.getString("mode", ""))
        && started == prefs.getLong("started", 0)
        && prefs.getBoolean("provider_retryable", false);
  }
}
