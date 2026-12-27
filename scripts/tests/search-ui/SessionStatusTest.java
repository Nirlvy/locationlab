package dev.nirlvy.locationlab;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.os.Bundle;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.DeliveryCheck;
import dev.nirlvy.locationlab.core.LocationMode;
import dev.nirlvy.locationlab.core.RootUpdates;
import dev.nirlvy.locationlab.probe.ProbeActivity;
import java.time.Duration;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowBinder;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 35})
public class SessionStatusTest {
  private Context context;
  private SharedPreferences prefs;
  private SessionProvider provider;

  @Before
  public void setup() {
    context = RuntimeEnvironment.getApplication();
    prefs = SessionStore.prefs(context);
    provider = Robolectric.buildContentProvider(SessionProvider.class).create().get();
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
    SessionProvider.setDebug(context, true);
  }

  @After
  public void cleanup() {
    ShadowBinder.reset();
    SessionStore.stop(context, "");
    SessionStore.rootUpdates = null;
    SessionProvider.setDebug(context, false);
  }

  private Bundle report(long session, long applied, int count) {
    Bundle data = new Bundle();
    data.putString("module_version", BuildConfig.VERSION_NAME);
    data.putBoolean("system_periodic", true);
    data.putInt("system_routes", 3);
    data.putLong("periodic_session", session);
    if (applied > 0) data.putLong("periodic_applied", applied);
    data.putInt("periodic_count", count);
    ShadowBinder.setCallingUid(Process.SYSTEM_UID);
    try {
      return provider.call("read", null, data);
    } finally {
      ShadowBinder.reset();
    }
  }

  @Test
  public void lateAndUntaggedReportsOnlyCountForTheirSession() {
    SessionStore.update(context, new Coordinate(30, 110), LocationMode.ROOT, false);
    Bundle first = report(0, 0, 0);
    long session = first.getLong("started");
    long a = first.getLong("applied");
    assertTrue(a > 0);
    report(session, a, 7);
    assertEquals(7, prefs.getLong("periodic_point_count", 0));
    // No clock advance: two rapid commands must still have different report identifiers.
    SessionStore.update(context, new Coordinate(31, 111), LocationMode.ROOT, false);
    Bundle second = report(session, a, 2);
    long b = second.getLong("applied");
    assertEquals(session, second.getLong("started"));
    assertTrue(b > a);
    report(session, 0, 1);
    report(session, b, -1);
    report(session + 10, b, 12);
    assertEquals(10, prefs.getLong("periodic_count", 0));
    assertEquals(0, prefs.getLong("periodic_point_count", 0));
    String waiting = SessionStore.rootStatus(prefs, SessionStore.currentConnection(), false);
    assertTrue(waiting, waiting.contains("等待当前点受理报告"));
    assertTrue(waiting, waiting.contains("会话累计 10 次"));
    report(session, b, 3);
    String progress = SessionStore.rootStatus(prefs, SessionStore.currentConnection(), false);
    assertTrue(progress, progress.contains("当前点已受理 3 次"));
    assertTrue(progress, progress.contains("会话累计 13 次"));
    SessionStore.stop(context, "");
    assertFalse(report(session, b, 4).containsKey("applied"));
    SessionStore.update(context, new Coordinate(31, 111), LocationMode.ROOT, false);
    assertNotEquals(session, report(session, b, 5).getLong("started"));
    assertEquals(0, prefs.getLong("periodic_count", 0));
    assertEquals(0, prefs.getLong("periodic_point_count", 0));
  }

  @Test
  public void disablingDebugDropsBothCountersAndStopsRecording() {
    SessionStore.update(context, new Coordinate(31, 111), LocationMode.ROOT, false);
    Bundle first = report(0, 0, 0);
    long session = first.getLong("started");
    long point = first.getLong("applied");
    report(session, point, 4);
    assertEquals(4, prefs.getLong("periodic_point_count", 0));
    SessionProvider.setDebug(context, false);
    assertFalse(report(session, point, 1).getBoolean("debug"));
    assertFalse(prefs.contains("periodic_count"));
    assertFalse(prefs.contains("periodic_point_count"));
    assertTrue(SessionStore.active(context));
  }

