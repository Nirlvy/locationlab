package dev.nirlvy.locationlab;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.location.Location;
import android.location.LocationManager;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;
import com.google.android.gms.tasks.Tasks;
import dev.nirlvy.locationlab.access.UiKit;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.LocationMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 35})
public class ProviderRecoveryTest {
  private static final Coordinate TARGET = new Coordinate(31, 111);
  private static final Set<String> ALL = Set.of("gps", "network", "fused");
  private static final Set<String> TWO = Set.of("gps", "network");

  private void start(Activity activity) {
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
    shadowOf(activity.getSystemService(LocationManager.class)).setLocationEnabled(true);
    SessionStore.update(activity, TARGET, LocationMode.MOCK, false);
    SessionStore.prefs(activity)
        .edit()
        .putStringSet("provider_requested", ALL)
        .putStringSet("owned", TWO)
        .putBoolean("provider_retryable", true)
        .apply();
  }

  @After
  public void stop() {
    SessionStore.stop(RuntimeEnvironment.getApplication(), "");
  }

  private static ServiceController<LocationSessionService> serviceWith(
      MockProvidersTest.Fake driver) {
    var app = RuntimeEnvironment.getApplication();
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
    var ctrl = Robolectric.buildService(LocationSessionService.class).create();
    var service = ctrl.get();
    var manager = shadowOf(service.getSystemService(LocationManager.class));
    manager.setLocationEnabled(true);
    manager.removeProvider("fused");
    ReflectionHelpers.setField(service, "providers", new MockProviders(driver, driver.record));
    return ctrl;
  }

  private static Intent apply(LocationSessionService service) {
    return LocationSessionService.applyIntent(service, TARGET, LocationMode.MOCK);
  }

  private static PendingIntent notificationStop(LocationSessionService service) {
    var notice = shadowOf(service).getLastForegroundNotification();
    assertNotNull(notice);
    assertEquals("停止", notice.actions[0].title.toString());
    return notice.actions[0].actionIntent;
  }

  @Test
  public void notificationSurvivesPointChangesButOldStopsCannotEndTheNextSession() {
    var driver = new MockProvidersTest.Fake();
    var ctrl = serviceWith(driver);
    var service = ctrl.get();
    try {
      service.onStartCommand(apply(service), 0, 1);
      var firstAction = notificationStop(service);
      Intent oldNotification = new Intent(shadowOf(firstAction).getSavedIntent());
      var oldHomeStop = LocationSessionService.stopIntent(service);
      service.onStartCommand(apply(service).putExtra("lat", 32d), 0, 2);
      assertEquals(new Coordinate(32, 111), SessionStore.point(service));
      service.onStartCommand(oldNotification, 0, 3);
      assertFalse(SessionStore.running());
      assertTrue(driver.record.isEmpty());
      assertTrue(shadowOf(service).isForegroundStopped());

      service.onStartCommand(apply(service), 0, 4);
      var current = shadowOf(notificationStop(service)).getSavedIntent();
      assertFalse(oldNotification.filterEquals(current));
      assertTrue(oldNotification.filterEquals(shadowOf(firstAction).getSavedIntent()));
      driver.sent.clear();
      service.onStartCommand(oldNotification, 0, 5);
      service.onStartCommand(oldHomeStop, 0, 6);
      service.onStartCommand(new Intent(LocationSessionService.STOP), 0, 7);
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
      assertTrue(SessionStore.active(service));
      assertEquals(TWO, driver.installed);
      assertFalse(driver.sent.isEmpty());

      service.onStartCommand(current, 0, 8);
      driver.sent.clear();
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
      assertFalse(SessionStore.running());
      assertTrue(driver.sent.isEmpty());
      assertTrue(driver.installed.isEmpty());
      assertTrue(driver.record.isEmpty());
    } finally {
      ctrl.destroy();
    }
  }

