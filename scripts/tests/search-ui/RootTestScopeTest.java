package dev.nirlvy.locationlab;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Application;
import android.content.Intent;
import android.content.pm.*;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.LocationMode;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowBinder;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 35})
public class RootTestScopeTest {
  private static final String NAME = "test.local.participant";
  private Application app;
  private int owner, uid;

  @Before
  public void prepare() {
    app = RuntimeEnvironment.getApplication();
    owner = app.getApplicationInfo().uid;
    uid = owner / 100000 * 100000 + (owner % 100000 == 10123 ? 10124 : 10123);
    shadowOf(app)
        .grantPermissions(
            Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION);
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
  }

  @After
  public void stop() {
    ShadowBinder.reset();
    SessionStore.stop(app, "");
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SessionStore.rootWaitMillis(app)));
    RootTestScope.ALL.save(app);
  }

  private RootTestScope install(String name, int id, boolean debug, boolean granted) {
    var pm = shadowOf(app.getPackageManager());
    var info = new PackageInfo();
    info.packageName = name;
    info.firstInstallTime = 12345L;
    info.applicationInfo = new ApplicationInfo();
    info.applicationInfo.packageName = name;
    info.applicationInfo.uid = id;
    info.applicationInfo.enabled = true;
    if (debug) info.applicationInfo.flags |= ApplicationInfo.FLAG_DEBUGGABLE;
    info.requestedPermissions = new String[] {Manifest.permission.ACCESS_FINE_LOCATION};
    info.requestedPermissionsFlags =
        new int[] {granted ? PackageInfo.REQUESTED_PERMISSION_GRANTED : 0};
    pm.installPackage(info);
    var component = new ResolveInfo();
    component.activityInfo = new ActivityInfo();
    component.activityInfo.name = name + ".TestActivity";
    component.activityInfo.packageName = name;
    component.activityInfo.applicationInfo = info.applicationInfo;
    component.activityInfo.exported = true;
    component.activityInfo.enabled = true;
    pm.addResolveInfoForIntent(new Intent(RootTestScope.ACTION), component);
    pm.addResolveInfoForIntent(new Intent(RootTestScope.ACTION).setPackage(name), component);
    return new RootTestScope(name, id, info.firstInstallTime);
  }

  @Test
  public void requiresOptInDebugSameUserAndCurrentInstallation() {
    assertEquals(RootTestScope.ALL, RootTestScope.selected(app));
    var target = install(NAME, uid, true, true);
    install("test.local.release", uid + 1, false, true);
    install("test.local.profile", uid + 100000, true, true);
    assertEquals(List.of(target), RootTestScope.participants(app, null));
    target.requireAvailable(app);
    target.save(app);
    assertEquals(target, RootTestScope.selected(app));
    assertThrows(
        IllegalStateException.class,
        () -> new RootTestScope(NAME, uid, 9999L).requireAvailable(app));
    assertThrows(
        IllegalStateException.class,
        () -> new RootTestScope(NAME, uid + 1, target.installed()).requireAvailable(app));
    assertThrows(
        IllegalStateException.class,
        () -> install("test.local.denied", uid + 2, true, false).requireAvailable(app));
    assertEquals(target, RootTestScope.selected(app));
  }

  @Test
  public void missingMalformedOrOtherUserScopeFailsClosed() {
    Bundle b = new Bundle();
    assertNull(RootTestScope.readFrom(b, owner));
    b.putString("scope", "unknown");
    assertNull(RootTestScope.readFrom(b, owner));
    b.putString("scope", "test");
    assertNull(RootTestScope.readFrom(b, owner));
    b.putString("test_package", NAME);
    b.putInt("test_uid", uid + 100000);
    assertNull(RootTestScope.readFrom(b, owner));
    RootTestScope.ALL.writeTo(b);
    assertEquals(RootTestScope.ALL, RootTestScope.readFrom(b, owner));
  }

  @Test
  public void unrestrictedDoesNotGrantDirectCoordinatesToUnrelatedOrRevokedReaders() {
    var provider = Robolectric.buildContentProvider(SessionProvider.class).create().get();
    var pm = shadowOf(app.getPackageManager());
    install(NAME, uid, true, true);
    var local = pm.getInternalMutablePackageInfo(app.getPackageName());
    var participant = pm.getInternalMutablePackageInfo(NAME);
    local.signatures = new Signature[] {new Signature("1122")};
    participant.signatures = new Signature[] {new Signature("3344")};
    SessionStore.update(app, new Coordinate(30, 110), LocationMode.ROOT, false);
    SessionStore.modules.system(SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, 1, true);
    var report = new Bundle();
    report.putString("module_version", BuildConfig.VERSION_NAME);
    ShadowBinder.setCallingUid(uid);
    shadowOf(provider).setCallingPackage(NAME);
    assertTrue(provider.call("read", null, report).isEmpty());
    assertThrows(SecurityException.class, () -> provider.call("diagnose", null, null));
    participant.signatures = local.signatures;
    assertTrue(RootTestScope.trustedReader(app, uid, NAME));
    assertFalse(RootTestScope.trustedReader(app, uid + 1, NAME));
    SessionProvider.setDebug(app, true);
    report.putInt("sdk_rewrites", 1);
    report.putDouble("sdk_lat", 30);
    report.putDouble("sdk_lon", 110);
    report.putString("sdk_coord_type", "WGS84");
    assertTrue(provider.call("read", null, report).containsKey("lat"));
    var prefs = SessionStore.prefs(app);
    assertEquals("WGS84", prefs.getString("sdk_coord_type", ""));
    assertFalse(prefs.contains("sdk_lat"));
    assertFalse(prefs.contains("sdk_lon"));
    assertFalse(prefs.contains("sdk_last_package"));
    SessionProvider.setDebug(app, false);
    participant.requestedPermissionsFlags[0] = 0;
    assertTrue(provider.call("read", null, report).isEmpty());
    participant.requestedPermissionsFlags[0] = PackageInfo.REQUESTED_PERMISSION_GRANTED;
    participant.applicationInfo.flags &= ~ApplicationInfo.FLAG_DEBUGGABLE;
    assertTrue(provider.call("read", null, report).isEmpty());
  }

  @Test
  public void appReaderWithHandshakeTokenReceivesCoordinateFreeSignalOnlyWhenPermitted() {
    var provider = Robolectric.buildContentProvider(SessionProvider.class).create().get();
    var target = install(NAME, uid, true, true);
    int otherUid = uid + 1;
    install("test.local.other", otherUid, false, true);
    int dingUid = uid + 2;
    install("com.alibaba.android.rimet", dingUid, false, true);

    SessionStore.update(app, new Coordinate(30, 110), LocationMode.MOCK, true);
    SessionProvider.setDebug(app, true);
    var prefs = SessionStore.prefs(app);
    ShadowBinder.setCallingUid(otherUid);
    shadowOf(provider).setCallingPackage("test.local.other");

    Bundle noToken = new Bundle();
    noToken.putString("module_version", BuildConfig.VERSION_NAME);
    assertTrue(provider.call("read", null, noToken).isEmpty());

    Bundle wrongToken = new Bundle(noToken);
    wrongToken.putString("signal_token", "invalid-token");
    assertTrue(provider.call("read", null, wrongToken).isEmpty());

    Bundle withToken = new Bundle(noToken);
    withToken.putString("signal_token", SessionProvider.SIGNAL_TOKEN);
    Bundle mockSignal = provider.call("read", null, withToken);
    assertTrue(mockSignal.getBoolean("mock_mask"));
    assertTrue(mockSignal.getLong("beat", 0) > 0);
    assertFalse(mockSignal.getBoolean("source_isolation"));
    assertTrue(mockSignal.containsKey("wifi_isolation"));
    assertFalse(mockSignal.getBoolean("wifi_isolation"));
    assertFalse(mockSignal.containsKey("lat"));
    assertFalse(mockSignal.containsKey("lon"));
    assertFalse(mockSignal.containsKey("owner_uid"));
    assertFalse(mockSignal.containsKey("active"));
    assertFalse(mockSignal.containsKey("scope"));
    assertFalse(mockSignal.containsKey("debug"));

    ShadowBinder.setCallingUid(dingUid);
    shadowOf(provider).setCallingPackage("com.alibaba.android.rimet");
    Bundle dingSignal = provider.call("read", null, withToken);
    assertTrue(dingSignal.getBoolean("mock_mask"));
    assertTrue(dingSignal.getBoolean("source_isolation"));
    assertFalse(dingSignal.getBoolean("wifi_isolation"));
    assertFalse(dingSignal.containsKey("lat"));
    assertFalse(dingSignal.containsKey("lon"));
    assertFalse(dingSignal.containsKey("owner_uid"));

    SessionStore.update(app, new Coordinate(30, 110), LocationMode.MOCK, true, true);
    Bundle both = provider.call("read", null, withToken);
    assertTrue(both.getBoolean("source_isolation"));
    assertTrue(both.getBoolean("wifi_isolation"));
    assertFalse(both.containsKey("lat"));
    assertFalse(both.containsKey("lon"));
    assertFalse(both.containsKey("owner_uid"));

    ShadowBinder.setCallingUid(otherUid);
    shadowOf(provider).setCallingPackage("test.local.other");
    Bundle nonTarget = provider.call("read", null, withToken);
    assertFalse(nonTarget.getBoolean("source_isolation"));
    assertFalse(nonTarget.getBoolean("wifi_isolation"));

    ShadowBinder.setCallingUid(dingUid);
    shadowOf(provider).setCallingPackage("com.alibaba.android.rimet");
    SessionStore.update(app, new Coordinate(30, 110), LocationMode.MOCK, false, true);
    Bundle wifiOnly = provider.call("read", null, withToken);
    assertFalse(wifiOnly.getBoolean("source_isolation"));
    assertTrue(wifiOnly.getBoolean("wifi_isolation"));
    assertEquals(Set.of("com.alibaba.android.rimet"), prefs.getStringSet("hook_isolated_clients", Set.of()));

    SessionStore.stop(app, "");
    assertEquals(0, SessionStore.rootWaitMillis(app));
    Bundle stoppedSignal = provider.call("read", null, withToken);
    assertFalse(stoppedSignal.getBoolean("mock_mask"));
    assertFalse(stoppedSignal.getBoolean("source_isolation"));
    assertFalse(stoppedSignal.getBoolean("wifi_isolation"));
    assertFalse(stoppedSignal.containsKey("beat"));
    assertFalse(prefs.contains("wifi_isolation"));
    assertFalse(prefs.contains("hook_isolated_clients"));

    ShadowBinder.setCallingUid(otherUid);
    shadowOf(provider).setCallingPackage("test.local.other");
    target.save(app);
    SessionStore.update(app, new Coordinate(30, 110), LocationMode.ROOT, false);
    assertTrue(provider.call("read", null, withToken).isEmpty());

    ShadowBinder.setCallingUid(uid);
    shadowOf(provider).setCallingPackage(NAME);
    Bundle restrictedSignal = provider.call("read", null, withToken);
    assertTrue(restrictedSignal.getBoolean("mock_mask"));
    assertTrue(restrictedSignal.getLong("beat", 0) > 0);
    assertFalse(restrictedSignal.containsKey("lat"));
    assertFalse(restrictedSignal.containsKey("lon"));
  }

  @Test
  public void onlySystemSeesAnActiveRestrictedPointAndOnlySelectedUidAndNameMatch() {
    var provider = Robolectric.buildContentProvider(SessionProvider.class).create().get();
    var target = install(NAME, uid, true, true);
    target.save(app);
    SessionStore.update(app, new Coordinate(30, 110), LocationMode.ROOT, false);
    assertThrows(IllegalStateException.class, () -> RootTestScope.ALL.save(app));
    Bundle report = new Bundle();
    report.putString("module_version", BuildConfig.VERSION_NAME);
    report.putBoolean("system_safe", true);
    report.putBoolean("system_periodic", true);
    for (int id : new int[] {uid, uid + 1}) {
      ShadowBinder.setCallingUid(id);
      shadowOf(provider).setCallingPackage(id == uid ? NAME : "test.local.other");
      Bundle external = provider.call("read", null, report);
      assertFalse(external.getBoolean("active"));
      assertFalse(external.containsKey("lat"));
      assertFalse(external.containsKey("test_package"));
    }
    ShadowBinder.setCallingUid(Process.SYSTEM_UID);
    shadowOf(provider).setCallingPackage("android");
    Bundle state = provider.call("read", null, report);
    assertTrue(state.getBoolean("active"));
    var scope = RootTestScope.readFrom(state, owner);
    assertNotNull(scope);
    assertTrue(scope.permits(uid, NAME));
    assertFalse(scope.permits(uid + 1, NAME));
    assertFalse(scope.permits(uid, "test.local.other"));
    assertFalse(scope.permits(uid + 100000, NAME));
    SessionStore.stop(app, "");
    assertFalse(provider.call("read", null, report).containsKey("lat"));
    assertThrows(IllegalStateException.class, () -> RootTestScope.ALL.save(app));
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(3501));
    assertEquals(target, RootTestScope.selected(app));
    SessionStore.update(app, new Coordinate(30, 110), LocationMode.MOCK, false);
    assertFalse(SessionStore.audience.restricted());
  }

  private Intent startCommand() {
    return LocationSessionService.applyIntent(app, new Coordinate(31, 111), LocationMode.ROOT);
  }

  private Bundle systemRead(SessionProvider provider, Bundle report) {
    ShadowBinder.setCallingUid(Process.SYSTEM_UID);
    shadowOf(provider).setCallingPackage("android");
    try {
      return provider.call("read", null, report);
    } finally {
      ShadowBinder.reset();
    }
  }

  @Test
  @Config(sdk = {31, 33, 34, 35})
  public void runningFaultRevokesReadsBeforeServiceTickAndRecoveryRequiresManualRestart() {
    var provider = Robolectric.buildContentProvider(SessionProvider.class).create().get();
    var report = new Bundle();
    report.putString("module_version", BuildConfig.VERSION_NAME);
    report.putBoolean("system_safe", true);
    report.putBoolean("system_periodic", true);
    report.putInt("system_routes", 1);
    var ctrl = Robolectric.buildService(LocationSessionService.class).create();
    var looper = shadowOf(Looper.getMainLooper());
    try {
      var service = ctrl.get();
      shadowOf(service.getSystemService(LocationManager.class)).setLocationEnabled(true);
      assertFalse(systemRead(provider, report).getBoolean("active"));
      service.onStartCommand(startCommand(), 0, 1);
      assertTrue(SessionStore.active(app));
      assertTrue(systemRead(provider, report).containsKey("lat"));

      report.putBoolean("system_fault", true);
      var rejected = systemRead(provider, report);
      assertFalse(rejected.containsKey("lat"));
      assertFalse(rejected.getBoolean("reset_fault"));
      looper.idleFor(Duration.ofMillis(1100));
      assertFalse(SessionStore.running());
      assertTrue(SessionStore.prefs(app).getString("error", "").contains("系统定位接口异常"));
      assertTrue(systemRead(provider, report).getBoolean("reset_fault"));
      long remaining = SessionStore.rootWaitMillis(app);
      assertTrue(remaining > 0);

      report.putBoolean("system_fault", false);
      assertFalse(systemRead(provider, report).getBoolean("active"));
      service.onStartCommand(startCommand(), 0, 2);
      assertFalse(SessionStore.running());
      assertEquals(remaining, SessionStore.rootWaitMillis(app));
      looper.idleFor(Duration.ofMillis(remaining));
      assertFalse(SessionStore.needsCleanup(app));
      assertFalse(SessionStore.running());
      assertFalse(systemRead(provider, report).containsKey("lat"));
      service.onStartCommand(startCommand(), 0, 3);
      assertTrue(SessionStore.active(app));
    } finally {
      ctrl.destroy();
    }
    assertFalse(SessionStore.running());
  }

  @Test
  public void participantRevocationStopsRunningSessionAndPreservesRestrictedChoice() {
    var target = install(NAME, uid, true, true);
    target.save(app);
    var ctrl = Robolectric.buildService(LocationSessionService.class).create();
    try {
      var service = ctrl.get();
      shadowOf(service.getSystemService(LocationManager.class)).setLocationEnabled(true);
      SessionStore.modules.system(SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, 1, true);
      service.onStartCommand(startCommand(), 0, 1);
      assertTrue(SessionStore.active(app));
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3));
      SessionStore.modules.system(SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, 1, true);
      install(NAME, uid, true, false);
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2100));
      assertFalse(SessionStore.running());
      assertTrue(SessionStore.prefs(app).getString("error", "").contains("精确位置"));
      assertEquals(target, RootTestScope.selected(app));
    } finally {
      ctrl.destroy();
    }
  }

  @Test
  public void cannotSilentlyWidenWhenTestApplicationOrSystemIsGone() {
    var target = install(NAME, uid, true, true);
    target.save(app);
    var ctrl = Robolectric.buildService(LocationSessionService.class).create();
    try {
      var service = ctrl.get();
      shadowOf(service.getSystemService(LocationManager.class)).setLocationEnabled(true);
      SessionStore.modules.system(SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, 1, true);
      service.onStartCommand(startCommand(), 0, 1);
      assertTrue(SessionStore.prefs(app).getString("error", ""), SessionStore.active(app));
      assertEquals(target, SessionStore.audience);
      SessionStore.modules.system(
          SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, 0, false);
      SessionStore.modules.application(
          SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, true);
      shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1100));
      assertFalse(SessionStore.running());
      assertTrue(SessionStore.prefs(app).getString("error", "").contains("系统模块"));
      assertEquals(target, RootTestScope.selected(app));
      SessionStore.modules.system(SystemClock.elapsedRealtime(), BuildConfig.VERSION_NAME, 1, true);
      shadowOf(app.getPackageManager())
          .removeResolveInfosForIntent(new Intent(RootTestScope.ACTION).setPackage(NAME), NAME);
      service.onStartCommand(startCommand(), 0, 2);
      assertFalse(SessionStore.running());
      assertEquals(target, RootTestScope.selected(app));
    } finally {
      ctrl.destroy();
    }
  }
}
