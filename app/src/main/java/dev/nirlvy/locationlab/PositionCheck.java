package dev.nirlvy.locationlab;

import android.app.Activity;
import android.app.AlertDialog;
import android.location.Location;
import android.location.LocationManager;
import android.os.SystemClock;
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
    var sources = new TreeSet<>(prefs.getStringSet("owned", Set.of()));
    if (sources.isEmpty()) return "当前没有可核对的系统通道，请检查模拟位置授权。";
    StringBuilder lines = new StringBuilder();
    int matches = 0;
    for (String source : sources) {
      var outcome = read(manager, source, prefs.getLong("applied", 0), target);
      if (outcome == DeliveryCheck.Result.MATCH) matches++;
      lines
          .append("\n")
          .append(
              switch (source) {
                case "gps" -> "GPS";
                case "network" -> "网络定位";
                case "fused" -> "融合定位";
                default -> source;
              })
          .append("  ·  ")
          .append(
              switch (outcome) {
                case MATCH -> "与模拟位置一致";
                case UNMARKED -> "缺少模拟标记";
                case STALE -> "数据已过期";
                case DEVIATION -> "偏离模拟位置";
                case MISSING -> "暂未读到位置";
              });
    }
    return NOTICE
        + "\n\n"
        + matches
        + " / "
        + sources.size()
        + " 个通道一致"
        + lines
        + "\n\n只核对本次已应用的位置。最近 3.5 秒内带模拟标记、误差 1 米以内计为一致。";
  }

  static void show(Activity activity, UiKit ui) {
    var dialog =
        ui.dialog()
            .setTitle("核对模拟位置")
            .setMessage(result(activity))
            .setNegativeButton("关闭", null)
            .setPositiveButton("刷新", null)
            .show();
    dialog
        .getButton(AlertDialog.BUTTON_POSITIVE)
        .setOnClickListener(v -> dialog.setMessage(result(activity)));
  }
}