  @Test
  public void notificationStopAfterRevocationRetainsOwnershipUntilExplicitCleanup() {
    var driver = new MockProvidersTest.Fake();
    var ctrl = serviceWith(driver);
    var service = ctrl.get();
    try {
      service.onStartCommand(apply(service), 0, 1);
      var stop = shadowOf(notificationStop(service)).getSavedIntent();
      var ops = shadowOf(service.getSystemService(AppOpsManager.class));
      String op = AppOpsManager.OPSTR_MOCK_LOCATION;
      int uid = android.os.Process.myUid();
      ops.setMode(op, uid, service.getPackageName(), AppOpsManager.MODE_IGNORED);
      driver.allowed = false;
      service.onStartCommand(stop, 0, 2);
      assertFalse(SessionStore.running());
      assertEquals(TWO, driver.record);
      var prefs = SessionStore.prefs(service);
      assertTrue(prefs.getString("error", "").contains("恢复定点的模拟位置授权"));

      ops.setMode(op, uid, service.getPackageName(), AppOpsManager.MODE_ALLOWED);
      driver.allowed = true;
      service.onStartCommand(LocationSessionService.stopIntent(service), 0, 3);
      assertTrue(driver.record.isEmpty());
      assertTrue(driver.installed.isEmpty());
      assertTrue(prefs.getString("error", "").isEmpty());
      assertFalse(SessionStore.running());
    } finally {
      ctrl.destroy();
    }
  }

  @Test
  public void taskRemovalHandlesLateGoogleEnableAndPartialProviderCleanup() {
    var driver = new MockProvidersTest.Fake();
    var ctrl = serviceWith(driver);
    var service = ctrl.get();
    var pending = new TaskCompletionSource<Void>();
    List<String> calls = new ArrayList<>();
    var google =
        new GoogleMockController(
            service.getApplication(),
            new GoogleMockController.Driver() {
              public boolean available() {
                return true;
              }

              public Task<Void> setMode(boolean enabled) {
                calls.add(enabled ? "enable" : "disable");
                return enabled ? pending.getTask() : Tasks.forResult(null);
              }

              public Task<Void> setLocation(Coordinate point) {
                calls.add("write");
                return Tasks.forResult(null);
              }
            });
    ReflectionHelpers.setField(service, "google", google);
    service.onStartCommand(apply(service), 0, 1);
    assertEquals(List.of("enable"), calls);
    assertEquals(TWO, driver.record);
    driver.sent.clear();
    driver.failRemove.add("network");
    // stopWithTask=true triggers destruction directly, without onTaskRemoved or an explicit STOP.
    ctrl.destroy();
    assertFalse(SessionStore.running());
    assertTrue(shadowOf(service).isForegroundStopped());
    assertEquals(Set.of("network"), driver.record);
    assertTrue(SessionStore.prefs(service).getString("error", "").contains("未能清理"));
    assertTrue(google.needsCleanup());
    pending.setResult(null);
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
    assertTrue(driver.sent.isEmpty());
    assertEquals(List.of("enable", "disable"), calls);
    assertFalse(google.needsCleanup());

    driver.failRemove.clear();
    var retry = serviceWith(driver);
    try {
      var recreated = retry.get();
      recreated.onStartCommand(LocationSessionService.stopIntent(recreated), 0, 1);
      assertTrue(driver.record.isEmpty());
      assertTrue(driver.installed.isEmpty());
      assertFalse(SessionStore.running());
    } finally {
      retry.destroy();
    }
  }

