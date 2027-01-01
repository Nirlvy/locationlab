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
import dev.nirlvy.locationlab.core.SessionSignal;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** App-scoped Android Location callbacks and objects; optional local source isolation. */
public final class LocationHook implements IXposedHookLoadPackage {
  record Snapshot(SessionSignal signal, MockFix.Sample sample) {
    boolean hasPoint(long now) {
      return signal.hasPoint(now);
    }

    boolean isMasking(long now) {
      return signal.isMasking(now);
    }
  }

  private static final MockFix.Sample DEFAULT_SAMPLE = MockFix.Sample.next();
  static final Snapshot OFF = new Snapshot(SessionSignal.OFF, DEFAULT_SAMPLE);
  private static volatile Snapshot snapshot = OFF;
  private static volatile boolean debug;

  static boolean collecting() {
    return debug;
  }

  private static final AtomicBoolean used = new AtomicBoolean();
  private static final AtomicBoolean started = new AtomicBoolean();
  private static final AtomicInteger callbacks = new AtomicInteger();
  private static final AtomicInteger objects = new AtomicInteger();

  static Snapshot parseSnapshot(Bundle b) {
    if (b == null) return OFF;
    SessionSignal parsed =
        SessionSignal.parse(
            "all".equals(b.getString("scope")),
            b.getBoolean("active"),
            b.containsKey("lat") && b.containsKey("lon"),
            b.getDouble("lat", Double.NaN),
            b.getDouble("lon", Double.NaN),
            b.getBoolean("mock_mask"),
            b.getLong("beat", 0),
            b.getBoolean("source_isolation", false),
            b.getBoolean("wifi_isolation", false));
    return parsed.equals(SessionSignal.OFF) ? OFF : new Snapshot(parsed, MockFix.Sample.next());
  }

  static boolean masking() {
    return snapshot.isMasking(SystemClock.elapsedRealtime());
  }

  static Coordinate selectedPoint() {
    Snapshot s = snapshot;
    return s.hasPoint(SystemClock.elapsedRealtime()) ? s.signal.point() : null;
  }

  static boolean isolationEnabled() {
    return snapshot.signal.isIsolating(SystemClock.elapsedRealtime());
  }

  static boolean wifiIsolationEnabled() {
    return snapshot.signal.isIsolatingWifi(SystemClock.elapsedRealtime());
  }

  private static void readSession(Context app) {
    try {
      Bundle extras = new Bundle();
      extras.putString("module_version", dev.nirlvy.locationlab.BuildConfig.VERSION_NAME);
      extras.putString("signal_token", SessionProvider.SIGNAL_TOKEN);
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
      snapshot = parseSnapshot(b);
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
    hook("getLatitude", s -> s.signal.point().latitude());
    hook("getLongitude", s -> s.signal.point().longitude());
    hook("getAccuracy", s -> s.sample.accuracy());
    hook("hasAccuracy", s -> true);
    hook("getSpeed", s -> s.sample.speed());
    hook("hasSpeed", s -> true);
    hook("getBearing", s -> s.sample.bearing());
    hook("hasBearing", s -> true);
    hook("getAltitude", s -> s.sample.altitude());
    hook("hasAltitude", s -> true);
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
        XposedBridge.log("Locus: no callback method " + className + "." + method);
    } catch (Throwable e) {
      XposedBridge.log("Locus: unavailable callback " + className + "." + method);
    }
  }

  private static boolean rewrite(Object value) {
    if (AmapSdkHook.isSdkLocation(value)) return false;
    Snapshot s = snapshot;
    if (!s.hasPoint(SystemClock.elapsedRealtime())) return false;
    if (value instanceof Location location) {
      // Updating the object closes the gap left by getter-only hooks when consumers copy fields,
      // parcel a fix, or pass it to native code. Preserve the real fix's timestamps, provider and
      // mock flag.
      location.setLatitude(s.signal.point().latitude());
      location.setLongitude(s.signal.point().longitude());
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
    Object get(Snapshot snapshot);
  }

  private static void hook(String name, Value value) {
    try {
      XposedHelpers.findAndHookMethod(
          Location.class,
          name,
          new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
              Snapshot s = snapshot;
              if (s.hasPoint(SystemClock.elapsedRealtime())
                  && !AmapSdkHook.isSdkLocation(p.thisObject)) {
                if (debug && ("getLatitude".equals(name) || "getLongitude".equals(name)))
                  used.set(true);
                p.setResult(value.get(s));
              }
            }
          });
    } catch (Throwable e) {
      XposedBridge.log("Locus: unsupported Location method " + name);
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
              if (masking()) p.setResult(false);
            }
          });
    } catch (Throwable e) {
      XposedBridge.log("Locus: unsupported Location method " + name);
    }
  }
}
