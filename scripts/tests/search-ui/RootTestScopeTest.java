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
  public void onlySystemSeesAnActiveRestrictedPointAndOnlySelectedUidAndNameMatch() {
    var provider = Robolectric.buildContentProvider(SessionProvider.class).create().get();
    var target = install(NAME, uid, true, true);
    target.save(app);
    SessionStore.update(app, new Coordinate(30, 110), LocationMode.ROOT, false);
    assertThrows(IllegalStateException.class, () -> RootTestScope.ALL.save(app));
    Bundle report = new Bundle();
    report.putString("module_version", BuildConfig.VERSION_NAME);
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
    assertEquals(target, RootTestScope.selected(app));
    SessionStore.update(app, new Coordinate(30, 110), LocationMode.MOCK, false);
    assertFalse(SessionStore.audience.restricted());
  }

  private Intent startCommand() {
    return new Intent(app, LocationSessionService.class)
        .setAction(LocationSessionService.APPLY)
        .putExtra("mode", LocationMode.ROOT.id)
        .putExtra("lat", 31d)
        .putExtra("lon", 111d);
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
