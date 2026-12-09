package dev.nirlvy.locationlab;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.location.*;
import android.location.provider.ProviderProperties;
import android.os.*;
import dev.nirlvy.locationlab.access.AccessChecks;
import dev.nirlvy.locationlab.core.Coordinate;
import java.util.*;

public final class LocationSessionService extends Service {
  public static final String APPLY = "apply", STOP = "stop";
  private final Handler handler = new Handler(Looper.getMainLooper());
  private LocationManager manager;
  private final Set<String> owned = new HashSet<>();
  private Coordinate point;
  private String mode;
  private boolean running;
  private GoogleMockController google;
  private final Runnable tick =
      new Runnable() {
        public void run() {
          if (!running) return;
          try {
            if (!AccessChecks.granted(
                LocationSessionService.this, Manifest.permission.ACCESS_FINE_LOCATION))
              throw new IllegalStateException("精确位置授权已撤销，请重新授权");
            if (!manager.isLocationEnabled()) throw new IllegalStateException("系统定位已关闭，模拟已停止");
            if ("mock".equals(mode)) {
              if (!mockAllowed()) throw new IllegalStateException("模拟位置授权已撤销，请重新选择定点后清理");
              inject();
              google.push(point);
            }
            SessionStore.prefs(LocationSessionService.this)
                .edit()
                .putLong("beat", SystemClock.elapsedRealtime())
                .apply();
            handler.postDelayed(this, "mock".equals(mode) ? 500 : 1000);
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
    owned.addAll(SessionStore.prefs(this).getStringSet("owned", Set.of()));
    cleanupProviders();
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
      String requestedMode = intent.getStringExtra("mode");
      if (!"root".equals(requestedMode) && !"mock".equals(requestedMode))
        throw new IllegalArgumentException("未知模式");
      if (running && !mode.equals(requestedMode)) throw new IllegalStateException("停止后才能切换模式");
      if (!manager.isLocationEnabled()) throw new IllegalStateException("请先打开系统定位");
      if (!AccessChecks.granted(this, Manifest.permission.ACCESS_FINE_LOCATION))
        throw new SecurityException("请在权限检查中允许精确位置");
      if (!running && !owned.isEmpty()) throw new IllegalStateException("上次模拟尚未清理，请恢复模拟位置授权后点停止");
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
              .setContentTitle("定点正在运行")
              .setContentText("点击返回；可随时停止定位模拟")
              .setContentIntent(open)
              .setOngoing(true)
              .addAction(new Notification.Action.Builder(null, "停止", stop).build())
              .build();
      if (Build.VERSION.SDK_INT >= 29)
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
      else startForeground(1, n);
      point = candidate;
      if (!running && "mock".equals(requestedMode)) {
        setupProviders();
        google.start();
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

  private void setupProviders() {
    if (!mockAllowed()) throw new SecurityException("请在开发者选项中选择定点为模拟位置应用");
    // Platform fused is distinct from Google Play Services FLP.
    List<String> providers =
        new ArrayList<>(List.of(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER));
    if (manager.getAllProviders().contains(LocationManager.FUSED_PROVIDER))
      providers.add(LocationManager.FUSED_PROVIDER);
    for (String name : providers) registerProvider(name);
  }

  private void registerProvider(String name) {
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
      manager.addTestProvider(name, false, false, false, false, true, true, true,
          ProviderProperties.POWER_USAGE_LOW, ProviderProperties.ACCURACY_FINE);
    }
    owned.add(name);
    saveOwned();
    manager.setTestProviderLocation(
        name,
        MockFix.create(
            name, point, System.currentTimeMillis(), SystemClock.elapsedRealtimeNanos()));
    manager.setTestProviderEnabled(name, true);
  }

  private void inject() {
    long wallTime = System.currentTimeMillis();
    long elapsed = SystemClock.elapsedRealtimeNanos();
    for (String provider : new HashSet<>(owned)) {
      Location l = MockFix.create(provider, point, wallTime, elapsed);
      try {
        manager.setTestProviderLocation(provider, l);
      } catch (IllegalArgumentException missingProvider) {
        // Repair a removed provider once; repeated failures stop the session visibly.
        registerProvider(provider);
        manager.setTestProviderLocation(provider, l);
      }
    }
  }

  private void saveOwned() {
    SessionStore.prefs(this).edit().putStringSet("owned", new HashSet<>(owned)).commit();
  }

  private boolean mockAllowed() {
    return AccessChecks.mockAllowed(this);
  }

  private void cleanupProviders() {
    if (!owned.isEmpty() && !mockAllowed())
      return; // Android may silently ignore removal without this app-op.
    for (String name : new HashSet<>(owned)) {
      try {
        manager.removeTestProvider(name);
        owned.remove(name);
      } catch (IllegalArgumentException e) {
        owned.remove(name);
      } catch (SecurityException e) {
        /* Retain ownership for cleanup when permission is restored. */
      }
    }
    saveOwned();
  }

  private void finish(String error) {
    running = false;
    google.stop();
    handler.removeCallbacks(tick);
    SessionStore.stop(this, error);
    cleanupProviders();
    if (!owned.isEmpty())
      SessionStore.prefs(this)
          .edit()
          .putString("error", "模拟已停，但清理权限不足；重新选择本应用为模拟位置应用后再点停止")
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
    running = false;
    handler.removeCallbacks(tick);
    SessionStore.stop(this, SessionStore.prefs(this).getString("error", ""));
    cleanupProviders();
    super.onDestroy();
  }

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }
}