  @Test
  public void duplicateStartCannotReactivateARevokedSessionBeforeOrAfterStopArrives() {
    var driver = new MockProvidersTest.Fake();
    var ctrl = serviceWith(driver);
    var service = ctrl.get();
    try {
      Intent first = apply(service);
      service.onStartCommand(first, 0, 1);
      assertTrue(SessionStore.active(service));
      var stop = LocationSessionService.stopIntent(service);
      SessionStore.stop(service, "");
      driver.sent.clear();
      service.onStartCommand(first, 0, 2);
      service.onStartCommand(apply(service), 0, 3);
      assertFalse(SessionStore.running());
      assertTrue(driver.sent.isEmpty());
      service.onStartCommand(stop, 0, 4);
      service.onStartCommand(first, 0, 5);
      assertFalse(SessionStore.running());
      assertTrue(driver.sent.isEmpty());
      assertTrue(driver.installed.isEmpty());
      assertTrue(driver.record.isEmpty());
      service.onStartCommand(apply(service), 0, 6);
      assertTrue(SessionStore.active(service));
      service.onStartCommand(new Intent(first).putExtra("lat", 29d), 0, 7);
      assertEquals(TARGET, SessionStore.point(service));
    } finally {
      ctrl.destroy();
    }
  }

  @Test
  public void serviceCoalescesRetryAndRestoresMissingChannelOnLaterPointChange() {
    var driver = new MockProvidersTest.Fake();
    driver.busy.add("network");
    var ctrl = serviceWith(driver);
    var service = ctrl.get();
    var looper = shadowOf(Looper.getMainLooper());
    try {
      var apply = apply(service);
      service.onStartCommand(apply, 0, 1);
      var prefs = SessionStore.prefs(service);
      assertTrue(prefs.getString("error", ""), SessionStore.active(service));
      assertEquals(TWO, prefs.getStringSet("provider_requested", Set.of()));
      assertTrue(prefs.getBoolean("provider_retryable", false));
      long started = prefs.getLong("started", 0);
      driver.attempts.clear();
      var retry =
          new Intent(service, LocationSessionService.class)
              .setAction(LocationSessionService.RETRY)
              .putExtra("retry_session", started - 1);
      service.onStartCommand(retry, 0, 2);
      looper.idleFor(Duration.ofSeconds(6));
      assertTrue(driver.attempts.isEmpty());
      retry.putExtra("retry_session", started);
      service.onStartCommand(retry, 0, 3);
      service.onStartCommand(retry, 0, 4);
      looper.idleFor(Duration.ofSeconds(2));
      assertEquals(List.of("network"), driver.attempts);
      assertEquals(TARGET, SessionStore.point(service));
      driver.busy.clear();
      service.onStartCommand(apply(service).putExtra("lat", 30d), 0, 5);
      assertEquals(List.of("network", "network"), driver.attempts);
      assertEquals(TWO, driver.record);
      assertEquals(started, prefs.getLong("started", -1));
      assertEquals(new Coordinate(30, 111), SessionStore.point(service));
      assertFalse(prefs.getBoolean("provider_retryable", true));
      assertTrue(prefs.getString("provider_warning", "").isEmpty());
      service.onStartCommand(LocationSessionService.stopIntent(service), 0, 6);
      service.onStartCommand(retry, 0, 7);
      looper.idleFor(Duration.ofSeconds(1));
      assertFalse(SessionStore.running());
      assertTrue(driver.record.isEmpty());
      assertTrue(driver.installed.isEmpty());
    } finally {
      ctrl.destroy();
    }
  }

