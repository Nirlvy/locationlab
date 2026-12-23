package dev.nirlvy.locationlab;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.location.*;
import android.location.provider.ProviderProperties;
import android.os.*;
import dev.nirlvy.locationlab.access.AccessChecks;
import dev.nirlvy.locationlab.access.DebugOptions;
import dev.nirlvy.locationlab.access.LocationSources;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.LocationMode;
import dev.nirlvy.locationlab.core.RootUpdates;
import java.util.*;

public final class LocationSessionService extends Service {
  public static final String APPLY = "apply", STOP = "stop";
  private final Handler handler = new Handler(Looper.getMainLooper());
  private LocationManager manager;
  private MockProviders providers;
  private Coordinate point;
  private LocationMode mode;
  private boolean running;
  private GoogleMockController google;
  private ScreenOffGuard screen;
  private RootLocationRequests rootRequests;
  private CompatibilityTrial trial;
  private long wallTime, elapsedNanos, nextProviderCheck;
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

  private boolean updateScreen(long now) {
    boolean interactive = screen.isInteractive();
    if (trial != null) trial.observeScreen(now, interactive);
    screen.update(interactive, now);
    SessionStore.screenStatus = screen.status();
    return interactive;
  }

  private void beginFrame() {
    wallTime = System.currentTimeMillis();
    elapsedNanos = SystemClock.elapsedRealtimeNanos();
  }

