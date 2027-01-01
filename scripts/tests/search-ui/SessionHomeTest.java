package dev.nirlvy.locationlab;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.content.Context;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.TextView;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;
import com.google.android.gms.tasks.Tasks;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.LocationMode;
import dev.nirlvy.locationlab.core.RootAvailability;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(
    sdk = {28, 35},
    qualifiers = "w320dp-h640dp-port-mdpi",
    shadows = SessionHomeTest.NoMap.class,
    instrumentedPackages = {"dev.nirlvy.locationlab"})
public class SessionHomeTest {
  // Keep the real activity lifecycle, dialogs and buttons. Only skip the native map renderer.
  @Implements(value = MainActivity.class, isInAndroidSdk = false)
  public static class NoMap extends org.robolectric.shadows.ShadowActivity {
    @Implementation
    protected void showLibre(Bundle state) {}
  }

  @Before
  public void freshProcess() {
    // Robolectric can reuse class statics with a newly created Application and preference store.
    ReflectionHelpers.setStaticField(GoogleMockController.class, "instance", null);
  }

  @After
  public void cleanup() {
    SessionStore.stop(RuntimeEnvironment.getApplication(), "");
    ReflectionHelpers.setStaticField(GoogleMockController.class, "instance", null);
    RuntimeEnvironment.setFontScale(1f);
  }

  private static TextView find(View root, String text) {
    if (root instanceof TextView t && text.contentEquals(t.getText())) return t;
    if (root instanceof ViewGroup group) {
      for (int i = 0; i < group.getChildCount(); i++) {
        var v = find(group.getChildAt(i), text);
        if (v != null) return v;
      }
    }
    return null;
  }

