package dev.nirlvy.locationlab;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.common.GoogleApiAvailability;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import dev.nirlvy.locationlab.core.Coordinate;
import java.util.function.Consumer;

/** Serialize FLP operations across service instances. A failed Google operation never stops GPS. */
final class GoogleMockController {
  private static GoogleMockController instance;
  private final Application app;
  private final SharedPreferences prefs;
  private FusedLocationProviderClient client;
  private boolean desired, enabled, busy;
  private int accepted;
  private Coordinate latest;
  private String status, failure = "";

  static GoogleMockController get(Context context) {
    if (instance == null)
      instance = new GoogleMockController((Application) context.getApplicationContext());
    return instance;
  }

  private GoogleMockController(Application app) {
    this.app = app;
    prefs = app.getSharedPreferences("flp_experiment", Context.MODE_PRIVATE);
    status = needsCleanup() ? "上次 Google 模拟待清理，请点停止" : "启动时自动检查 Google 融合定位";
  }

  boolean needsCleanup() {
    return prefs.getBoolean("dirty", false);
  }

  String status() {
    return status;
  }

  private boolean available() {
    try {
      if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app)
          == ConnectionResult.SUCCESS) {
        if (client == null) client = LocationServices.getFusedLocationProviderClient(app);
        return true;
      }
      status = "Google 服务不可用";
    } catch (RuntimeException e) {
      status = "Google 服务初始化失败（" + e.getClass().getSimpleName() + "）";
    }
    status += needsCleanup() ? "，待服务恢复后点停止清理" : "，使用系统模拟";
    return false;
  }

  void start() {
    desired = true;
    failure = "";
    accepted = 0;
    reconcile();
  }

  void stop() {
    desired = false;
    latest = null;
    reconcile();
  }

  private Task<Void> setMode(boolean enabled) {
    try {
      return client.setMockMode(enabled);
    } catch (SecurityException denied) {
      return Tasks.forException(denied);
    } catch (RuntimeException failure) {
      return Tasks.forException(failure);
    }
  }

  private Task<Void> setLocation(Coordinate point) {
    try {
      return client.setMockLocation(
          MockFix.create(
              "fused", point, System.currentTimeMillis(), SystemClock.elapsedRealtimeNanos()));
    } catch (SecurityException denied) {
      return Tasks.forException(denied);
    } catch (RuntimeException failure) {
      return Tasks.forException(failure);
    }
  }

  // Main-thread listeners also handle a stop requested during enable or a pending write.
  private void complete(Task<Void> operation, Consumer<String> completed) {
    busy = true;
    operation.addOnCompleteListener(
        task -> {
          busy = false;
          if (task.isSuccessful()) completed.accept("");
          else {
            Exception error = task.getException();
            if (error == null) completed.accept("操作已取消");
            else if (error instanceof SecurityException) completed.accept("请检查模拟位置授权");
            else if (error instanceof ApiException api)
              completed.accept("服务错误 " + api.getStatusCode());
            else completed.accept(error.getClass().getName());
          }
        });
  }

  private void reconcile() {
    if (busy || (!desired && !needsCleanup())) return;
    if (!available()) {
      desired = enabled = false;
      return;
    }
    if ((!desired || !enabled) && needsCleanup()) {
      status = "正在清理 Google 模拟…";
      complete(
          setMode(false),
          error -> {
            enabled = false;
            if (error.isEmpty()) {
              prefs.edit().putBoolean("dirty", false).apply();
              status = failure.isEmpty() ? "Google 模拟已关闭" : failure + "，已关闭 Google 模拟";
              if (desired) reconcile();
            } else {
              desired = false;
              status = "Google 清理失败，请恢复模拟授权后点停止重试 · " + error;
            }
          });
    } else if (desired && !enabled) {
      // Persist the recovery marker before the remote operation can take effect.
      if (!prefs.edit().putBoolean("dirty", true).commit()) {
        desired = false;
        status = "无法保存 Google 清理记录，使用系统模拟";
        return;
      }
      status = "正在启用 Google 融合定位…";
      complete(
          setMode(true),
          error -> {
            enabled = error.isEmpty();
            if (!enabled) {
              desired = false;
              failure = "Google 模拟启用失败 · " + error;
            }
            if (!desired) reconcile();
            else {
              status = "Google 融合定位已启用，等待写入";
              if (latest != null) push(latest);
            }
          });
    }
  }

  void push(Coordinate point) {
    if (!desired) return;
    latest = point;
    if (!enabled || busy) return;
    complete(
        setLocation(point),
        error -> {
          if (error.isEmpty()) status = "Google 融合定位已接收 " + (++accepted) + " 次";
          else {
            desired = false;
            failure = "Google 写入失败 · " + error;
          }
          if (!desired) reconcile();
        });
  }
}
