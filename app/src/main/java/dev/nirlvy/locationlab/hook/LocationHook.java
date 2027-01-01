package dev.nirlvy.locationlab.hook;

import android.app.Application;
import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import android.os.*;
import de.robv.android.xposed.*;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import dev.nirlvy.locationlab.MockFix;
import dev.nirlvy.locationlab.SessionProvider;
import dev.nirlvy.locationlab.SessionStore;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.Lease;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** App-scoped Android Location callbacks and objects; optional local source isolation. */
public final class LocationHook implements IXposedHookLoadPackage {
  private record Snapshot(
      boolean active, double lat, double lon, long beat, boolean isolate, MockFix.Sample sample) {}

  private static final MockFix.Sample DEFAULT_SAMPLE = MockFix.Sample.next();
  private static final Snapshot OFF = new Snapshot(false, 0, 0, 0, false, DEFAULT_SAMPLE);
  private static volatile Snapshot snapshot = OFF;
  private static volatile boolean debug;

  static boolean collecting() {
    return debug;
  }

  private static final AtomicBoolean used = new AtomicBoolean();
  private static final AtomicBoolean started = new AtomicBoolean();
  private static final AtomicInteger callbacks = new AtomicInteger();
  private static final AtomicInteger objects = new AtomicInteger();

  private static boolean enabled() {
    Snapshot s = snapshot;
    return Lease.alive(s.active, s.beat, SystemClock.elapsedRealtime(), 3500);
  }

  static Coordinate selectedPoint() {
    Snapshot s = snapshot;
    return Lease.alive(s.active, s.beat, SystemClock.elapsedRealtime(), 3500)
        ? new Coordinate(s.lat, s.lon)
        : null;
  }

  static boolean isolationEnabled() {
    Snapshot s = snapshot;
    return s.isolate && Lease.alive(s.active, s.beat, SystemClock.elapsedRealtime(), 3500);
  }

  private static void readSession(Context app) {
    try {
      Bundle extras = new Bundle();
      extras.putString("module_version", dev.nirlvy.locationlab.BuildConfig.VERSION_NAME);
      if (debug) {
        extras.putInt("sdk_routes", AmapSdkHook.routes());
        extras.putBoolean("used", used.getAndSet(false));
        extras.putInt("callbacks", callbacks.getAndSet(0));
        extras.putInt("objects", objects.getAndSet(0));
        extras.putInt("radio_reads", SourceIsolation.takeRadioReads());
        extras.putInt("raw_events", SourceIsolation.takeRawEvents());
        extras.putInt("source_routes", SourceIsolation.routes());
        AmapSdkHook.report(extras);
      }
      Bundle b = app.getContentResolver().call(SessionProvider.URI, "read", null, extras);
      debug = b != null && b.getBoolean("debug");
      if (!debug) AmapSdkHook.clearReport();
      snapshot =
          b == null || !"all".equals(b.getString("scope"))
              ? OFF
              : new Snapshot(
                  b.getBoolean("active"),
                  b.getDouble("lat"),
                  b.getDouble("lon"),
                  b.getLong("beat"),
                  b.getBoolean("source_isolation", false),
                  MockFix.Sample.next());
    } catch (Exception e) {
      debug = false;
      AmapSdkHook.clearReport();
      snapshot = OFF;
    }
  }

