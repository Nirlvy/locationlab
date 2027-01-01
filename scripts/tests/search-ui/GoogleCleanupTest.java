package dev.nirlvy.locationlab;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.AppOpsManager;
import android.app.Application;
import android.content.Intent;
import android.location.LocationManager;
import android.os.Looper;
import android.os.SystemClock;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.LocationMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 35})
public class GoogleCleanupTest {
  private final Coordinate point = new Coordinate(31, 111);
  private final Fake driver = new Fake();
  private Application app;
  private GoogleMockController google;

  @Before
  public void setUp() {
    app = RuntimeEnvironment.getApplication();
    google = new GoogleMockController(app, driver);
  }

  private final class Fake implements GoogleMockController.Driver {
    final List<String> calls = new ArrayList<>();
    TaskCompletionSource<Void> pending;
    boolean available = true, denyClose;
    int checks;

    public boolean available() {
      checks++;
      return available;
    }

    public Task<Void> setMode(boolean enabled) {
      if (!enabled && denyClose) throw new SecurityException();
      return begin(enabled ? "enable" : "disable");
    }

    public Task<Void> setLocation(Coordinate location) {
      assertEquals(point, location);
      return begin("write");
    }

    private Task<Void> begin(String call) {
      assertTrue(google.needsCleanup());
      assertNull("FLP requests must not overlap", pending);
      calls.add(call);
      pending = new TaskCompletionSource<>();
      return pending.getTask();
    }

    void finish(Exception error) {
      var task = pending;
      pending = null;
      if (error == null) task.setResult(null);
      else task.setException(error);
      shadowOf(Looper.getMainLooper()).idle();
    }
  }

