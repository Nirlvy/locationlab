package dev.nirlvy.locationlab.hook;

import android.content.Context;
import android.location.Location;
import android.os.*;
import de.robv.android.xposed.*;
import dev.nirlvy.locationlab.SessionProvider;
import dev.nirlvy.locationlab.SessionStore;
import dev.nirlvy.locationlab.core.GlobalScope;
import dev.nirlvy.locationlab.core.Lease;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Per-recipient copies inside the system location service; never changes the provider's cache. */
final class SystemLocationHook {
  private record State(boolean active, double lat, double lon, long beat, int ownerUid) {}

  private static volatile State state = new State(false, 0, 0, 0, -1);
  private static final AtomicBoolean started = new AtomicBoolean();
  private static final AtomicInteger replacements = new AtomicInteger();
  private static volatile String error = "";
  private static int routes;

  static void install(ClassLoader loader) {
    try {
      Class<?> service =
          XposedHelpers.findClass("com.android.server.location.LocationManagerService", loader);
      XposedBridge.hookAllMethods(
          service,
          "onSystemReady",
          new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
              try {
                Context context = (Context) XposedHelpers.getObjectField(p.thisObject, "mContext");
                start(context);
              } catch (Throwable e) {
                XposedBridge.log("DingDian: system context unavailable");
              }
            }
          });
      String manager = "com.android.server.location.provider.LocationProviderManager";
      for (String name :
          new String[] {"$LocationRegistration", "$GetCurrentLocationListenerRegistration"}) {
        hook(
            loader,
            manager + name,
            "acceptLocationChange",
            new XC_MethodHook() {
              @Override
              protected void beforeHookedMethod(MethodHookParam p) {
                try {
                  State s = live();
                  if (s == null || p.args.length != 1 || p.args[0] == null) return;
                  Object registration = p.thisObject;
                  Object owner = XposedHelpers.getObjectField(registration, "this$0");
                  Object identity = XposedHelpers.callMethod(registration, "getIdentity");
                  Object request = XposedHelpers.callMethod(registration, "getRequest");
                  if (!eligible(owner, identity, request, s)) return;
                  // The original method still performs expiry, coarse-location and AppOps checks.
                  Object copy = XposedHelpers.callMethod(p.args[0], "deepCopy");
                  List<?> fixes = (List<?>) XposedHelpers.callMethod(copy, "asList");
                  for (Object fix : fixes) if (fix instanceof Location l) apply(l, s);
                  p.args[0] = copy;
                  replacements.addAndGet(fixes.size());
                } catch (Throwable failure) {
                  error = failure.getClass().getSimpleName();
                  /* An OEM mismatch leaves the original delivery intact. */
                }
              }
            });
      }
      hook(
          loader,
          manager,
          "getLastLocation",
          new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
              try {
                State s = live();
                if (s == null
                    || p.hasThrowable()
                    || !(p.getResult() instanceof Location original)
                    || p.args.length != 3) return;
                if (!eligible(p.thisObject, p.args[1], p.args[0], s)) return;
                Location copy = new Location(original);
                apply(copy, s);
                // Re-apply Android's precision limit after replacing a permitted cached result.
                Object permitted =
                    XposedHelpers.callMethod(p.thisObject, "getPermittedLocation", copy, p.args[2]);
                if (permitted instanceof Location) {
                  p.setResult(permitted);
                  replacements.incrementAndGet();
                }
              } catch (Throwable failure) {
                error = failure.getClass().getSimpleName();
              }
            }
          });
    } catch (Throwable e) {
      XposedBridge.log("DingDian: system location hooks unavailable");
    }
  }

  private static void hook(ClassLoader loader, String name, String method, XC_MethodHook callback) {
    try {
      Class<?> type = XposedHelpers.findClass(name, loader);
      boolean installed = false;
      for (Method candidate : type.getDeclaredMethods()) {
        if (candidate.getName().equals(method)) {
          XposedBridge.hookMethod(candidate, callback);
          installed = true;
        }
      }
      // Overloads of the same entry point are one delivery route.
      if (installed) routes++;
    } catch (Throwable e) {
      XposedBridge.log("DingDian: unavailable system route " + name + "." + method);
    }
  }

  private static State live() {
    State s = state;
    return Lease.alive(s.active, s.beat, SystemClock.elapsedRealtime(), 3500) ? s : null;
  }

  private static boolean eligible(Object manager, Object identity, Object request, State s) {
    int uid = (int) XposedHelpers.callMethod(identity, "getUid");
    String pkg = (String) XposedHelpers.callMethod(identity, "getPackageName");
    boolean bypass = (boolean) XposedHelpers.callMethod(request, "isBypass");
    Object emergencyHelper = XposedHelpers.getObjectField(manager, "mEmergencyHelper");
    boolean emergency = (boolean) XposedHelpers.callMethod(emergencyHelper, "isInEmergency", 0L);
    return GlobalScope.replace(uid, s.ownerUid, pkg, SessionStore.PACKAGE, bypass, emergency);
  }

  private static void apply(Location l, State s) {
    l.setLatitude(s.lat);
    l.setLongitude(s.lon);
    l.setAccuracy(5);
    l.setAltitude(0);
    l.setSpeed(0);
    l.setBearing(0);
  }

  private static void start(Context context) {
    if (!started.compareAndSet(false, true)) return;
    HandlerThread thread = new HandlerThread("DingDianSystemSession");
    thread.start();
    Handler worker = new Handler(thread.getLooper());
    worker.post(
        new Runnable() {
          @Override
          public void run() {
            try {
              Bundle report = new Bundle();
              report.putString("module_version", dev.nirlvy.locationlab.BuildConfig.VERSION_NAME);
              report.putInt("system_routes", routes);
              report.putInt("system_replacements", replacements.getAndSet(0));
              report.putString("system_error", error);
              Bundle result =
                  context.getContentResolver().call(SessionProvider.URI, "read", null, report);
              state =
                  result == null
                      ? new State(false, 0, 0, 0, -1)
                      : new State(
                          result.getBoolean("active"),
                          result.getDouble("lat"),
                          result.getDouble("lon"),
                          result.getLong("beat"),
                          result.getInt("owner_uid", -1));
            } catch (Throwable e) {
              state = new State(false, 0, 0, 0, -1);
            }
            worker.postDelayed(this, 1000);
          }
        });
  }
}
