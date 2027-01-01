package dev.nirlvy.locationlab;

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
import java.util.function.Supplier;

/** Serialize FLP operations across service instances. A failed Google operation never stops GPS. */
final class GoogleMockController {
  interface Driver {
    boolean available();

    Task<Void> setMode(boolean enabled);

    Task<Void> setLocation(Coordinate point);

    default Task<Void> setLocation(
        Coordinate point, long wallTime, long elapsedNanos, MockFix.Sample sample) {
      return setLocation(point);
    }
  }

  private static final class PlayServices implements Driver {
    private final Context app;
    private FusedLocationProviderClient client;

    PlayServices(Context app) {
      this.app = app;
    }

    @Override
    public boolean available() {
      if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app)
          != ConnectionResult.SUCCESS) return false;
      if (client == null) client = LocationServices.getFusedLocationProviderClient(app);
      return true;
    }

    @Override
    public Task<Void> setMode(boolean enabled) {
      try {
        return client.setMockMode(enabled);
      } catch (SecurityException revoked) {
        // The system can revoke the mock app-op between the service's check and this call.
        return Tasks.forException(revoked);
      }
    }

    @Override
    public Task<Void> setLocation(Coordinate point) {
      return setLocation(point, 0, 0, null);
    }

    @Override
    public Task<Void> setLocation(
        Coordinate point, long wallTime, long elapsedNanos, MockFix.Sample sample) {
      try {
        long time = wallTime > 0 ? wallTime : System.currentTimeMillis();
        long elapsed = elapsedNanos > 0 ? elapsedNanos : SystemClock.elapsedRealtimeNanos();
        return client.setMockLocation(
            MockFix.create(
                "fused", point, time, elapsed, sample != null ? sample : MockFix.Sample.next()));
      } catch (SecurityException revoked) {
        return Tasks.forException(revoked);
      }
    }
  }

  private record Frame(
      Coordinate point, long wallTime, long elapsedNanos, MockFix.Sample sample) {}

  private static final long SLOW_OPERATION_MS = 15_000;
  private static final long MAX_FRAME_REUSE_NANOS = 1_000_000_000L;
  private static GoogleMockController instance;
  private final Driver driver;
  private final SharedPreferences prefs;
  private boolean desired, enabled, busy;
  private long pendingSince;
  private int accepted;
  private Frame latest;
  private String status, failure = "";

  static GoogleMockController get(Context context) {
    if (instance == null) {
      Context app = context.getApplicationContext();
      instance = new GoogleMockController(app, new PlayServices(app));
    }
    return instance;
  }

  GoogleMockController(Context app, Driver driver) {
    this.driver = driver;
    prefs = app.getSharedPreferences("flp_experiment", Context.MODE_PRIVATE);
    status = needsCleanup() ? "上次 Google 模拟待清理，请点停止" : "启动时自动检查 Google 融合定位";
  }

  boolean needsCleanup() {
    return prefs.getBoolean("dirty", false);
  }

  boolean cleanupInProgress() {
    return !desired && busy;
  }

  private boolean slowOperation() {
    return busy && SystemClock.elapsedRealtime() - pendingSince >= SLOW_OPERATION_MS;
  }

  // Reading status must never cancel, retry or release a pending FLP operation.
  String runningWarning() {
    if (!desired || !slowOperation()) return "";
    return enabled ? "Google 融合定位写入尚未确认" : "Google 融合定位启用尚未确认";
  }

  String status() {
    if (cleanupInProgress()) {
      // A timeout cannot cancel setMockMode(true). Never treat a late result as a clean handoff.
      if (slowOperation()) return "Google 清理尚未确认。若持续无响应，请在系统设置中强行停止定点，重新打开后点停止清理";
      return "正在停止 Google 模拟，等待服务确认…";
    }
    String warning = runningWarning();
    return warning.isEmpty() ? status : warning;
  }

  private boolean available() {
    try {
      if (driver.available()) return true;
      status = "Google 服务不可用";
    } catch (RuntimeException e) {
      status = "Google 服务初始化失败（" + e.getClass().getSimpleName() + "）";
    }
    status += needsCleanup() ? "，请恢复服务和模拟位置授权后点停止清理" : "，使用系统模拟";
    return false;
  }

  void start() {
    // Never queue a new enable behind an in-flight write or stop from an earlier session.
    if (needsCleanup()) throw new IllegalStateException("上次 Google 模拟尚未清理");
    if (!available()) return;
    // A failed commit can still update the in-memory preference. No remote call has run yet.
    if (!prefs.edit().putBoolean("dirty", true).commit()) {
      prefs.edit().remove("dirty").apply();
      status = "无法保存 Google 清理记录，使用系统模拟";
      return;
    }
    failure = "";
    accepted = 0;
    desired = true;
    status = "正在启用 Google 融合定位…";
    complete(
        () -> driver.setMode(true),
        error -> {
          if (!error.isEmpty()) failure = "Google 模拟启用失败 · " + error;
          if (!desired || !error.isEmpty()) {
            stop();
            return;
          }
          enabled = true;
          status = "Google 融合定位已启用，等待写入";
          if (latest != null) {
            Frame f = latest;
            boolean fresh =
                f.elapsedNanos() > 0
                    && SystemClock.elapsedRealtimeNanos() - f.elapsedNanos()
                        <= MAX_FRAME_REUSE_NANOS;
            if (fresh) push(f.point(), f.wallTime(), f.elapsedNanos(), f.sample());
            else push(f.point(), 0, 0, MockFix.Sample.next());
          }
        });
  }

  // The home button can cancel writes before Android delivers the service's STOP intent.
  void cancelWrites() {
    desired = enabled = false;
    latest = null;
  }

  void stop() {
    cancelWrites();
    // An outstanding enable/write must finish first. Its listener will call stop() again.
    if (busy || !needsCleanup() || !available()) return;
    complete(
        () -> driver.setMode(false),
        error -> {
          if (error.isEmpty()) {
            prefs.edit().remove("dirty").apply();
            status = failure.isEmpty() ? "Google 模拟已关闭" : failure + "，已关闭 Google 模拟";
          } else {
            status = "Google 清理失败，请检查服务和模拟位置授权后点停止重试 · " + error;
          }
        });
  }

  // All service events and completion listeners run on the main thread.
  private void complete(Supplier<Task<Void>> request, Consumer<String> completed) {
    busy = true;
    pendingSince = SystemClock.elapsedRealtime();
    Task<Void> operation;
    try {
      operation = request.get();
    } catch (RuntimeException failure) {
      operation = Tasks.forException(failure);
    }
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

  void push(Coordinate point) {
    push(point, 0, 0, null);
  }

  void push(Coordinate point, long wallTime, long elapsedNanos, MockFix.Sample sample) {
    if (!desired) return;
    latest = new Frame(point, wallTime, elapsedNanos, sample);
    if (!enabled || busy) return;
    complete(
        () -> driver.setLocation(point, wallTime, elapsedNanos, sample),
        error -> {
          if (!error.isEmpty()) failure = "Google 写入失败 · " + error;
          if (!desired || !error.isEmpty()) stop();
          else status = "Google 融合定位已接收 " + (++accepted) + " 次";
        });
  }
}