  private final Runnable tick =
      new Runnable() {
        public void run() {
          if (!running) return;
          long next = SystemClock.uptimeMillis() + mode.intervalMillis();
          try {
            long now = SystemClock.elapsedRealtime();
            if (trial != null
                && (trial.expired(now) || !DebugOptions.enabled(LocationSessionService.this))) {
              finish("");
              return;
            }
            if (!AccessChecks.granted(
                LocationSessionService.this, Manifest.permission.ACCESS_FINE_LOCATION))
              throw new IllegalStateException("精确位置授权已撤销，请重新授权");
            if (!manager.isLocationEnabled()) throw new IllegalStateException("系统定位已关闭，模拟已停止");
            if (!SessionStore.modules.allows(mode, now))
              throw new IllegalStateException("Root 模块连接已断开，请检查作用域后重试");
            boolean interactive = updateScreen(now);
            if (mode.usesMock) {
              if (trial != null) trial.sample(now, interactive, point);
              boolean checkProviders = now >= nextProviderCheck;
              if (checkProviders) nextProviderCheck = now + 5000;
              beginFrame();
              providers.push(checkProviders);
              reportProviders();
              google.push(point);
            } else {
              // A periodic system module works without turning on a separate GPS request.
              rootRequests.update(!SessionStore.periodic(now), now);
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
    google.stop();
    providers =
        new MockProviders(
            new PlatformDriver(), SessionStore.prefs(this).getStringSet("owned", Set.of()));
    providers.cleanup();
    SessionStore.stop(this, "");
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int id) {
    if (intent == null || STOP.equals(intent.getAction())) {
      finish("");
      return START_NOT_STICKY;
    }
    try {
      Coordinate candidate =
          new Coordinate(
              intent.getDoubleExtra("lat", Double.NaN), intent.getDoubleExtra("lon", Double.NaN));
      LocationMode requestedMode = LocationMode.from(intent.getStringExtra("mode"));
      if (requestedMode == null) throw new IllegalArgumentException("未知模式");
      if (!SessionStore.modules.allows(requestedMode, SystemClock.elapsedRealtime()))
        throw new IllegalStateException("未连接可用的 Root 模块，请检查作用域或选择无 Root 模式");
      if (running && mode != requestedMode) throw new IllegalStateException("停止后才能切换模式");
      if (!manager.isLocationEnabled()) throw new IllegalStateException("请先打开系统定位");
      if (!AccessChecks.granted(this, Manifest.permission.ACCESS_FINE_LOCATION))
        throw new SecurityException("请在权限检查中允许精确位置");
      if (!running && providers.needsCleanup())
        throw new IllegalStateException("上次模拟尚未清理，请恢复模拟位置授权后点停止");
      int seconds = intent.getIntExtra("test_seconds", 0);
      boolean timed = trial != null || seconds != 0;
      if (timed && !DebugOptions.enabled(this)) throw new IllegalStateException("限时测试需要开启 Debug");
      NotificationManager nm = getSystemService(NotificationManager.class);
      nm.createNotificationChannel(
          new NotificationChannel("simulation", "定位模拟", NotificationManager.IMPORTANCE_LOW));
      PendingIntent stop =
          PendingIntent.getService(
              this,
              2,
              new Intent(this, LocationSessionService.class).setAction(STOP),
              PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
      PendingIntent open =
          PendingIntent.getActivity(
              this,
              1,
              new Intent(this, MainActivity.class),
              PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
      Notification n =
          new Notification.Builder(this, "simulation")
              .setSmallIcon(R.drawable.ic_location)
              .setContentTitle(
                  timed ? "定点正在测试兼容性" : requestedMode.usesMock ? "定点正在模拟位置" : "定点的 Root 模块正在运行")
              .setContentText(
                  timed
                      ? "计时结束自动停止，也可随时停止"
                      : requestedMode.usesMock ? "点此核对模拟位置，停止后恢复系统定位" : "点击返回，可随时停止定位模拟")
              .setContentIntent(open)
              .setOngoing(true)
              .addAction(new Notification.Action.Builder(null, "停止", stop).build())
              .build();
      if (Build.VERSION.SDK_INT >= 29)
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
      else startForeground(1, n);
      point = candidate;
      if (!running) {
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
        if (seconds != 0)
          trial =
              new CompatibilityTrial(
                  this,
                  seconds,
                  intent.getBooleanExtra("test_example", false),
                  new ArrayList<>(
                      new TreeSet<>(SessionStore.prefs(this).getStringSet("owned", Set.of()))),
                  () -> finish(""));
      }
      mode = requestedMode;
      SessionStore.update(this, point, mode, intent.getBooleanExtra("source_isolation", false));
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
    if (!prefs.getString("provider_warning", "").equals(warning))
      prefs.edit().putString("provider_warning", warning).apply();
  }

  private final class PlatformDriver implements MockProviders.Driver {
    @Override
    public boolean allowed() {
      return AccessChecks.mockAllowed(LocationSessionService.this);
    }

    @Override
    public void add(String name) {
      if (Build.VERSION.SDK_INT >= 31) {
        ProviderProperties props =
            new ProviderProperties.Builder()
                .setHasAltitudeSupport(true)
                .setHasSpeedSupport(true)
                .setHasBearingSupport(true)
                .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
                .setAccuracy(ProviderProperties.ACCURACY_FINE)
                .build();
        manager.addTestProvider(name, props);
      } else {
        // SDK 37 requires the ProviderProperties constants here. Both inline to the
        // legacy values Criteria.POWER_LOW = 1 and Criteria.ACCURACY_FINE = 1.
        manager.addTestProvider(
            name,
            false,
            false,
            false,
            false,
            true,
            true,
            true,
            ProviderProperties.POWER_USAGE_LOW,
            ProviderProperties.ACCURACY_FINE);
      }
    }

    @Override
    public void publish(String name) {
      manager.setTestProviderLocation(name, MockFix.create(name, point, wallTime, elapsedNanos));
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
    handler.removeCallbacks(tick);
    if (screen != null) {
      screen.release();
      unregisterReceiver(display);
      SessionStore.screenStatus = screen.status();
      screen = null;
    }
    if (trial != null) {
      trial.end();
      trial = null;
    }
    if (rootRequests != null) {
      rootRequests.stop();
      rootRequests = null;
      SessionStore.rootUpdates = null;
    }
    SessionStore.screenStatus = "";
    google.stop();
  }

  private void finish(String error) {
    stopUpdates();
    SessionStore.stop(this, error);
    providers.cleanup();
    if (providers.needsCleanup())
      SessionStore.prefs(this)
          .edit()
          .putString(
              "error",
              AccessChecks.mockAllowed(this)
                  ? "部分模拟通道未能清理，请重试停止 · " + providers.warnings()
                  : "请先恢复定点的模拟位置授权，再点停止清理")
          .apply();
    stopForeground(STOP_FOREGROUND_REMOVE);
    stopSelf();
  }

  @Override
  public void onTaskRemoved(Intent rootIntent) {
    finish("");
  }

  @Override
  public void onDestroy() {
    stopUpdates();
    SessionStore.stop(this, SessionStore.prefs(this).getString("error", ""));
    providers.cleanup();
    super.onDestroy();
  }

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }
}
