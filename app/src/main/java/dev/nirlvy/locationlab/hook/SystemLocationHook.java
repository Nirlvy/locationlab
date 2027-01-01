package dev.nirlvy.locationlab.hook;

import android.content.Context;
import android.location.Location;
import android.os.*;
import de.robv.android.xposed.*;
import dev.nirlvy.locationlab.MockFix;
import dev.nirlvy.locationlab.RootTestScope;
import dev.nirlvy.locationlab.SessionProvider;
import dev.nirlvy.locationlab.SessionStore;
import dev.nirlvy.locationlab.access.LocationSources;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.GlobalScope;
import dev.nirlvy.locationlab.core.Lease;
import dev.nirlvy.locationlab.core.SettingsMask;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/** Per-recipient copies inside the system location service; never changes the provider's cache. */
final class SystemLocationHook {
  private record State(
      Coordinate point,
      boolean rootActive,
      boolean mockMask,
      long beat,
      int ownerUid,
      Set<Integer> providerUids,
      RootTestScope audience) {}

  private static final State OFF = new State(null, false, false, 0, -1, Set.of(), null);
  private static volatile State state = OFF;
  private static final AtomicBoolean started = new AtomicBoolean();
  private static final AtomicInteger replacements = new AtomicInteger();
  private static volatile boolean debug;
  private static volatile String error = "";
  private static int routes;
  private static volatile boolean safetyReady;
  // Only the session worker creates these results. Do not count them again as provider fixes.
  private static volatile Object periodicResult;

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
                start(context, p.thisObject);
              } catch (Throwable e) {
                XposedBridge.log("DingDian: system context unavailable");
              }
            }
          });
      String manager = "com.android.server.location.provider.LocationProviderManager";
      // Do not install any location path unless the existing emergency exclusion is available.
      // Keep the status channel alive so the controller can explain the incompatibility.
      safetyReady = EmergencyCheck.available(Build.VERSION.SDK_INT, loader, manager);
      if (!safetyReady) return;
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
                  if (s == null
                      || p.args.length != 1
                      || p.args[0] == null
                      || p.args[0] == periodicResult) return;
                  Object registration = p.thisObject;
                  Object owner = XposedHelpers.getObjectField(registration, "this$0");
                  if (!eligible(owner, registration, s)) return;
                  if (s.rootActive && s.point != null) {
                    // The original method still performs expiry, coarse-location and AppOps checks.
                    Object copy = XposedHelpers.callMethod(p.args[0], "deepCopy");
                    List<?> fixes = (List<?>) XposedHelpers.callMethod(copy, "asList");
                    MockFix.Sample sample = MockFix.Sample.next();
                    for (Object fix : fixes)
                      if (fix instanceof Location l) MockFix.fill(l, s.point, sample);
                    p.args[0] = copy;
                    if (debug) replacements.addAndGet(fixes.size());
                  } else if (s.mockMask) {
                    List<?> incoming = (List<?>) XposedHelpers.callMethod(p.args[0], "asList");
                    if (!hasMock(incoming)) return;
                    Object copy = XposedHelpers.callMethod(p.args[0], "deepCopy");
                    List<?> fixes = (List<?>) XposedHelpers.callMethod(copy, "asList");
                    for (Object fix : fixes) if (fix instanceof Location l) clearMock(l);
                    p.args[0] = copy;
                    if (debug) replacements.addAndGet(fixes.size());
                  }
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
                if (s.rootActive && s.point != null) {
                  Location copy = new Location(original);
                  MockFix.fill(copy, s.point);
                  // Re-apply Android's precision limit after replacing a permitted cached result.
                  Object permitted =
                      XposedHelpers.callMethod(p.thisObject, "getPermittedLocation", copy, p.args[2]);
                  if (permitted instanceof Location) {
                    p.setResult(permitted);
                    if (debug) replacements.incrementAndGet();
                  }
                } else if (s.mockMask) {
                  // Align external cached reads with the active target while stripping platform
                  // mock flags and preserving Android's coarse/fine permission precision.
                  if (s.point != null) {
                    Location copy = new Location(original);
                    MockFix.fill(copy, s.point);
                    clearMock(copy);
                    Object permitted =
                        XposedHelpers.callMethod(
                            p.thisObject, "getPermittedLocation", copy, p.args[2]);
                    if (permitted instanceof Location) {
                      p.setResult(permitted);
                      if (debug) replacements.incrementAndGet();
                    }
                  } else if (LocationSources.mock(original)) {
                    Location copy = new Location(original);
                    clearMock(copy);
                    p.setResult(copy);
                    if (debug) replacements.incrementAndGet();
                  }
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

  private static boolean hasMock(List<?> fixes) {
    if (fixes == null) return false;
    for (Object fix : fixes) {
      if (fix instanceof Location l && LocationSources.mock(l)) return true;
    }
    return false;
  }

  static void clearMock(Location fix) {
    if (Build.VERSION.SDK_INT >= 31) fix.setMock(false);
  }

  static boolean shouldMaskSettings(int callingUid) {
    State s = live();
    if (s == null) return false;
    if (!SettingsMask.shouldMaskCaller(callingUid, s.ownerUid)) return false;
    return s.audience == null || !s.audience.restricted() || callingUid == s.audience.uid();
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
    long now = SystemClock.elapsedRealtime();
    return Lease.alive(s.rootActive || s.mockMask, s.beat, now, 3500) ? s : null;
  }

  private static boolean eligible(Object manager, Object registration, State s) {
    return eligible(
        manager,
        XposedHelpers.callMethod(registration, "getIdentity"),
        XposedHelpers.callMethod(registration, "getRequest"),
        s);
  }

  private static boolean eligible(Object manager, Object identity, Object request, State s) {
    int uid = (int) XposedHelpers.callMethod(identity, "getUid");
    String pkg = (String) XposedHelpers.callMethod(identity, "getPackageName");
    if (!s.audience.permits(uid, pkg)) return false;
    boolean bypass = (boolean) XposedHelpers.callMethod(request, "isBypass");
    Object emergencyHelper = XposedHelpers.getObjectField(manager, "mEmergencyHelper");
    boolean emergency = (boolean) XposedHelpers.callMethod(emergencyHelper, "isInEmergency", 0L);
    return GlobalScope.replace(
        uid, s.ownerUid, pkg, SessionStore.PACKAGE, bypass, emergency, s.providerUids);
  }

  private static State snapshot(Object service, Bundle result) {
    if (result == null) return OFF;
    int ownerUid = result.getInt("owner_uid", -1);
    if (ownerUid < 0) return OFF;
    boolean rootActive = result.getBoolean("active");
    boolean mockMask = !rootActive && result.getBoolean("mock_mask");
    if (!rootActive && !mockMask) return OFF;
    RootTestScope audience =
        rootActive ? RootTestScope.readFrom(result, ownerUid) : RootTestScope.ALL;
    if (audience == null) return OFF;
    // Resolve provider identities outside the listener locks. Never feed a provider its
    // own simulated input: another provider could otherwise cache that copy as a new fix.
    Set<Integer> excluded = new HashSet<>();
    for (String name : new String[] {"gps", "network", "fused", "passive"}) {
      Object manager = XposedHelpers.callMethod(service, "getLocationProviderManager", name);
      if (manager == null) continue;
      Object identity = XposedHelpers.callMethod(manager, "getProviderIdentity");
      if (identity != null) excluded.add((int) XposedHelpers.callMethod(identity, "getUid"));
    }
    Coordinate point = null;
    if (result.containsKey("lat") && result.containsKey("lon")) {
      point =
          new Coordinate(result.getDouble("lat", Double.NaN), result.getDouble("lon", Double.NaN));
    }
    if (rootActive && point == null) return OFF;
    return new State(
        point, rootActive, mockMask, result.getLong("beat"), ownerUid, Set.copyOf(excluded), audience);
  }

  // Use the normal active-registration multiplexer. acceptLocationChange still enforces
  // expiry, permission precision, minimum interval/distance, AppOps and update limits.
  // Never call listener transports, update the provider cache or create a registration.
  private static int offer(
      Object service,
      Class<?> resultType,
      String provider,
      State s,
      long wallTime,
      long elapsedNanos,
      MockFix.Sample sample) {
    Object manager = XposedHelpers.callMethod(service, "getLocationProviderManager", provider);
    if (manager == null) return 0;
    Location fix = new Location(provider);
    fix.setTime(wallTime);
    fix.setElapsedRealtimeNanos(elapsedNanos);
    MockFix.fill(fix, s.point, sample);
    Object result = XposedHelpers.callStaticMethod(resultType, "wrap", List.of(fix));
    int[] accepted = {0};
    Function<Object, Object> operation =
        registration -> {
          if (live() != s || !eligible(manager, registration, s)) return null;
          Object op = XposedHelpers.callMethod(registration, "acceptLocationChange", result);
          if (op != null) accepted[0]++;
          return op;
        };
    periodicResult = result;
    try {
      XposedHelpers.callMethod(manager, "deliverToListeners", operation);
    } finally {
      periodicResult = null;
    }
    return accepted[0];
  }

  private static void start(Context context, Object service) {
    if (!started.compareAndSet(false, true)) return;
    HandlerThread thread = new HandlerThread("location-sys-sync");
    thread.start();
    Handler worker = new Handler(thread.getLooper());
    worker.post(
        new Runnable() {
          private Class<?> resultType =
              Build.VERSION.SDK_INT >= 31
                  ? XposedHelpers.findClassIfExists(
                      "android.location.LocationResult", Location.class.getClassLoader())
                  : null;
          private long reportedSession, reportedPoint;
          private int accepted;

          @Override
          public void run() {
            long next = SystemClock.uptimeMillis() + 1000;
            try {
              Bundle report = new Bundle();
              report.putString("module_version", dev.nirlvy.locationlab.BuildConfig.VERSION_NAME);
              report.putBoolean("system_safe", safetyReady);
              report.putBoolean("system_fault", !error.isEmpty());
              report.putInt("system_routes", routes);
              report.putBoolean("system_periodic", safetyReady && resultType != null);
              // A receipt denotes system acceptance only. No client identity or location is sent.
              report.putLong("periodic_session", reportedSession);
              report.putLong("periodic_applied", reportedPoint);
              report.putBoolean("point_accepted", accepted > 0);
              if (debug) {
                report.putInt("system_replacements", replacements.getAndSet(0));
                report.putString("system_error", error);
                report.putInt("periodic_count", accepted);
              }
              accepted = 0;
              Bundle result =
                  context.getContentResolver().call(SessionProvider.URI, "read", null, report);
              debug = result != null && result.getBoolean("debug");
              if (!safetyReady || !error.isEmpty()) {
                state = OFF;
                if (result != null && result.getBoolean("reset_fault")) error = "";
                return;
              }
              try {
                state = snapshot(service, result);
              } catch (Throwable unavailable) {
                state = OFF;
                resultType = null;
                error = "无法核实系统定位服务 · " + unavailable.getClass().getSimpleName();
              }
              State s = live();
              if (s != null && s.rootActive && s.point != null && resultType != null && result.getBoolean("periodic")) {
                reportedSession = result.getLong("started");
                reportedPoint = result.getLong("applied");
                long wallTime = System.currentTimeMillis();
                long elapsedNanos = SystemClock.elapsedRealtimeNanos();
                MockFix.Sample frame = MockFix.Sample.next();
                try {
                  for (String name : new String[] {"gps", "network", "fused"}) {
                    accepted += offer(service, resultType, name, s, wallTime, elapsedNanos, frame);
                  }
                  // Passive subscriptions only receive a copy when an active request was served.
                  if (accepted > 0)
                    accepted += offer(service, resultType, "passive", s, wallTime, elapsedNanos, frame);
                } catch (Throwable unsupported) {
                  // Vendor-specific dispatch contracts must fall back to ordinary provider events.
                  resultType = null;
                  error = "定时更新不可用 · " + unsupported.getClass().getSimpleName();
                }
              }
            } catch (Throwable e) {
              debug = false;
              state = OFF;
            } finally {
              worker.postAtTime(this, Math.max(next, SystemClock.uptimeMillis() + 50));
            }
          }
        });
  }
}