  @Test
  public void connectionIsSampledAfterWorkThatCanReceiveANewerHeartbeat() {
    long beforePermissionChecks = SystemClock.elapsedRealtime();
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5));
    SessionStore.modules.system(SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, 2, true);
    assertFalse(SessionStore.modules.allows(LocationMode.ROOT, beforePermissionChecks));
    var connection = SessionStore.currentConnection();
    assertTrue(connection.allows(LocationMode.ROOT));
    assertTrue(connection.periodic());
    assertEquals(2, connection.routes());
  }

  @Test
  public void runningSessionWarnsWhenPeriodicUpdatesExpireAndRecovers() {
    long start = SystemClock.elapsedRealtime();
    SessionStore.modules.system(start, BuildConfig.VERSION_NAME, 3, true);
    SessionStore.update(context, new Coordinate(31, 111), LocationMode.ROOT, false);
    var looper = shadowOf(Looper.getMainLooper());
    looper.idleFor(Duration.ofMillis(3500));
    SessionStore.modules.application(SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, true);
    SessionStore.pulse();
    looper.idleFor(Duration.ofMillis(500));
    var connected = SessionStore.currentConnection();
    assertTrue(SessionStore.observePeriodic(connected));
    looper.idleFor(Duration.ofMillis(1));
    var fallback = SessionStore.currentConnection();
    assertFalse(SessionStore.observePeriodic(fallback));
    assertTrue(connected.periodic());
    String warning = SessionStore.rootStatus(prefs, fallback, false);
    assertTrue(warning, warning.contains("定时更新已中断"));
    assertTrue(warning, warning.contains("仅应用模块在线"));
    SessionStore.modules.system(SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, 3, true);
    var restored = SessionStore.currentConnection();
    assertTrue(SessionStore.observePeriodic(restored));
    assertFalse(SessionStore.rootStatus(prefs, restored, false).contains("中断"));
    SessionStore.stop(context, "");
    SessionStore.modules.system(SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, 3, false);
    SessionStore.update(context, new Coordinate(31, 111), LocationMode.ROOT, false);
    assertFalse(
        SessionStore.rootStatus(prefs, SessionStore.currentConnection(), false).contains("中断"));
  }

  @Test
  public void sourceReadingsBeforeTheNewPointAreNotCountedAgain() {
    long now = SystemClock.elapsedRealtime();
    SessionStore.modules.system(now, BuildConfig.VERSION_NAME, 3, false);
    SessionStore.update(context, new Coordinate(30, 110), LocationMode.ROOT, false);
    var updates = SessionStore.rootUpdates = new RootUpdates();
    updates.begin(now);
    updates.expect("gps", "");
    updates.received("gps", now, now);
    assertTrue(
        SessionStore.rootStatus(prefs, SessionStore.currentConnection(), true)
            .contains("gps · 1 次"));
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20));
    SessionStore.update(context, new Coordinate(31, 111), LocationMode.ROOT, false);
    updates.received("gps", now, now + 20);
    assertTrue(
        SessionStore.rootStatus(prefs, SessionStore.currentConnection(), true)
            .contains("gps · 尚无新数据"));
  }

  @Test
  public void probeAndSystemCheckAgreeOnFreshnessWithoutConflatingDistanceAndMockFlag() {
    ProbeActivity probe = Robolectric.buildActivity(ProbeActivity.class).get();
    long now = 10000, applied = 1000;
    Bundle data = new Bundle();
    data.putBoolean("session_active", true);
    data.putLong("beat", now);
    data.putLong("applied", applied);
    data.putDouble("lat", 31);
    data.putDouble("lon", 111);
    ReflectionHelpers.setField(probe, "reading", true);
    ReflectionHelpers.setField(probe, "diagnosis", data);
    Location fix = new Location("gps");
    fix.setLatitude(31);
    fix.setLongitude(111);
    for (long age : new long[] {3500, 3501, 4000, 5000, 5001}) {
      fix.setElapsedRealtimeNanos((now - age) * 1_000_000);
      String comparison = compare(probe, fix, now);
      assertTrue(comparison, comparison.contains("坐标一致"));
      assertEquals(
          DeliveryCheck.compareFix(now, applied, now - age, 0) == DeliveryCheck.Result.STALE,
          comparison.contains("已过期"));
    }
    fix.setLatitude(32);
    assertTrue(compare(probe, fix, now).contains("坐标不一致"));
    fix.setElapsedRealtimeNanos((applied - 1) * 1_000_000);
    assertTrue(compare(probe, fix, now).contains("本次选点前"));
    fix.setElapsedRealtimeNanos((now + 1) * 1_000_000);
    assertFalse(compare(probe, fix, now).contains("坐标"));
  }

  private String compare(ProbeActivity probe, Location fix, long now) {
    return ReflectionHelpers.callInstanceMethod(
        probe,
        "comparison",
        ClassParameter.from(Location.class, fix),
        ClassParameter.from(long.class, now));
  }
}
