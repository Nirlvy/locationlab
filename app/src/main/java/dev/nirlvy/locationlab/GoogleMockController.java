package dev.nirlvy.locationlab;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import com.google.android.gms.common.GoogleApiAvailability;
import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import dev.nirlvy.locationlab.core.Coordinate;

/** Main-thread singleton: serialize enable, push and cleanup across service instances. */
final class GoogleMockController {
  private static GoogleMockController instance;
  private final FusedLocationProviderClient client;
  private final SharedPreferences prefs;
  private final Context context;
  private boolean desired, enabled, busy;
  private int accepted;

  static GoogleMockController get(Context context) {
    if (instance == null) instance = new GoogleMockController(context.getApplicationContext());
    return instance;
  }

  private GoogleMockController(Context context) {
    this.context = context;
    client = LocationServices.getFusedLocationProviderClient(context);
    prefs = context.getSharedPreferences("flp_experiment", Context.MODE_PRIVATE);
  }

  private com.google.android.gms.tasks.Task<Void> setMode(boolean value) {
    try {
      return client.setMockMode(value);
    } catch (SecurityException | IllegalStateException e) {
      return com.google.android.gms.tasks.Tasks.forException(e);
    }
  }

  private com.google.android.gms.tasks.Task<Void> setLocation(android.location.Location value) {
    try {
      return client.setMockLocation(value);
    } catch (SecurityException | IllegalStateException e) {
      return com.google.android.gms.tasks.Tasks.forException(e);
    }
  }

  void start() {
    desired = true;
    accepted = 0;
    reconcile();
  }

  void stop() {
    desired = false;
    reconcile();
  }

  private void report(String status) {
    prefs
        .edit()
        .putString("status", status)
        .putBoolean("enabled", enabled)
        .putInt("accepted", accepted)
        .apply();
  }

  private void reconcile() {
    if (busy) return;
    if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
        != ConnectionResult.SUCCESS) {
      enabled = false;
      report("Google 服务不可用，使用系统模拟定位");
      return;
    }
    // Recover a previously interrupted process before allowing a new enable.
    if ((!desired || !enabled) && prefs.getBoolean("dirty", false)) {
      busy = true;
      report("正在清理 Google 模拟…");
      setMode(false)
          .addOnCompleteListener(
              task -> {
                busy = false;
                enabled = false;
                if (task.isSuccessful()) {
                  prefs.edit().putBoolean("dirty", false).commit();
                  report("Google 模拟已清理");
                  if (desired) reconcile();
                } else {
                  desired = false;
                  report("清理失败，请恢复模拟位置授权后点击清理：" + task.getException());
                }
              });
    } else if (desired && !enabled) {
      busy = true;
      prefs.edit().putBoolean("dirty", true).commit();
      report("正在启用 Google 融合定位…");
      setMode(true)
          .addOnCompleteListener(
              task -> {
                busy = false;
                enabled = task.isSuccessful();
                if (!enabled) desired = false;
                report(enabled ? "Google 融合定位已启用" : "启用失败：" + task.getException());
                if (!desired) reconcile();
              });
    }
  }

  void push(Coordinate point) {
    if (!desired || !enabled || busy) return;
    busy = true;
    setLocation(
            MockFix.create(
                "fused", point, System.currentTimeMillis(), SystemClock.elapsedRealtimeNanos()))
        .addOnCompleteListener(
            task -> {
              busy = false;
              if (task.isSuccessful()) report("Google 融合定位已接收 " + (++accepted) + " 次");
              else {
                desired = false;
                report("写入失败：" + task.getException());
              }
              if (!desired) reconcile();
            });
  }
}
