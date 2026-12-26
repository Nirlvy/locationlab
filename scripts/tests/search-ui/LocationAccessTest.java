package dev.nirlvy.locationlab;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.AppOpsManager;
import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import dev.nirlvy.locationlab.access.AccessChecks;
import dev.nirlvy.locationlab.core.Coordinate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLocationManager;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 35})
public class LocationAccessTest {
  @Test
  public void developerSettingsRequireAnExplicitRetryAndHonorRevocation() {
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var activity = ctrl.get();
      shadowOf(activity.getApplication())
          .grantPermissions(
              Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);
      shadowOf(activity.getSystemService(LocationManager.class)).setLocationEnabled(true);
      var ops = shadowOf(activity.getSystemService(AppOpsManager.class));
      var pkg = activity.getPackageName();
      int uid = android.os.Process.myUid();
      ops.setMode(AppOpsManager.OPSTR_MOCK_LOCATION, uid, pkg, AppOpsManager.MODE_ERRORED);
      assertTrue(AccessChecks.resolveMissingForStart(activity, true));
      assertEquals(
          Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
          shadowOf(activity).getNextStartedActivity().getAction());
      ops.setMode(AppOpsManager.OPSTR_MOCK_LOCATION, uid, pkg, AppOpsManager.MODE_ALLOWED);
      assertFalse(AccessChecks.resolveMissingForStart(activity, true));
      assertNull(shadowOf(activity).getNextStartedActivity());
      ops.setMode(AppOpsManager.OPSTR_MOCK_LOCATION, uid, pkg, AppOpsManager.MODE_IGNORED);
      assertFalse(AccessChecks.read(activity).ready(true));
      assertNull(shadowOf(activity).getNextStartedService());
    }
  }

  private static final class Result implements CurrentLocationFinder.Callback {
    final List<Coordinate> points = new ArrayList<>();
    final List<String> errors = new ArrayList<>();

    public void onLocation(Coordinate point, float accuracy) {
      points.add(point);
    }

    public void onFailure(String message) {
      errors.add(message);
    }
  }

  private static Location fix(long time) {
    Location location = new Location(LocationManager.GPS_PROVIDER);
    location.setAccuracy(10);
    location.setLatitude(31);
    location.setLongitude(121);
    location.setTime(System.currentTimeMillis());
    location.setElapsedRealtimeNanos(time);
    return location;
  }

  private static ShadowLocationManager gpsOnly(Context context) {
    var manager = shadowOf(context.getSystemService(LocationManager.class));
    manager.removeProvider("fused");
    manager.removeProvider(LocationManager.NETWORK_PROVIDER);
    manager.setProviderEnabled(LocationManager.GPS_PROVIDER, true);
    return manager;
  }

  @Test
  @Config(sdk = 35)
  public void singleShotCurrentPlaceAcceptsAFreshReadingOnlyOnce() {
    Context context = RuntimeEnvironment.getApplication();
    var manager = gpsOnly(context);
    var finder = new CurrentLocationFinder(context);
    var result = new Result();
    finder.start(result);
    manager.simulateLocation(fix(SystemClock.elapsedRealtimeNanos()));
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(21));
    assertEquals(List.of(new Coordinate(31, 121)), result.points);
    assertTrue(result.errors.isEmpty());
    assertFalse(finder.isRunning());
  }

  @Test
  @Config(sdk = 35)
  public void singleShotCurrentPlaceRejectsAnExplicitlyMarkedMock() {
    Context context = RuntimeEnvironment.getApplication();
    var manager = gpsOnly(context);
    var finder = new CurrentLocationFinder(context);
    var result = new Result();
    finder.start(result);
    var marked = fix(SystemClock.elapsedRealtimeNanos());
    marked.setMock(true);
    manager.simulateLocation(marked);
    shadowOf(Looper.getMainLooper()).idle();
    assertTrue(result.points.isEmpty());
    assertEquals(1, result.errors.size());
    assertTrue(result.errors.get(0).contains("模拟位置"));
    assertFalse(finder.isRunning());
  }

  @Test
  @Config(sdk = {28, 29})
  public void staleFirstReadingDoesNotConsumeTheOnlySubscriptionForCurrentPlace() {
    Context context = RuntimeEnvironment.getApplication();
    var manager = gpsOnly(context);
    var finder = new CurrentLocationFinder(context);
    var result = new Result();
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(40));
    finder.start(result);
    var gps = manager.getLocationUpdateListeners(LocationManager.GPS_PROVIDER).get(0);
    gps.onLocationChanged(fix(SystemClock.elapsedRealtimeNanos() - 31_000_000_000L));
    assertTrue(result.points.isEmpty());
    assertTrue(result.errors.isEmpty());
    assertTrue(finder.isRunning());
    gps.onLocationChanged(fix(SystemClock.elapsedRealtimeNanos()));
    assertEquals(List.of(new Coordinate(31, 121)), result.points);
    assertFalse(finder.isRunning());
    assertTrue(manager.getLocationUpdateListeners().isEmpty());
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(21));
    assertTrue(result.errors.isEmpty());
  }

  @Test
  @Config(sdk = {28, 29})
  public void invalidGpsUpdatesDoNotBlockAnotherUsableProvider() {
    Context context = RuntimeEnvironment.getApplication();
    var manager = shadowOf(context.getSystemService(LocationManager.class));
    manager.removeProvider("fused");
    manager.setProviderEnabled(LocationManager.GPS_PROVIDER, true);
    manager.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true);
    var finder = new CurrentLocationFinder(context);
    var result = new Result();
    finder.start(result);
    var gps = manager.getLocationUpdateListeners(LocationManager.GPS_PROVIDER).get(0);
    gps.onLocationChanged(fix(0));
    var network = fix(SystemClock.elapsedRealtimeNanos());
    network.setProvider(LocationManager.NETWORK_PROVIDER);
    network.setAccuracy(50);
    manager
        .getLocationUpdateListeners(LocationManager.NETWORK_PROVIDER)
        .get(0)
        .onLocationChanged(network);
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3));
    assertEquals(List.of(new Coordinate(31, 121)), result.points);
    assertTrue(result.errors.isEmpty());
    assertFalse(finder.isRunning());
    assertTrue(manager.getLocationUpdateListeners().isEmpty());
  }

  @Test
  @Config(sdk = {28, 29})
  public void invalidReadingsStillTimeOutAndCancelledListenersCannotCompleteANewRequest() {
    Context context = RuntimeEnvironment.getApplication();
    var manager = gpsOnly(context);
    var finder = new CurrentLocationFinder(context);
    var result = new Result();
    finder.start(result);
    var first = manager.getLocationUpdateListeners(LocationManager.GPS_PROVIDER).get(0);
    first.onLocationChanged(fix(0));
    finder.cancel();
    assertTrue(manager.getLocationUpdateListeners().isEmpty());
    finder.start(result);
    first.onLocationChanged(fix(SystemClock.elapsedRealtimeNanos()));
    var gps = manager.getLocationUpdateListeners(LocationManager.GPS_PROVIDER).get(0);
    Location incomplete = fix(SystemClock.elapsedRealtimeNanos());
    incomplete.removeAccuracy();
    gps.onLocationChanged(incomplete);
    assertTrue(result.points.isEmpty());
    assertTrue(result.errors.isEmpty());
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(21));
    assertEquals(1, result.errors.size());
    assertTrue(result.errors.get(0).contains("超时"));
    assertTrue(manager.getLocationUpdateListeners().isEmpty());
    assertFalse(finder.isRunning());
  }
}