  @Override
  public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
    if ("android".equals(lp.packageName) && "android".equals(lp.processName)) {
      SystemLocationHook.install(lp.classLoader);
      SettingsProviderHook.installFromSystemServer(lp.classLoader);
      return;
    }
    if ("com.android.providers.settings".equals(lp.packageName)
        && "android".equals(lp.processName)) {
      SettingsProviderHook.install(lp.classLoader);
      return;
    }
    if (lp.appInfo == null || lp.appInfo.uid < 10000) return;
    if (lp.packageName.equals(SessionStore.PACKAGE)) {
      // The module and the actual app have distinct class loaders. Only mark the app's copy.
      try {
        Class<?> controller =
            XposedHelpers.findClassIfExists(SessionStore.class.getName(), lp.classLoader);
        if (controller != null)
          XposedHelpers.setStaticBooleanField(controller, "moduleLoaded", true);
      } catch (LinkageError | RuntimeException incompatible) {
        // The controller still starts in ordinary mode when an outdated module is loaded.
      }
      return;
    }
    XposedHelpers.findAndHookMethod(
        Application.class,
        "attach",
        Context.class,
        new XC_MethodHook() {
          @Override
          protected void afterHookedMethod(MethodHookParam p) {
            if (!started.compareAndSet(false, true)) return;
            Context context = ((Context) p.args[0]).getApplicationContext();
            if (context == null) context = (Context) p.args[0];
            final Context app = context;
            // Establish the lease before Application.onCreate starts SDKs and radio queries.
            readSession(app);
            AmapSdkHook.install(app.getClassLoader());
            HandlerThread thread = new HandlerThread("location-sync");
            thread.start();
            Handler worker = new Handler(thread.getLooper());
            worker.postDelayed(
                new Runnable() {
                  public void run() {
                    readSession(app);
                    worker.postDelayed(this, 1000);
                  }
                },
                1000);
          }
        });
    SourceIsolation.install();
    hookDelivery("android.location.LocationManager$LocationListenerTransport", "onLocationChanged");
    hookDelivery("android.location.LocationManager$GetCurrentLocationTransport", "onLocation");
    XposedBridge.hookAllMethods(
        LocationManager.class,
        "getLastKnownLocation",
        new XC_MethodHook() {
          @Override
          protected void afterHookedMethod(MethodHookParam p) {
            if (!p.hasThrowable()) rewrite(p.getResult());
          }
        });
    // Also cover Location objects arriving through a PendingIntent / parcel, before consumer copies
    // or native code inspect their fields. This only runs inside the explicitly scoped app process.
    XposedBridge.hookAllMethods(
        Location.CREATOR.getClass(),
        "createFromParcel",
        new XC_MethodHook() {
          @Override
          protected void afterHookedMethod(MethodHookParam p) {
            if (!p.hasThrowable()) rewrite(p.getResult());
          }
        });
    hook("getLatitude", () -> snapshot.lat);
    hook("getLongitude", () -> snapshot.lon);
    hook("getAccuracy", () -> snapshot.sample.accuracy());
    hook("hasAccuracy", () -> true);
    hook("getSpeed", () -> snapshot.sample.speed());
    hook("hasSpeed", () -> true);
    hook("getBearing", () -> snapshot.sample.bearing());
    hook("hasBearing", () -> true);
    hook("getAltitude", () -> snapshot.sample.altitude());
    hook("hasAltitude", () -> true);
    hookMockFlag("isFromMockProvider");
    if (Build.VERSION.SDK_INT >= 31) hookMockFlag("isMock");
  }

  private static void hookDelivery(String className, String method) {
    try {
      Class<?> transport =
          XposedHelpers.findClass(className, LocationManager.class.getClassLoader());
      var hooks =
          XposedBridge.hookAllMethods(
              transport,
              method,
              new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                  boolean changed = false;
                  for (Object arg : p.args) changed |= rewrite(arg);
                  if (debug && changed) callbacks.incrementAndGet();
                }
              });
      if (hooks.isEmpty())
        XposedBridge.log("DingDian: no callback method " + className + "." + method);
    } catch (Throwable e) {
      XposedBridge.log("DingDian: unavailable callback " + className + "." + method);
    }
  }

  private static boolean rewrite(Object value) {
    if (AmapSdkHook.isSdkLocation(value)) return false;
    Snapshot s = snapshot;
    if (!Lease.alive(s.active, s.beat, SystemClock.elapsedRealtime(), 3500)) return false;
    if (value instanceof Location location) {
      // Updating the object closes the gap left by getter-only hooks when consumers copy fields,
      // parcel a fix, or pass it to native code. Preserve the real fix's timestamps, provider and
      // mock flag.
      location.setLatitude(s.lat);
      location.setLongitude(s.lon);
      location.setAccuracy(s.sample.accuracy());
      location.setAltitude(s.sample.altitude());
      location.setSpeed(s.sample.speed());
      location.setBearing(s.sample.bearing());
      if (debug) objects.incrementAndGet();
      return true;
    }
    if (value instanceof java.util.List<?> list) {
      boolean changed = false;
      for (Object element : list) if (element instanceof Location) changed |= rewrite(element);
      return changed;
    }
    return false;
  }

  private interface Value {
    Object get();
  }

  private static void hook(String name, Value value) {
    try {
      XposedHelpers.findAndHookMethod(
          Location.class,
          name,
          new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
              if (enabled() && !AmapSdkHook.isSdkLocation(p.thisObject)) {
                if (debug && ("getLatitude".equals(name) || "getLongitude".equals(name)))
                  used.set(true);
                p.setResult(value.get());
              }
            }
          });
    } catch (Throwable e) {
      XposedBridge.log("DingDian: unsupported Location method " + name);
    }
  }

  private static void hookMockFlag(String name) {
    try {
      XposedHelpers.findAndHookMethod(
          Location.class,
          name,
          new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
              p.setResult(false);
            }
          });
    } catch (Throwable e) {
      XposedBridge.log("DingDian: unsupported Location method " + name);
    }
  }
}