  @Test
  @Config(sdk = 35)
  public void denominatorIncludesMissingChannelButItsCachedLocationIsNotCounted() {
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var activity = ctrl.get();
      start(activity);
      var manager = shadowOf(activity.getSystemService(LocationManager.class));
      for (String source : ALL) {
        var fix = new Location(source);
        fix.setLatitude(TARGET.latitude());
        fix.setLongitude(TARGET.longitude());
        fix.setAccuracy(5f);
        fix.setTime(System.currentTimeMillis());
        fix.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
        fix.setMock(true);
        manager.simulateLocation(fix);
      }
      String partial = PositionCheck.result(activity);
      assertTrue(partial, partial.contains("2 / 3 个通道已接入，2 个读数一致"));
      assertTrue(partial, partial.contains("融合定位  ·  未接入"));
      SessionStore.prefs(activity)
          .edit()
          .putStringSet("owned", ALL)
          .putBoolean("provider_retryable", false)
          .apply();
      String complete = PositionCheck.result(activity);
      assertTrue(complete, complete.contains("3 / 3 个通道已接入，3 个读数一致"));
      assertFalse(complete.contains("重试"));
    }
  }

  @Test
  public void unprovidedFusedSourceDoesNotCountAsAFailureOrOfferRetry() {
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var activity = ctrl.get();
      start(activity);
      SessionStore.prefs(activity)
          .edit()
          .putStringSet("provider_requested", TWO)
          .putBoolean("provider_retryable", false)
          .apply();
      String summary = PositionCheck.result(activity);
      assertTrue(summary, summary.contains("2 / 2 个通道已接入"));
      assertTrue(summary, summary.contains("设备未提供"));
      PositionCheck.show(activity, new UiKit(activity));
      var dialog = ShadowAlertDialog.getLatestAlertDialog();
      assertEquals(View.GONE, dialog.getButton(AlertDialog.BUTTON_NEUTRAL).getVisibility());
      dialog.dismiss();
    }
  }

  @Test
  public void onlyAnAuthorizedExplicitRetryTargetsTheCurrentSessionWithoutSelectingANewPoint() {
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var activity = ctrl.get();
      start(activity);
      long started = SessionStore.prefs(activity).getLong("started", 0);
      var ops = shadowOf(activity.getSystemService(AppOpsManager.class));
      int uid = android.os.Process.myUid();
      String op = AppOpsManager.OPSTR_MOCK_LOCATION;
      ops.setMode(op, uid, activity.getPackageName(), AppOpsManager.MODE_ERRORED);
      PositionCheck.show(activity, new UiKit(activity));
      var dialog = ShadowAlertDialog.getLatestAlertDialog();
      var retry = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
      assertEquals(View.VISIBLE, retry.getVisibility());
      retry.performClick();
      assertNull(shadowOf(activity).getNextStartedService());
      ops.setMode(op, uid, activity.getPackageName(), AppOpsManager.MODE_ALLOWED);
      dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      assertNull(shadowOf(activity).getNextStartedService());
      retry.performClick();
      var command = shadowOf(activity).getNextStartedService();
      assertNotNull(command);
      assertEquals(LocationSessionService.RETRY, command.getAction());
      assertEquals(started, command.getLongExtra("retry_session", -1));
      assertFalse(command.hasExtra("lat"));
      assertFalse(command.hasExtra("lon"));
      assertFalse(retry.isEnabled());
      assertEquals(TARGET, SessionStore.point(activity));
      SessionStore.prefs(activity).edit().putBoolean("provider_retryable", false).apply();
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
      assertEquals(View.GONE, retry.getVisibility());
      assertNull(shadowOf(activity).getNextStartedService());
      dialog.dismiss();
    }
  }

  @Test
  public void sameMillisecondRestartDoesNotReuseTheRetryToken() {
    var context = org.robolectric.RuntimeEnvironment.getApplication();
    SessionStore.update(context, TARGET, LocationMode.MOCK, false);
    long first = SessionStore.prefs(context).getLong("started", 0);
    SessionStore.stop(context, "");
    SessionStore.update(context, TARGET, LocationMode.MOCK, false);
    assertNotEquals(first, SessionStore.prefs(context).getLong("started", 0));
    SessionStore.stop(context, "");
  }

  @Test
  public void mockFixPreservesOriginalMockFlagAndSharesOneSampleFrameAcrossChannels() {
    MockFix.Sample frame = MockFix.Sample.next();
    Location gps = MockFix.create("gps", TARGET, 1000L, 2000L, frame);
    Location net = MockFix.create("network", TARGET, 1000L, 2000L, frame);
    assertFalse(dev.nirlvy.locationlab.access.LocationSources.mock(gps));
    assertFalse(dev.nirlvy.locationlab.access.LocationSources.mock(net));
    assertEquals(gps.getAccuracy(), net.getAccuracy(), 0f);
    assertEquals(gps.getAltitude(), net.getAltitude(), 0d);
    assertEquals(gps.getSpeed(), net.getSpeed(), 0f);
    assertEquals(gps.getBearing(), net.getBearing(), 0f);
    assertEquals(frame.satellites(), gps.getExtras().getInt("satellites"));
    assertEquals(frame.meanCn0(), gps.getExtras().getInt("meanCn0"));
    assertEquals(frame.maxCn0(), gps.getExtras().getInt("maxCn0"));
    assertNull(net.getExtras());

    android.os.Bundle existing = new android.os.Bundle();
    existing.putString("vendor_tag", "keep");
    gps.setExtras(existing);
    MockFix.fill(gps, TARGET, frame);
    assertEquals("keep", gps.getExtras().getString("vendor_tag"));
    assertEquals(frame.satellites(), gps.getExtras().getInt("satellites"));
  }

  @Test
  @Config(sdk = 35)
  public void mockFixPreservesExplicitMockFlagAndPlatformDriverMirrorsRealProviderProperties() {
    Location marked = new Location("gps");
    marked.setMock(true);
    MockFix.fill(marked, TARGET);
    assertTrue(marked.isMock());

    Location copy = new Location(marked);
    copy.setMock(false);
    assertFalse(copy.isMock());
    assertTrue(marked.isMock());

    var app = RuntimeEnvironment.getApplication();
    shadowOf(app)
        .grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);
    shadowOf(app.getSystemService(AppOpsManager.class))
        .setMode(
            AppOpsManager.OPSTR_MOCK_LOCATION,
            android.os.Process.myUid(),
            app.getPackageName(),
            AppOpsManager.MODE_ALLOWED);
    var ctrl = Robolectric.buildService(LocationSessionService.class).create();
    try {
      var service = ctrl.get();
      var manager = service.getSystemService(LocationManager.class);
      var originalGps = manager.getProviderProperties("gps");
      assertNotNull(originalGps);
      assertNotEquals(
          android.location.provider.ProviderProperties.POWER_USAGE_LOW,
          originalGps.getPowerUsage());
      MockProviders.Driver driver =
          ReflectionHelpers.getField(
              ReflectionHelpers.getField(service, "providers"), "driver");
      driver.add("gps");
      assertEquals(originalGps, manager.getProviderProperties("gps"));
      driver.remove("gps");

      shadowOf(manager).removeProvider("custom_fallback");
      android.location.provider.ProviderProperties fallback =
          ReflectionHelpers.callInstanceMethod(
              service,
              "mirrorPlatformProperties",
              ReflectionHelpers.ClassParameter.from(String.class, "custom_fallback"));
      assertNotNull(fallback);
      assertEquals(
          android.location.provider.ProviderProperties.POWER_USAGE_LOW, fallback.getPowerUsage());
      assertEquals(
          android.location.provider.ProviderProperties.ACCURACY_FINE, fallback.getAccuracy());
      driver.add("custom_fallback");
      driver.remove("custom_fallback");
    } finally {
      ctrl.destroy();
    }
  }

  @Test
  public void oldDialogCannotTriggerANewSession() {
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var activity = ctrl.get();
      start(activity);
      shadowOf(activity.getSystemService(AppOpsManager.class))
          .setMode(
              AppOpsManager.OPSTR_MOCK_LOCATION,
              android.os.Process.myUid(),
              activity.getPackageName(),
              AppOpsManager.MODE_ALLOWED);
      PositionCheck.show(activity, new UiKit(activity));
      var dialog = ShadowAlertDialog.getLatestAlertDialog();
      var retry = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
      SessionStore.stop(activity, "");
      start(activity);
      retry.performClick();
      assertNull(shadowOf(activity).getNextStartedService());
      assertEquals(View.GONE, retry.getVisibility());
      dialog.dismiss();
    }
  }
}
