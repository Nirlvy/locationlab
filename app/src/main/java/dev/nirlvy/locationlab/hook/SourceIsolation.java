package dev.nirlvy.locationlab.hook;

import android.location.LocationManager;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.telephony.TelephonyManager;
import de.robv.android.xposed.*;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * Optional, process-local isolation of inputs used by independent location engines. Design
 * reference: Cobylinweiqi/FakeLoc (MIT), SourceLockHooks; notice bundled in assets/licenses. No
 * radio, permission or system-server setting is changed. Existing registrations stay intact, so
 * callbacks resume normally when the controller lease expires or the user stops the session.
 */
final class SourceIsolation {
  private static final AtomicInteger radioReads = new AtomicInteger();
  private static final AtomicInteger rawEvents = new AtomicInteger();
  private static final Set<Method> interceptedCallbacks = ConcurrentHashMap.newKeySet();
  private static int routes;

  static int takeRadioReads() {
    return radioReads.getAndSet(0);
  }

  static int takeRawEvents() {
    return rawEvents.getAndSet(0);
  }

  static int routes() {
    return routes;
  }

  static void install() {
    replace(WifiManager.class, "getScanResults", LocationHook::wifiIsolationEnabled, ArrayList::new);
    replace(WifiInfo.class, "getBSSID", LocationHook::wifiIsolationEnabled, () -> "02:00:00:00:00:00");
    replace(WifiInfo.class, "getSSID", LocationHook::wifiIsolationEnabled, () -> "<unknown ssid>");
    replace(TelephonyManager.class, "getAllCellInfo", LocationHook::isolationEnabled, ArrayList::new);
    replace(
        TelephonyManager.class, "getNeighboringCellInfo", LocationHook::isolationEnabled, ArrayList::new);
    replace(TelephonyManager.class, "getCellLocation", LocationHook::isolationEnabled, () -> null);

    watchCallbackRegistration(TelephonyManager.class, "requestCellInfoUpdate", "onCellInfo", false);
    watchCallbackRegistration(
        TelephonyManager.class, "registerTelephonyCallback", "onCellInfoChanged", false);
    watchCallbackRegistration(TelephonyManager.class, "listen", "onCellInfoChanged", false);
    watchCallbackRegistration(LocationManager.class, "addNmeaListener", "onNmeaMessage", true);
    watchCallbackRegistration(
        LocationManager.class,
        "registerGnssMeasurementsCallback",
        "onGnssMeasurementsReceived",
        true);
    watchCallbackRegistration(
        LocationManager.class,
        "registerGnssNavigationMessageCallback",
        "onGnssNavigationMessageReceived",
        true);

    // Android's dispatch layer also covers callbacks registered before the session becomes active.
    suppressTransport("android.location.LocationManager$GnssNmeaTransport", "onNmeaReceived");
    suppressTransport(
        "android.location.LocationManager$GnssMeasurementsTransport", "onGnssMeasurementsReceived");
    suppressTransport(
        "android.location.LocationManager$GnssNavigationTransport",
        "onGnssNavigationMessageReceived");
  }

  private interface Value {
    Object get();
  }

  private static void replace(Class<?> owner, String name, BooleanSupplier enabled, Value value) {
    try {
      routes +=
          XposedBridge.hookAllMethods(
                  owner,
                  name,
                  new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                      if (!enabled.getAsBoolean()) return;
                      if (LocationHook.collecting()) radioReads.incrementAndGet();
                      p.setResult(value.get());
                    }
                  })
              .size();
    } catch (Throwable e) {
      XposedBridge.log("Locus: unsupported source " + name);
    }
  }

  private static void watchCallbackRegistration(
      Class<?> owner, String registration, String callback, boolean raw) {
    try {
      routes +=
          XposedBridge.hookAllMethods(
                  owner,
                  registration,
                  new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                      for (Object value : p.args) {
                        if (value == null) continue;
                        for (Method method : value.getClass().getMethods()) {
                          if (!method.getName().equals(callback)
                              || Modifier.isAbstract(method.getModifiers())) continue;
                          if (!interceptedCallbacks.add(method)) continue;
                          try {
                            XposedBridge.hookMethod(
                                method,
                                new XC_MethodHook() {
                                  @Override
                                  protected void beforeHookedMethod(MethodHookParam delivery) {
                                    if (!LocationHook.isolationEnabled()) return;
                                    if (raw) {
                                      if (LocationHook.collecting()) rawEvents.incrementAndGet();
                                      delivery.setResult(null);
                                    } else {
                                      for (int i = 0; i < delivery.args.length; i++) {
                                        if (delivery.args[i] instanceof List<?>) {
                                          delivery.args[i] = new ArrayList<>();
                                          if (LocationHook.collecting())
                                            radioReads.incrementAndGet();
                                        }
                                      }
                                    }
                                  }
                                });
                          } catch (Throwable ignored) {
                            interceptedCallbacks.remove(method);
                          }
                        }
                      }
                    }
                  })
              .size();
    } catch (Throwable e) {
      XposedBridge.log("Locus: unsupported registration " + registration);
    }
  }

  private static void suppressTransport(String className, String method) {
    try {
      Class<?> owner = XposedHelpers.findClass(className, LocationManager.class.getClassLoader());
      routes +=
          XposedBridge.hookAllMethods(
                  owner,
                  method,
                  new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                      if (!LocationHook.isolationEnabled()) return;
                      if (LocationHook.collecting()) rawEvents.incrementAndGet();
                      p.setResult(null);
                    }
                  })
              .size();
    } catch (Throwable e) {
      XposedBridge.log("Locus: unsupported raw transport " + className);
    }
  }
}
