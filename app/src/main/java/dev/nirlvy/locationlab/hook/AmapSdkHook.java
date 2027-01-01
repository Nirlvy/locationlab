package dev.nirlvy.locationlab.hook;

import android.location.Location;
import android.os.Bundle;
import android.os.SystemClock;
import de.robv.android.xposed.*;
import dev.nirlvy.locationlab.MockFix;
import dev.nirlvy.locationlab.core.AmapCoordinates;
import dev.nirlvy.locationlab.core.Coordinate;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Adapts successful public SDK deliveries, with copies so the SDK's own cache stays intact. */
final class AmapSdkHook {
  private static final String LOCATION = "com.amap.api.location.AMapLocation";
  private static final Set<Method> listeners = ConcurrentHashMap.newKeySet();
  private static final AtomicInteger rewrites = new AtomicInteger();
  private static final AtomicInteger skipped = new AtomicInteger();
  private static volatile int routes;
  private static volatile String error = "";

  private record Delivery(double lat, double lon, String type, long time) {}

  private static volatile Delivery last;

  static boolean isSdkLocation(Object object) {
    if (!(object instanceof Location)) return false;
    for (Class<?> type = object.getClass();
        type != null && type != Location.class;
        type = type.getSuperclass()) if (LOCATION.equals(type.getName())) return true;
    return false;
  }

  static void install(ClassLoader loader) {
    try {
      Class<?> location = Class.forName(LOCATION, false, loader);
      try {
        routes +=
            XposedBridge.hookAllMethods(
                    location,
                    "isMock",
                    new XC_MethodHook() {
                      @Override
                      protected void beforeHookedMethod(MethodHookParam p) {
                        p.setResult(false);
                      }
                    })
                .size();
      } catch (Throwable ignored) {
      }
      Class<?> client = Class.forName("com.amap.api.location.AMapLocationClient", false, loader);
      Binding binding = new Binding(location);
      routes +=
          XposedBridge.hookAllMethods(
                  client,
                  "setLocationListener",
                  new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                      for (Object listener : p.args) if (listener != null) watch(listener, binding);
                    }
                  })
              .size();
      routes +=
          XposedBridge.hookAllMethods(
                  client,
                  "getLastKnownLocation",
                  new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                      if (p.hasThrowable()) return;
                      Object copy = binding.copy(p.getResult());
                      if (copy != null) p.setResult(copy);
                    }
                  })
              .size();
    } catch (ClassNotFoundException ignored) {
      // An app without this SDK keeps its ordinary Android location path.
    } catch (Throwable failure) {
      if (LocationHook.collecting()) error = failure.getClass().getSimpleName();
    }
  }

  private static void watch(Object listener, Binding binding) {
    for (Method method : listener.getClass().getMethods()) {
      if (!"onLocationChanged".equals(method.getName())
          || method.getParameterCount() != 1
          || !method.getParameterTypes()[0].isAssignableFrom(binding.type)
          || Modifier.isAbstract(method.getModifiers())
          || !listeners.add(method)) continue;
      try {
        XposedBridge.hookMethod(
            method,
            new XC_MethodHook() {
              @Override
              protected void beforeHookedMethod(MethodHookParam p) {
                Object copy = binding.copy(p.args[0]);
                if (copy != null) p.args[0] = copy;
              }
            });
        routes++;
      } catch (Throwable failure) {
        listeners.remove(method);
        if (LocationHook.collecting()) error = failure.getClass().getSimpleName();
      }
    }
  }

  static int routes() {
    return routes;
  }

  static void clearReport() {
    last = null;
    error = "";
  }

  static void report(Bundle report) {
    report.putInt("sdk_rewrites", rewrites.getAndSet(0));
    report.putInt("sdk_skipped", skipped.getAndSet(0));
    report.putString("sdk_error", error);
    Delivery delivery = last;
    if (delivery != null) {
      report.putDouble("sdk_lat", delivery.lat);
      report.putDouble("sdk_lon", delivery.lon);
      report.putString("sdk_coord_type", delivery.type);
      report.putLong("sdk_delivered_at", delivery.time);
    }
  }

  private static final class Binding {
    final Class<?> type;
    final Method clone, errorCode, coordType, offset, address, setMock;
    final List<Method> addressParts = new ArrayList<>();

    Binding(Class<?> type) throws ReflectiveOperationException {
      this.type = type;
      clone = type.getMethod("clone");
      errorCode = type.getMethod("getErrorCode");
      coordType = optional(type, "getCoordType");
      offset = optional(type, "isOffset");
      address = type.getMethod("setAddress", String.class);
      setMock = optional(type, "setMock", boolean.class);
      for (String name :
          new String[] {
            "Country",
            "Province",
            "City",
            "CityCode",
            "District",
            "Township",
            "Street",
            "Number",
            "Road",
            "AdCode",
            "PoiName",
            "AoiName",
            "BuildingId",
            "Floor",
            "Description",
            "LocationDetail"
          }) {
        Method setter = optional(type, "set" + name, String.class);
        if (setter != null) addressParts.add(setter);
      }
    }

    Object copy(Object original) {
      Coordinate wgs = LocationHook.selectedPoint();
      if (wgs == null || original == null || !type.isInstance(original)) return null;
      try {
        int code = (int) errorCode.invoke(original);
        String datum = coordType == null ? null : (String) coordType.invoke(original);
        Boolean shifted = offset == null ? null : (Boolean) offset.invoke(original);
        var fix = AmapCoordinates.select(wgs, code, datum, shifted);
        if (fix == null) {
          if (LocationHook.collecting()) skipped.incrementAndGet();
          return null;
        }
        Object copied = clone.invoke(original);
        if (copied == original || !type.isInstance(copied)) return null;
        Location location = (Location) copied;
        MockFix.Sample sample = MockFix.Sample.next();
        // The SDK keeps latitude/longitude in its own fields. Update both its setters and
        // the base Location fields, otherwise native copies/parceling can still carry the old fix.
        Location base = new Location(location);
        base.setLatitude(fix.point().latitude());
        base.setLongitude(fix.point().longitude());
        base.setAccuracy(sample.accuracy());
        base.setSpeed(sample.speed());
        base.setBearing(sample.bearing());
        base.setAltitude(sample.altitude());
        location.set(base);
        location.setLatitude(fix.point().latitude());
        location.setLongitude(fix.point().longitude());
        location.setAccuracy(sample.accuracy());
        location.setSpeed(sample.speed());
        location.setBearing(sample.bearing());
        location.setAltitude(sample.altitude());
        if (setMock != null) setMock.invoke(copied, false);
        for (Method setter : addressParts) setter.invoke(copied, "");
        // No reverse-geocoder key is configured. Never attach the original address to a new fix.
        address.invoke(copied, AmapCoordinates.debugAddress(LocationHook.collecting(), fix.point()));
        if (LocationHook.collecting()) {
          last =
              new Delivery(
                  location.getLatitude(),
                  location.getLongitude(),
                  fix.type(),
                  SystemClock.elapsedRealtime());
          rewrites.incrementAndGet();
        }
        return copied;
      } catch (Throwable failure) {
        if (LocationHook.collecting()) error = failure.getClass().getSimpleName();
        return null;
      }
    }
  }

  private static Method optional(Class<?> type, String name, Class<?>... arguments) {
    try {
      return type.getMethod(name, arguments);
    } catch (NoSuchMethodException ignored) {
      return null;
    }
  }
}
