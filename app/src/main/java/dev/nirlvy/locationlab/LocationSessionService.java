package dev.nirlvy.locationlab;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.location.*;
import android.location.provider.ProviderProperties;
import android.net.Uri;
import android.os.*;
import dev.nirlvy.locationlab.access.AccessChecks;
import dev.nirlvy.locationlab.access.LocationSources;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.LocationMode;
import dev.nirlvy.locationlab.core.RootAvailability;
import dev.nirlvy.locationlab.core.RootUpdates;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class LocationSessionService extends Service {
  public static final String APPLY = "apply", STOP = "stop", RETRY = "retry";
  private static final String START_AFTER = "start_after", UPDATE_SESSION = "update_session";
  private static final String STOP_SESSION = "stop_session";
  private final Handler handler = new Handler(Looper.getMainLooper());
  private LocationManager manager;
  private MockProviders providers;
  private Coordinate point;
  private LocationMode mode;
  private Uri notificationStop;
  private boolean running, retryMissing;
  private long nextRetry;
  private GoogleMockController google;
  private ScreenOffGuard screen;
  private RootLocationRequests rootRequests;
  private long wallTime, elapsedNanos, nextProviderCheck;
  private MockFix.Sample frameSample;

  static Intent applyIntent(Context context, Coordinate point, LocationMode mode) {
    var config = context.getSharedPreferences("config", Context.MODE_PRIVATE);
    return new Intent(context, LocationSessionService.class)
        .setAction(APPLY)
        .putExtra(
            SessionStore.running() ? UPDATE_SESSION : START_AFTER,
            SessionStore.prefs(context).getLong("started", 0))
        .putExtra("lat", point.latitude())
        .putExtra("lon", point.longitude())
        .putExtra("mode", mode.id)
        .putExtra("source_isolation", config.getBoolean("source_isolation", false))
        .putExtra("wifi_isolation", config.getBoolean("wifi_isolation", false));
  }

  static Intent stopIntent(Context context) {
    return new Intent(context, LocationSessionService.class)
        .setAction(STOP)
        .putExtra(STOP_SESSION, SessionStore.prefs(context).getLong("started", 0));
  }

  private boolean matchesStop(Intent intent) {
    if (intent.getData() != null) return intent.getData().equals(notificationStop);
    return intent.getLongExtra(STOP_SESSION, -1) == SessionStore.prefs(this).getLong("started", 0);
  }

  private final BroadcastReceiver display =
      new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
          if (!running || screen == null) return;
          updateScreen(SystemClock.elapsedRealtime());
        }
      };

  private void startScreenGuard() {
    IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
    filter.addAction(Intent.ACTION_SCREEN_OFF);
    ScreenOffGuard guard = new ScreenOffGuard(this);
    registerReceiver(display, filter);
    screen = guard;
  }

  private void updateScreen(long now) {
    boolean interactive = screen.isInteractive();
    screen.update(interactive, now);
    SessionStore.screenStatus = screen.status();
  }

  private void beginFrame() {
    wallTime = System.currentTimeMillis();
    elapsedNanos = SystemClock.elapsedRealtimeNanos();
    frameSample = MockFix.Sample.next();
  }

  static long tickIntervalMillis(LocationMode mode, Random random) {
    long base = mode.intervalMillis();
    return mode.usesMock ? base + random.nextInt(121) - 60 : base;
  }

  private void checkRestrictedScope(
      RootTestScope scope, RootAvailability.Snapshot connection, long now, boolean force) {
    if (!scope.restricted()) return;
    if (connection.state() != RootAvailability.State.SYSTEM)
      throw new IllegalStateException("限定测试范围需要系统模块，请检查连接后重试");
    if (force || now >= nextProviderCheck) {
      scope.requireAvailable(this);
      nextProviderCheck = now + 5000;
    }
  }

  private final Runnable tick =
      new Runnable() {
        public void run() {
          if (!running) return;
          // The home screen revokes the session synchronously. A tick can beat the STOP intent.
          if (!SessionStore.running()) {
            finish("");
            return;
          }
          long next =
              SystemClock.uptimeMillis() + tickIntervalMillis(mode, ThreadLocalRandom.current());
          try {
            long now = SystemClock.elapsedRealtime();
            if (!AccessChecks.granted(
                LocationSessionService.this, Manifest.permission.ACCESS_FINE_LOCATION))
              throw new IllegalStateException("精确位置授权已撤销，请重新授权");
            if (!manager.isLocationEnabled()) throw new IllegalStateException("系统定位已关闭，模拟已停止");
            var connection = SessionStore.currentConnection();
            if (!connection.allows(mode))
              throw new IllegalStateException(SessionStore.moduleIssue(connection.state()));
            updateScreen(now);
            if (mode.usesMock) {
              boolean checkProviders = now >= nextProviderCheck;
              if (checkProviders) nextProviderCheck = now + 5000;
              beginFrame();
              boolean retry = retryMissing && providers.canRetry() && now >= nextRetry;
              retryMissing = false;
              if (retry) nextRetry = now + 1000;
              providers.push(checkProviders, retry);
              reportProviders();
              google.push(point, wallTime, elapsedNanos, frameSample);
            } else {
              checkRestrictedScope(SessionStore.audience, connection, now, false);
              // A periodic system module works without turning on a separate GPS request.
              rootRequests.update(!SessionStore.observePeriodic(connection));
            }
            SessionStore.pulse();
            // Include binder work in the interval, and never emit a catch-up burst.
            handler.postAtTime(this, Math.max(next, SystemClock.uptimeMillis() + 50));
          } catch (Exception e) {
            finish("定位已停止：" + e.getMessage());
          }
        }
      };

  @Override
  public void onCreate() {
    super.onCreate();
    manager = getSystemService(LocationManager.class);
    google = GoogleMockController.get(this);
    providers =
        new MockProviders(
            new PlatformDriver(), SessionStore.prefs(this).getStringSet("owned", Set.of()));
    providers.cleanup();
    SessionStore.stop(this, "");
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int id) {
    if (intent == null || STOP.equals(intent.getAction())) {
      // A stopped service still accepts explicit cleanup, including after process recreation.
      if (!running || (intent != null && matchesStop(intent))) finish("");
      return START_NOT_STICKY;
    }
    if (RETRY.equals(intent.getAction())) {
      // A dialog from an older session must never start a session or change its point.
      if (!running) stopSelf(id);
      else if (mode.usesMock
          && SessionStore.active(this)
          && providers.canRetry()
          && intent.getLongExtra("retry_session", -1)
              == SessionStore.prefs(this).getLong("started", 0))
        retryMissing = true; // Merge clicks into the next regular frame, with normal authorization.
      return START_NOT_STICKY;
    }
    try {
      if (!APPLY.equals(intent.getAction())) throw new IllegalArgumentException("未知定位操作");
      // Starts target an idle generation; updates target the current running generation.
      // Between the UI's revocation and the STOP command neither operation is valid.
      if (running != SessionStore.running()
          || intent.getLongExtra(running ? UPDATE_SESSION : START_AFTER, -1)
              != SessionStore.prefs(this).getLong("started", 0)) {
        if (!running) stopSelf(id);
        return START_NOT_STICKY;
      }
      if (!running && (google.needsCleanup() || SessionStore.rootWaitMillis(this) > 0)) {
        finish("");
        return START_NOT_STICKY;
      }
      Coordinate candidate =
          new Coordinate(
              intent.getDoubleExtra("lat", Double.NaN), intent.getDoubleExtra("lon", Double.NaN));
      LocationMode requestedMode = LocationMode.from(intent.getStringExtra("mode"));
      if (requestedMode == null) throw new IllegalArgumentException("未知模式");
      var connection = SessionStore.currentConnection();
      if (!connection.allows(requestedMode))
        throw new IllegalStateException(
            SessionStore.moduleIssue(connection.state()) + "，可选择无 Root 模式");
      if (running && mode != requestedMode) throw new IllegalStateException("停止后才能切换模式");
      if (!manager.isLocationEnabled()) throw new IllegalStateException("请先打开系统定位");
      if (!AccessChecks.granted(this, Manifest.permission.ACCESS_FINE_LOCATION))
        throw new SecurityException("请在权限检查中允许精确位置");
      if (!running && providers.needsCleanup())
        throw new IllegalStateException("上次模拟尚未清理，请恢复模拟位置授权后点停止");
      if (requestedMode.usesModule)
        checkRestrictedScope(
            running ? SessionStore.audience : RootTestScope.selected(this),
            connection,
            SystemClock.elapsedRealtime(),
            true);
      NotificationManager nm = getSystemService(NotificationManager.class);
      nm.createNotificationChannel(
          new NotificationChannel("simulation", "定位模拟", NotificationManager.IMPORTANCE_LOW));
      // Extras do not distinguish PendingIntents. Allocate the identity before startForeground
      // and keep it across point changes, while the session's "started" time is recorded later.
      if (!running) notificationStop = Uri.parse("locus://stop/" + UUID.randomUUID());
      PendingIntent stop =
          PendingIntent.getService(
              this,
              2,
              new Intent(this, LocationSessionService.class)
                  .setAction(STOP)
                  .setData(notificationStop),
              PendingIntent.FLAG_IMMUTABLE);
      PendingIntent open =
          PendingIntent.getActivity(
              this,
              1,
              new Intent(this, MainActivity.class),
              PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
      Notification n =
          new Notification.Builder(this, "simulation")
              .setSmallIcon(R.drawable.ic_location)
              .setContentTitle(requestedMode.usesMock ? "栖点正在模拟位置" : "栖点的 Root 模块正在运行")
              .setContentText(requestedMode.usesMock ? "点此核对模拟位置，停止后恢复系统定位" : "点击返回，可随时停止定位模拟")
              .setContentIntent(open)
              .setOngoing(true)
              .addAction(new Notification.Action.Builder(null, "停止", stop).build())
              .build();
      if (Build.VERSION.SDK_INT >= 29)
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
      else startForeground(1, n);
      point = candidate;
      retryMissing = running && requestedMode.usesMock && providers.canRetry();
      if (!running) {
        nextRetry = 0;
        if (requestedMode.usesMock) {
          beginFrame();
          providers.start(LocationSources.system(manager));
          nextProviderCheck = SystemClock.elapsedRealtime() + 5000;
          reportProviders();
          google.start();
        } else {
          SessionStore.rootUpdates = new RootUpdates();
          rootRequests = new RootLocationRequests(manager, SessionStore.rootUpdates);
        }
        startScreenGuard();
      }
      mode = requestedMode;
      SessionStore.update(
          this,
          point,
          mode,
          intent.getBooleanExtra("source_isolation", false),
          intent.getBooleanExtra("wifi_isolation", false));
      handler.removeCallbacks(tick);
      running = true;
      tick.run();
    } catch (Exception e) {
      finish("启动失败：" + e.getMessage());
    }
    return START_NOT_STICKY;
  }

  private void reportProviders() {
    var prefs = SessionStore.prefs(this);
    String warning = providers.warnings();
    if (!warning.equals(prefs.getString("provider_warning", ""))
        || providers.canRetry() != prefs.getBoolean("provider_retryable", false)
        || !providers.requested().equals(prefs.getStringSet("provider_requested", Set.of())))
      prefs
          .edit()
          .putString("provider_warning", warning)
          .putBoolean("provider_retryable", providers.canRetry())
          .putStringSet("provider_requested", providers.requested())
          .apply();
  }

  record MirroredProperties(
      boolean requiresNetwork,
      boolean requiresSatellite,
      boolean requiresCell,
      boolean hasMonetaryCost,
      boolean supportsAltitude,
      boolean supportsSpeed,
      boolean supportsBearing,
      int powerUsage,
      int accuracy) {
    // ProviderProperties constants (POWER_USAGE_LOW=1..HIGH=3, ACCURACY_FINE=1..COARSE=2) match
    // legacy Criteria values on API 28-30.
    private static final int POWER_LOW = 1, POWER_HIGH = 3, ACC_FINE = 1, ACC_COARSE = 2;
    static final MirroredProperties FALLBACK =
        new MirroredProperties(false, false, false, false, true, true, true, POWER_LOW, ACC_FINE);

    static MirroredProperties validated(
        boolean requiresNetwork,
        boolean requiresSatellite,
        boolean requiresCell,
        boolean hasMonetaryCost,
        boolean supportsAltitude,
        boolean supportsSpeed,
        boolean supportsBearing,
        int powerUsage,
        int accuracy) {
      int power = powerUsage >= POWER_LOW && powerUsage <= POWER_HIGH ? powerUsage : POWER_LOW;
      int acc = accuracy >= ACC_FINE && accuracy <= ACC_COARSE ? accuracy : ACC_FINE;
      return new MirroredProperties(
          requiresNetwork,
          requiresSatellite,
          requiresCell,
          hasMonetaryCost,
          supportsAltitude,
          supportsSpeed,
          supportsBearing,
          power,
          acc);
    }

    ProviderProperties toPlatform() {
      if (Build.VERSION.SDK_INT < 31) return null;
      return new ProviderProperties.Builder()
          .setHasNetworkRequirement(requiresNetwork)
          .setHasSatelliteRequirement(requiresSatellite)
          .setHasCellRequirement(requiresCell)
          .setHasMonetaryCost(hasMonetaryCost)
          .setHasAltitudeSupport(supportsAltitude)
          .setHasSpeedSupport(supportsSpeed)
          .setHasBearingSupport(supportsBearing)
          .setPowerUsage(powerUsage)
          .setAccuracy(accuracy)
          .build();
    }
  }

  static MirroredProperties readReflectedProperties(Object provider) {
    if (provider == null) return null;
    try {
      Method getter = provider.getClass().getMethod("getProperties");
      Object raw = getter.invoke(provider);
      MirroredProperties fromRaw = extractProperties(raw);
      if (fromRaw != null) return fromRaw;
    } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
    }
    if (provider instanceof LocationProvider lp) {
      try {
        return MirroredProperties.validated(
            lp.requiresNetwork(),
            lp.requiresSatellite(),
            lp.requiresCell(),
            lp.hasMonetaryCost(),
            lp.supportsAltitude(),
            lp.supportsSpeed(),
            lp.supportsBearing(),
            lp.getPowerRequirement(),
            lp.getAccuracy());
      } catch (RuntimeException ignored) {
      }
    }
    return null;
  }

  private static MirroredProperties extractProperties(Object raw) {
    if (raw == null) return null;
    if (Build.VERSION.SDK_INT >= 31 && raw instanceof ProviderProperties pp) {
      return MirroredProperties.validated(
          pp.hasNetworkRequirement(),
          pp.hasSatelliteRequirement(),
          pp.hasCellRequirement(),
          pp.hasMonetaryCost(),
          pp.hasAltitudeSupport(),
          pp.hasSpeedSupport(),
          pp.hasBearingSupport(),
          pp.getPowerUsage(),
          pp.getAccuracy());
    }
    try {
      return MirroredProperties.validated(
          readBool(raw, "hasNetworkRequirement", "mRequiresNetwork"),
          readBool(raw, "hasSatelliteRequirement", "mRequiresSatellite"),
          readBool(raw, "hasCellRequirement", "mRequiresCell"),
          readBool(raw, "hasMonetaryCost", "mHasMonetaryCost"),
          readBool(raw, "hasAltitudeSupport", "mSupportsAltitude"),
          readBool(raw, "hasSpeedSupport", "mSupportsSpeed"),
          readBool(raw, "hasBearingSupport", "mSupportsBearing"),
          readInt(raw, "getPowerUsage", "mPowerRequirement"),
          readInt(raw, "getAccuracy", "mAccuracy"));
    } catch (ReflectiveOperationException | RuntimeException ignored) {
      return null;
    }
  }

  private static boolean readBool(Object target, String methodName, String fieldName)
      throws ReflectiveOperationException {
    try {
      return (boolean) target.getClass().getMethod(methodName).invoke(target);
    } catch (NoSuchMethodException missing) {
      Field field = target.getClass().getField(fieldName);
      return field.getBoolean(target);
    }
  }

  private static int readInt(Object target, String methodName, String fieldName)
      throws ReflectiveOperationException {
    try {
      return (int) target.getClass().getMethod(methodName).invoke(target);
    } catch (NoSuchMethodException missing) {
      Field field = target.getClass().getField(fieldName);
      return field.getInt(target);
    }
  }

  private ProviderProperties mirrorPlatformProperties(String name) {
    if (Build.VERSION.SDK_INT >= 31) {
      try {
        ProviderProperties direct = manager.getProviderProperties(name);
        if (direct != null) return direct;
      } catch (RuntimeException ignored) {
      }
      try {
        MirroredProperties reflected = readReflectedProperties(manager.getProvider(name));
        if (reflected != null) return reflected.toPlatform();
      } catch (RuntimeException ignored) {
      }
      return MirroredProperties.FALLBACK.toPlatform();
    }
    return null;
  }

  private MirroredProperties mirrorLegacyProperties(String name) {
    if (Build.VERSION.SDK_INT >= 30) {
      try {
        MirroredProperties reflected = readReflectedProperties(manager.getProvider(name));
        if (reflected != null) return reflected;
      } catch (RuntimeException ignored) {
      }
    }
    return MirroredProperties.FALLBACK;
  }

  private final class PlatformDriver implements MockProviders.Driver {
    @Override
    public boolean allowed() {
      return AccessChecks.mockAllowed(LocationSessionService.this);
    }

    @Override
    public void add(String name) {
      if (Build.VERSION.SDK_INT >= 31) {
        manager.addTestProvider(name, mirrorPlatformProperties(name));
      } else {
        MirroredProperties props = mirrorLegacyProperties(name);
        // SDK 37 requires the ProviderProperties constants here. Both inline to the
        // legacy values Criteria.POWER_LOW = 1 and Criteria.ACCURACY_FINE = 1.
        manager.addTestProvider(
            name,
            props.requiresNetwork(),
            props.requiresSatellite(),
            props.requiresCell(),
            props.hasMonetaryCost(),
            props.supportsAltitude(),
            props.supportsSpeed(),
            props.supportsBearing(),
            props.powerUsage(),
            props.accuracy());
      }
    }

    @Override
    public void publish(String name) {
      manager.setTestProviderLocation(
          name, MockFix.create(name, point, wallTime, elapsedNanos, frameSample));
    }

    @Override
    public boolean isEnabled(String name) {
      return LocationSources.canRequest(manager, name);
    }

    @Override
    public void enable(String name) {
      manager.setTestProviderEnabled(name, true);
    }

    @Override
    public void remove(String name) {
      manager.removeTestProvider(name);
    }

    @Override
    public void persist(Set<String> owned) {
      // Write through before touching another provider. A killed process needs this cleanup list.
      if (!SessionStore.prefs(LocationSessionService.this)
          .edit()
          .putStringSet("owned", owned)
          .commit()) throw new IllegalStateException("无法保存模拟通道清理记录");
    }
  }

  private void stopUpdates() {
    running = false;
    point = null;
    notificationStop = null;
    retryMissing = false;
    handler.removeCallbacks(tick);
    if (screen != null) {
      screen.release();
      unregisterReceiver(display);
      SessionStore.screenStatus = screen.status();
      screen = null;
    }
    if (rootRequests != null) {
      rootRequests.stop();
      rootRequests = null;
      SessionStore.rootUpdates = null;
    }
    SessionStore.screenStatus = "";
    google.stop();
  }

  private void endSession(String error) {
    SessionStore.stop(this, error);
    stopUpdates();
    providers.cleanup();
    if (providers.needsCleanup())
      SessionStore.prefs(this)
          .edit()
          .putString(
              "error",
              AccessChecks.mockAllowed(this)
                  ? "部分模拟通道未能清理，请重试停止 · " + providers.warnings()
                  : "请先恢复栖点的模拟位置授权，再点停止清理")
          .apply();
    stopForeground(STOP_FOREGROUND_REMOVE);
  }

  private void finish(String error) {
    endSession(error);
    stopSelf();
  }

  @Override
  public void onTaskRemoved(Intent rootIntent) {
    finish("");
  }

  @Override
  public void onDestroy() {
    // stopWithTask bypasses onTaskRemoved. A previous finish() already released its resources.
    if (running) endSession(SessionStore.prefs(this).getString("error", ""));
    super.onDestroy();
  }

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }
}