  @Test
  public void noPlayServicesAndNoMarkerDoesNotRequireCleanup() {
    driver.available = false;
    google.stop();
    assertEquals(0, driver.checks);
    google.start();
    google.push(point);
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(16));
    assertTrue(google.runningWarning().isEmpty());
    assertTrue(google.status().contains("服务不可用"));
    google.stop();
    assertEquals(1, driver.checks);
    assertTrue(driver.calls.isEmpty());
    assertFalse(google.needsCleanup());
    assertFalse(google.cleanupInProgress());
  }

  @Test
  public void slowOperationsWarnIndependentlyAndRecoverWithoutRetries() {
    var clock = shadowOf(Looper.getMainLooper());
    google.start();
    google.push(point);
    clock.idleFor(Duration.ofMillis(14_999));
    assertTrue(google.runningWarning().isEmpty());
    clock.idleFor(Duration.ofMillis(1));
    assertTrue(google.runningWarning().contains("启用尚未确认"));
    assertEquals(google.runningWarning(), google.status());
    google.push(point);
    assertTrue(google.needsCleanup());
    assertEquals(List.of("enable"), driver.calls);

    driver.finish(null);
    assertEquals(List.of("enable", "write"), driver.calls);
    clock.idleFor(Duration.ofMillis(14_999));
    assertTrue(google.runningWarning().isEmpty());
    clock.idleFor(Duration.ofMillis(1));
    assertTrue(google.runningWarning().contains("写入尚未确认"));
    assertEquals(google.runningWarning(), google.status());
    google.push(point);
    assertTrue(google.needsCleanup());
    driver.finish(null);
    clock.idleFor(Duration.ofSeconds(16));
    assertTrue(google.runningWarning().isEmpty());
    assertTrue(google.status().contains("已接收 1 次"));
    assertEquals(List.of("enable", "write"), driver.calls);
    google.stop();
    driver.finish(null);
    assertFalse(google.needsCleanup());
  }

  @Test
  public void cancelDuringSlowWriteKeepsCleanupPendingUntilDisableCompletes() {
    google.start();
    driver.finish(null);
    google.push(point);
    driver.finish(null);
    google.push(point);
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(16));
    assertTrue(google.status().contains("写入尚未确认"));
    google.cancelWrites();
    assertTrue(google.runningWarning().isEmpty());
    assertTrue(google.cleanupInProgress());
    assertTrue(google.status().contains("清理尚未确认"));
    google.push(point);
    assertTrue(google.needsCleanup());
    assertEquals(List.of("enable", "write", "write"), driver.calls);
    driver.finish(null);
    google.stop();
    assertTrue(google.needsCleanup());
    assertTrue(google.cleanupInProgress());
    assertTrue(google.runningWarning().isEmpty());
    assertEquals(List.of("enable", "write", "write", "disable"), driver.calls);
    driver.finish(null);
    assertFalse(google.needsCleanup());
    assertFalse(google.cleanupInProgress());
  }

  @Test
  public void lateEnableAfterStopNeverWritesOrQueuesANewSession() {
    google.start();
    google.push(point);
    assertFalse(google.cleanupInProgress());
    google.stop();
    google.stop();
    assertTrue(google.cleanupInProgress());
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(16));
    assertTrue(google.status().contains("尚未确认"));
    assertThrows(IllegalStateException.class, google::start);
    assertEquals(List.of("enable"), driver.calls);
    driver.finish(null);
    google.stop();
    assertTrue(google.cleanupInProgress());
    assertThrows(IllegalStateException.class, google::start);
    driver.finish(null);
    assertEquals(List.of("enable", "disable"), driver.calls);
    assertFalse(google.needsCleanup());
    assertFalse(google.cleanupInProgress());
  }

  @Test
  public void stopWaitsForWriteAndFailedDisableCanBeRetried() {
    google.start();
    google.push(point);
    driver.finish(null);
    google.stop();
    google.push(point);
    assertEquals(List.of("enable", "write"), driver.calls);
    driver.finish(null);
    driver.finish(new SecurityException());
    assertFalse(google.cleanupInProgress());
    assertTrue(google.needsCleanup());
    assertTrue(google.status().contains("停止重试"));
    google.stop();
    driver.finish(null);
    google.stop();
    assertEquals(List.of("enable", "write", "disable", "disable"), driver.calls);
    assertFalse(google.needsCleanup());
  }

  @Test
  public void restartWhilePlayServicesUnavailableRetainsMarkerUntilConfirmed() {
    google.start();
    driver.finish(null);
    google = new GoogleMockController(app, driver);
    driver.available = false;
    google.stop();
    assertTrue(google.status().contains("恢复服务"));
    assertThrows(IllegalStateException.class, google::start);
    driver.available = true;
    driver.denyClose = true;
    google.stop();
    shadowOf(Looper.getMainLooper()).idle();
    assertTrue(google.needsCleanup());
    assertFalse(google.cleanupInProgress());
    driver.denyClose = false;
    google.stop();
    driver.finish(null);
    assertFalse(new GoogleMockController(app, driver).needsCleanup());
    assertEquals(List.of("enable", "disable"), driver.calls);
  }

  @Test
  public void failedWriteRequestsOneCleanupWithoutAutomaticReenable() {
    google.start();
    driver.finish(null);
    google.push(point);
    driver.finish(new IllegalStateException());
    assertTrue(google.cleanupInProgress());
    driver.finish(null);
    google.push(point);
    assertTrue(google.status().contains("写入失败"));
    assertEquals(List.of("enable", "write", "disable"), driver.calls);
    assertFalse(google.needsCleanup());
  }

  @Test
  public void delayedEnableReusesFreshFrameTimestampsAndRefreshesStaleOnes() {
    var clock = shadowOf(Looper.getMainLooper());
    var recorded = new ArrayList<Long>();
    var custom =
        new GoogleMockController(
            app,
            new GoogleMockController.Driver() {
              TaskCompletionSource<Void> pending;

              public boolean available() {
                return true;
              }

              public Task<Void> setMode(boolean enabled) {
                if (!enabled) return com.google.android.gms.tasks.Tasks.forResult(null);
                pending = new TaskCompletionSource<>();
                driver.pending = pending;
                return pending.getTask();
              }

              public Task<Void> setLocation(Coordinate location) {
                throw new AssertionError("Should invoke four-arg setLocation");
              }

              @Override
              public Task<Void> setLocation(
                  Coordinate location, long wallTime, long elapsedNanos, MockFix.Sample sample) {
                recorded.add(elapsedNanos);
                return com.google.android.gms.tasks.Tasks.forResult(null);
              }
            });
    custom.start();
    long t1 = SystemClock.elapsedRealtimeNanos();
    custom.push(point, System.currentTimeMillis(), t1, MockFix.Sample.next());
    clock.idleFor(Duration.ofMillis(200));
    driver.finish(null);
    assertEquals(List.of(t1), recorded);
    custom.stop();
    clock.idle();

    recorded.clear();
    custom.start();
    long t2 = SystemClock.elapsedRealtimeNanos();
    custom.push(point, System.currentTimeMillis(), t2, MockFix.Sample.next());
    clock.idleFor(Duration.ofSeconds(2));
    driver.finish(null);
    assertEquals(List.of(0L), recorded);
    custom.stop();
    clock.idle();
  }

  @Test
  public void serviceWaitsForConfirmedShutdownBeforeStartingEitherMode() {
    shadowOf(app)
        .grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);
    shadowOf(app.getSystemService(AppOpsManager.class))
        .setMode(
            AppOpsManager.OPSTR_MOCK_LOCATION,
            android.os.Process.myUid(),
            app.getPackageName(),
            AppOpsManager.MODE_ALLOWED);
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
    google.start();
    driver.finish(null);
    google.stop();
    var previous = GoogleMockController.get(app);
    ReflectionHelpers.setStaticField(GoogleMockController.class, "instance", google);
    try {
      checkStart(LocationMode.ROOT, false);
      checkStart(LocationMode.MOCK, false);
      assertTrue(google.needsCleanup());
      assertEquals(List.of("enable", "disable"), driver.calls);
      driver.finish(null);
      assertFalse(SessionStore.running());
      checkStart(LocationMode.ROOT, true);
      assertEquals(List.of("enable", "disable"), driver.calls);
    } finally {
      ReflectionHelpers.setStaticField(GoogleMockController.class, "instance", previous);
    }
  }

  private void checkStart(LocationMode mode, boolean expected) {
    var ctrl = Robolectric.buildService(LocationSessionService.class).create();
    try {
      var service = ctrl.get();
      shadowOf(service.getSystemService(LocationManager.class)).setLocationEnabled(true);
      SessionStore.modules.system(SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, 1, true);
      Intent command = LocationSessionService.applyIntent(service, point, mode);
      service.onStartCommand(command, 0, 1);
      assertEquals(expected, SessionStore.running());
      assertEquals(expected, SessionStore.active(service));
      assertTrue(SessionStore.prefs(service).getStringSet("owned", Set.of()).isEmpty());
    } finally {
      ctrl.destroy();
    }
  }
}