  private static void refresh() {
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1650));
  }

  @Test
  public void isolationSettingsSaveIndependentlyAndFollowSessionState() {
    var app = RuntimeEnvironment.getApplication();
    var config = app.getSharedPreferences("config", Context.MODE_PRIVATE);
    try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
      var home = controller.get();
      var settingsButton = find(home.getWindow().getDecorView(), "设置");
      settingsButton.performClick();
      var dialog = ShadowAlertDialog.getLatestAlertDialog();
      var content = dialog.getWindow().getDecorView();
      var cell = (CheckBox) find(content, "基站与 NMEA 隔离（高德 / 钉钉）");
      var wifi = (CheckBox) find(content, "Wi-Fi 扫描隔离（高德 / 钉钉）");
      assertTrue(cell.isEnabled());
      assertTrue(wifi.isEnabled());
      assertFalse(cell.isChecked());
      assertFalse(wifi.isChecked());
      cell.performClick();
      assertTrue(config.getBoolean("source_isolation", false));
      assertFalse(config.getBoolean("wifi_isolation", false));
      wifi.performClick();
      cell.performClick();
      assertFalse(config.getBoolean("source_isolation", true));
      assertTrue(config.getBoolean("wifi_isolation", false));

      var point = new Coordinate(30, 110);
      var request = LocationSessionService.applyIntent(app, point, LocationMode.MOCK);
      assertFalse(request.getBooleanExtra("source_isolation", true));
      assertTrue(request.getBooleanExtra("wifi_isolation", false));
      dialog.dismiss();
      SessionStore.update(app, point, LocationMode.MOCK, false, true);
      settingsButton.performClick();
      dialog = ShadowAlertDialog.getLatestAlertDialog();
      content = dialog.getWindow().getDecorView();
      cell = (CheckBox) find(content, "基站与 NMEA 隔离（高德 / 钉钉）");
      wifi = (CheckBox) find(content, "Wi-Fi 扫描隔离（高德 / 钉钉）");
      assertFalse(cell.isChecked());
      assertTrue(wifi.isChecked());
      assertFalse(cell.isEnabled());
      assertFalse(wifi.isEnabled());
      var debug = find(content, "Debug");
      debug.performClick();
      assertFalse(cell.isEnabled());
      assertFalse(wifi.isEnabled());
      SessionStore.stop(app, "");
      refresh();
      assertTrue(cell.isEnabled());
      assertTrue(wifi.isEnabled());
      debug.performClick();
      assertTrue(cell.isEnabled());
      assertTrue(wifi.isEnabled());
      dialog.dismiss();
    }
  }

  @Test
  @Config(sdk = {28, 29, 35})
  public void stopClickCancelsQueuedUpdatesBeforeServiceReceivesStop() {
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
    shadowOf(app.getSystemService(LocationManager.class)).setLocationEnabled(true);
    refresh();
    var pendingEnable = new TaskCompletionSource<Void>();
    var writes = new ArrayList<Coordinate>();
    var google =
        new GoogleMockController(
            app,
            new GoogleMockController.Driver() {
              public boolean available() {
                return true;
              }

              public Task<Void> setMode(boolean enabled) {
                return enabled ? pendingEnable.getTask() : Tasks.forResult(null);
              }

              public Task<Void> setLocation(Coordinate point) {
                writes.add(point);
                return Tasks.forResult(null);
              }
            });
    ReflectionHelpers.setStaticField(GoogleMockController.class, "instance", google);
    var ctrl = Robolectric.buildService(LocationSessionService.class).create();
    var service = ctrl.get();
    var driver = new MockProvidersTest.Fake();
    ReflectionHelpers.setField(service, "providers", new MockProviders(driver, Set.of()));
    try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
      var home = activity.get();
      Button start = ReflectionHelpers.getField(home, "start");
      Button stop = ReflectionHelpers.getField(home, "stop");
      start.performClick();
      var apply = shadowOf(home).getNextStartedService();
      assertNotNull(apply);
      service.onStartCommand(apply, 0, 1);
      refresh();
      assertTrue(SessionStore.active(app));
      assertTrue(google.needsCleanup());
      assertFalse(driver.sent.isEmpty());
      assertTrue(stop.isEnabled());
      ReflectionHelpers.setField(home, "candidate", new Coordinate(30, 110));
      refresh();
      assertEquals("更新定位", start.getText().toString());
      start.performClick();
      var update = shadowOf(home).getNextStartedService();
      assertNotNull(update);
      driver.sent.clear();
      stop.performClick();
      var command = shadowOf(home).getNextStartedService();
      assertEquals(LocationSessionService.STOP, command.getAction());
      assertFalse(SessionStore.running());
      // Deliver the pending enable and scheduled ticks before Android dispatches STOP.
      pendingEnable.setResult(null);
      refresh();
      assertEquals(
          "System and Google writes after Stop",
          List.of(0, 0),
          List.of(driver.sent.size(), writes.size()));
      service.onStartCommand(update, 0, 2);
      assertFalse(SessionStore.running());
      assertTrue(driver.sent.isEmpty());
      service.onStartCommand(command, 0, 3);
      refresh();
      assertTrue(driver.installed.isEmpty());
      assertTrue(driver.record.isEmpty());
      assertFalse(SessionStore.needsCleanup(app));
      assertTrue(start.isEnabled());
      assertEquals("开始定位", start.getText().toString());
      assertFalse(stop.isEnabled());
      // An explicit new start and its own update still work. The obsolete update stays inert.
      ReflectionHelpers.setField(home, "candidate", new Coordinate(31, 111));
      start.performClick();
      service.onStartCommand(shadowOf(home).getNextStartedService(), 0, 4);
      assertTrue(SessionStore.active(app));
      service.onStartCommand(update, 0, 5);
      assertEquals(new Coordinate(31, 111), SessionStore.point(app));
      ReflectionHelpers.setField(home, "candidate", new Coordinate(32, 112));
      refresh();
      assertEquals("更新定位", start.getText().toString());
      start.performClick();
      service.onStartCommand(shadowOf(home).getNextStartedService(), 0, 6);
      assertEquals(new Coordinate(32, 112), SessionStore.point(app));
      service.onStartCommand(command, 0, 7);
      refresh();
      assertTrue(SessionStore.running());
      stop.performClick();
      service.onStartCommand(shadowOf(home).getNextStartedService(), 0, 8);
      refresh();
      assertFalse(SessionStore.running());
      assertFalse(SessionStore.needsCleanup(app));
      assertTrue(driver.installed.isEmpty());
    } finally {
      ctrl.destroy();
    }
  }

  @Test
  @Config(sdk = {28, 31, 33, 34, 35})
  public void unsupportedRootRemainsOffUntilUserChoosesAnAvailableMode() {
    RuntimeEnvironment.setFontScale(1.3f);
    var app = RuntimeEnvironment.getApplication();
    app.getSharedPreferences("config", Context.MODE_PRIVATE)
        .edit()
        .putString("mode", "root")
        .apply();
    refresh();
    SessionStore.modules.rejectSystem(
        SystemClock.elapsedRealtime(),
        BuildConfig.VERSION_NAME,
        RootAvailability.State.UNSUPPORTED);
    SessionStore.prefs(app).edit().putString("error", "上次 Root 失败").apply();
    try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
      var home = activity.get();
      Button start = ReflectionHelpers.getField(home, "start");
      Button mode = ReflectionHelpers.getField(home, "modeButton");
      TextView status = ReflectionHelpers.getField(home, "status");
      assertFalse(start.isEnabled());
      assertTrue(status.getText().toString().contains("不兼容"));
      assertEquals("root", home.getSharedPreferences("config", 0).getString("mode", ""));
      assertTrue(mode.performClick());
      var sheet = ShadowAlertDialog.getLatestAlertDialog();
      var content = sheet.getWindow().getDecorView();
      assertFalse(find(content, "仅 Root 模块 · 无需模拟位置授权").isEnabled());
      assertTrue(find(content, "无 Root · 系统模拟").performClick());
      assertTrue(start.isEnabled());
      assertEquals("mock", home.getSharedPreferences("config", 0).getString("mode", ""));
      assertFalse(status.getText().toString().contains("上次 Root 失败"));
      assertNull(shadowOf(home).getNextStartedService());
      assertFalse(SessionStore.running());
    }
  }

  @Test
  public void rootReceiptIsDistinctFromConnectionAndWaitEndsWithoutRestarting() {
    RuntimeEnvironment.setFontScale(1.3f);
    var app = RuntimeEnvironment.getApplication();
    refresh();
    app.getSharedPreferences("config", 0).edit().putString("mode", "root").apply();
    SessionStore.modules.system(SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, 1, true);
    try (var activity = Robolectric.buildActivity(MainActivity.class).setup()) {
      var home = activity.get();
      Button start = ReflectionHelpers.getField(home, "start");
      Button mode = ReflectionHelpers.getField(home, "modeButton");
      Button stop = ReflectionHelpers.getField(home, "stop");
      TextView status = ReflectionHelpers.getField(home, "status");
      SessionStore.update(app, new Coordinate(30, 110), LocationMode.ROOT, false);
      refresh();
      assertTrue(status.getText().toString().contains("等待当前点受理"));
      assertTrue(status.getText().toString().contains("新位置待应用"));
      ReflectionHelpers.setField(home, "candidate", new Coordinate(30, 110));
      SessionStore.pulse();
      SessionStore.issuedRootPoint(SessionStore.beat(), true);
      refresh();
      assertTrue(status.getText().toString().contains("接收端待核对"));
      assertTrue(stop.isEnabled());
      assertTrue(stop.performClick());
      var intent = shadowOf(home).getNextStartedService();
      assertEquals(LocationSessionService.STOP, intent.getAction());
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(225));
      assertTrue(status.getText().toString().contains("会话到期"));
      assertFalse(mode.isEnabled());
      assertFalse(start.isEnabled());
      assertFalse(stop.isEnabled());
      assertTrue(start.getText().toString().contains("秒"));
      assertEquals(0, start.getLayout().getEllipsisCount(0));
      assertTrue(find(home.getWindow().getDecorView(), "设置").performClick());
      var settings = ShadowAlertDialog.getLatestAlertDialog();
      var scope = find(settings.getWindow().getDecorView(), "Root 测试范围");
      assertFalse(scope.isEnabled());
      SessionStore.modules.system(SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, 1, true);
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3));
      assertTrue(scope.isEnabled());
      settings.dismiss();
      assertTrue(start.isEnabled());
      assertTrue(mode.isEnabled());
      assertFalse(SessionStore.running());
      assertNull(shadowOf(home).getNextStartedService());
    }
  }

  @Test
  public void pendingCleanupDisablesModeAndStartButKeepsStopAvailable() {
    Context app = RuntimeEnvironment.getApplication();
    app.getSharedPreferences("flp_experiment", Context.MODE_PRIVATE)
        .edit()
        .putBoolean("dirty", true)
        .apply();
    try (var ctrl = Robolectric.buildActivity(MainActivity.class).setup()) {
      var home = ctrl.get();
      Button start = ReflectionHelpers.getField(home, "start");
      Button mode = ReflectionHelpers.getField(home, "modeButton");
      Button stop = ReflectionHelpers.getField(home, "stop");
      TextView status = ReflectionHelpers.getField(home, "status");
      assertTrue(GoogleMockController.get(home).needsCleanup());
      assertFalse(status.getText().toString(), start.isEnabled());
      assertEquals("等待清理", start.getText().toString());
      assertFalse(mode.isEnabled());
      assertTrue(stop.isEnabled());
      assertTrue(status.getText().toString().contains("Google"));
      app.getSharedPreferences("flp_experiment", Context.MODE_PRIVATE)
          .edit()
          .remove("dirty")
          .apply();
      SessionStore.prefs(app).edit().putStringSet("owned", Set.of("gps")).apply();
      refresh();
      assertFalse(start.isEnabled());
      assertEquals("等待清理", start.getText().toString());
      assertFalse(mode.isEnabled());
      assertTrue(stop.isEnabled());
      SessionStore.prefs(app).edit().remove("owned").apply();
      refresh();
      assertTrue(start.isEnabled());
      assertEquals("开始定位", start.getText().toString());
      assertTrue(mode.isEnabled());
      assertFalse(stop.isEnabled());
      assertNull(shadowOf(home).getNextStartedService());
    }
  }

  @Test
  public void constrainedScopeRemainsVisibleAndCannotChangeDuringAnActiveTest() {
    RuntimeEnvironment.setFontScale(1.3f);
    var app = RuntimeEnvironment.getApplication();
    String pkg = "test.local.participant.with.a.long.package.name";
    new RootTestScope(pkg, 10662, 100).save(app);
    app.getSharedPreferences("config", Context.MODE_PRIVATE)
        .edit()
        .putString("mode", "root")
        .apply();
    SessionStore.modules.application(SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, true);
    try (var ctrl = Robolectric.buildActivity(MainActivity.class).setup()) {
      var home = ctrl.get();
      Button start = ReflectionHelpers.getField(home, "start");
      TextView summary = ReflectionHelpers.getField(home, "targetSummary");
      assertFalse(start.isEnabled());
      assertTrue(summary.getText().toString().contains(pkg));
      assertEquals(0, summary.getLayout().getEllipsisCount(summary.getLineCount() - 1));
      SessionStore.modules.system(SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, 1, true);
      SessionStore.update(home, new Coordinate(30, 110), LocationMode.ROOT, false);
      refresh();
      assertEquals("更新定位", start.getText().toString());
      find(home.getWindow().getDecorView(), "设置").performClick();
      shadowOf(Looper.getMainLooper()).idle();
      AlertDialog settings = ShadowAlertDialog.getLatestAlertDialog();
      assertFalse(find(settings.getWindow().getDecorView(), "Root 测试范围").isEnabled());
      settings.dismiss();
      SessionStore.stop(app, "");
      refresh();
      find(home.getWindow().getDecorView(), "设置").performClick();
      settings = ShadowAlertDialog.getLatestAlertDialog();
      find(settings.getWindow().getDecorView(), "Root 测试范围").performClick();
      var options = ShadowAlertDialog.getLatestAlertDialog();
      assertEquals(-1, options.getListView().getCheckedItemPosition());
      options.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      shadowOf(Looper.getMainLooper()).idle();
      assertEquals(pkg, RootTestScope.selected(app).pkg());
      settings.dismiss();
    }
  }

  @Test
  @Config(qualifiers = "w640dp-h320dp-land-mdpi")
  public void retryAndStopRemainReachableOnShortScreen() {
    RuntimeEnvironment.setFontScale(1.3f);
    var app = RuntimeEnvironment.getApplication();
    SessionStore.update(app, new Coordinate(30, 110), LocationMode.MOCK, false);
    SessionStore.prefs(app)
        .edit()
        .putStringSet("owned", Set.of("gps", "network"))
        .putStringSet("provider_requested", Set.of("gps", "network", "fused"))
        .putBoolean("provider_retryable", true)
        .apply();
    try (var ctrl = Robolectric.buildActivity(MainActivity.class).setup()) {
      var home = ctrl.get();
      var stop = find(home.getWindow().getDecorView(), "停止");
      var check = find(home.getWindow().getDecorView(), "核对模拟位置  ›");
      assertTrue(stop.isEnabled());
      assertTrue(stop.getMeasuredHeight() > 0);
      assertTrue(check.getMeasuredHeight() > 0);
      check.performClick();
      shadowOf(Looper.getMainLooper()).idle();
      var dialog = ShadowAlertDialog.getLatestAlertDialog();
      for (int which :
          new int[] {
            AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE
          }) {
        Button action = dialog.getButton(which);
        assertTrue(action.isShown());
        assertTrue(action.getMeasuredWidth() > 0);
        assertEquals(1, action.getLineCount());
      }
      dialog.dismiss();
      stop.performClick();
      assertEquals(LocationSessionService.STOP, shadowOf(home).getNextStartedService().getAction());
    }
  }
}
