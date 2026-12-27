package dev.nirlvy.locationlab;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.LocationMode;
import java.time.Duration;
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
      assertFalse(mode.isEnabled());
      assertTrue(stop.isEnabled());
      SessionStore.prefs(app).edit().remove("owned").apply();
      refresh();
      assertTrue(start.isEnabled());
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
