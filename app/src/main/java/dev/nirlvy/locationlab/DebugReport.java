package dev.nirlvy.locationlab;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.widget.Toast;
import dev.nirlvy.locationlab.access.DebugOptions;
import dev.nirlvy.locationlab.core.LocationMode;
import dev.nirlvy.locationlab.probe.TimedProbeService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Only aggregate reports from the local counters. Never dump preferences or callback logs. */
final class DebugReport {
  static final int EXPORT = 1002;

  private DebugReport() {}

  static void request(Activity activity) {
    if (!DebugOptions.enabled(activity)) return;
    try {
      activity.startActivityForResult(
          new Intent(Intent.ACTION_CREATE_DOCUMENT)
              .addCategory(Intent.CATEGORY_OPENABLE)
              .setType("text/plain")
              .putExtra(Intent.EXTRA_TITLE, "LocationLab-" + BuildConfig.VERSION_NAME + ".txt"),
          EXPORT);
    } catch (ActivityNotFoundException | SecurityException unavailable) {
      Toast.makeText(activity, "系统未提供文件保存入口", Toast.LENGTH_SHORT).show();
    }
  }

  static String summary(Context context) {
    if (!DebugOptions.enabled(context)) return "";
    var prefs = SessionStore.prefs(context);
    var trial = SessionStore.trial;
    String report =
        trial == null
            ? prefs.getString(CompatibilityTrial.REPORT, "")
            : CompatibilityTrial.describe(context, trial, SystemClock.elapsedRealtime());
    String probe = TimedProbeService.report(context);
    var mode = LocationMode.from(prefs.getString("mode", ""));
    return "定点 "
        + BuildConfig.VERSION_NAME
        + "\n最近会话模式 "
        + (mode == null ? "暂无记录" : mode.id)
        + "\n系统定时受理 "
        + prefs.getLong("periodic_count", 0)
        + "\n应用回调 "
        + prefs.getLong("hook_callbacks", 0)
        + "\n兼容性测试\n"
        + (report.isBlank() ? "暂无统计" : report)
        + "\n内置回调验证\n"
        + (probe.isBlank() ? "暂无统计" : probe)
        + "\n";
  }

  static void save(Activity activity, Uri uri) {
    if (!DebugOptions.enabled(activity) || !"content".equals(uri.getScheme())) return;
    String text = summary(activity);
    new Thread(
            () -> {
              boolean success = false;
              try (var stream = activity.getContentResolver().openOutputStream(uri, "wt")) {
                if (stream == null) throw new IOException("Cannot open document");
                if (!DebugOptions.enabled(activity)) return;
                stream.write(text.getBytes(StandardCharsets.UTF_8));
                success = true;
              } catch (IOException | RuntimeException failure) {
                success = false;
              }
              String message = success ? "已保存诊断统计" : "保存失败，请重新选择文件位置";
              activity.runOnUiThread(
                  () -> {
                    if (!activity.isDestroyed() && DebugOptions.enabled(activity))
                      Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
                  });
            },
            "SaveDiagnosticSummary")
        .start();
  }
}
