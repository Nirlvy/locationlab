package dev.nirlvy.locationlab;

import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.location.LocationRequest;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import dev.nirlvy.locationlab.access.LocationSources;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.LocationMode;
import java.util.ArrayList;
import java.util.List;

/** Read one fresh foreground fix and release every subscription after completion. */
public final class CurrentLocationFinder {
  public interface Callback {
    void onLocation(Coordinate point, float accuracy);

    void onFailure(String message);
  }

  private final Context context;
  private final LocationManager manager;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final List<CancellationSignal> signals = new ArrayList<>();
  private final List<LocationListener> listeners = new ArrayList<>();
  private Callback callback;
  private int generation, remaining;
  private boolean running, sawMock;
  private Coordinate best;
  private float bestAccuracy;
  private final Runnable acceptBest = this::finishBest;
  private final Runnable timeout =
      () -> {
        if (best != null) finishBest();
        else fail(sawMock ? "系统仍返回模拟位置，请停止模拟后重新获取" : "获取当前位置超时，请到信号较好的位置重试");
      };

  public CurrentLocationFinder(Context context) {
    this.context = context.getApplicationContext();
    manager = context.getSystemService(LocationManager.class);
  }

  public boolean isRunning() {
    return running;
  }

  public void start(Callback callback) {
    cancel();
    this.callback = callback;
    running = true;
    sawMock = false;
    best = null;
    int token = generation;
    List<String> providers = new ArrayList<>();
    try {
      if (!manager.isLocationEnabled()) {
        fail("系统定位已关闭，请打开定位后重试");
        return;
      }
      boolean rootActive =
          SessionStore.running()
              && LocationMode.from(SessionStore.prefs(context).getString("mode", ""))
                  == LocationMode.ROOT;
      for (String name : LocationSources.system(manager)) {
        // Only GPS is safe from feedback via other recipients during a Root session.
        if (rootActive && !LocationManager.GPS_PROVIDER.equals(name)) continue;
        try {
          if (LocationSources.canRequest(manager, name)) providers.add(name);
        } catch (IllegalArgumentException absent) {
          // A device may lack a network or satellite provider.
        }
      }
      remaining = providers.size();
      if (remaining == 0) {
        fail("没有可用的定位来源，请检查系统定位设置");
        return;
      }
      handler.postDelayed(timeout, 20000);
      if (Build.VERSION.SDK_INT < 31) {
        for (String provider : providers) {
          if (!running) break;
          LocationListener listener =
              new LocationListener() {
                private boolean delivered;

                public void onLocationChanged(Location location) {
                  if (!delivered) delivered = receive(token, location);
                }

                public void onProviderDisabled(String name) {
                  if (delivered) return;
                  delivered = true;
                  receive(token, null);
                }

                public void onProviderEnabled(String name) {}

                public void onStatusChanged(String name, int status, Bundle extras) {}
              };
          listeners.add(listener);
          try {
            manager.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper());
          } catch (SecurityException e) {
            fail("定位权限已改变，请在权限检查中重新授权");
          } catch (RuntimeException e) {
            receive(token, null);
          }
        }
        return;
      }
      LocationRequest request =
          new LocationRequest.Builder(1000)
              .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
              .setDurationMillis(20000)
              .setMaxUpdates(1)
              .build();
      for (String provider : providers) {
        if (!running) break;
        CancellationSignal signal = new CancellationSignal();
        signals.add(signal);
        try {
          manager.getCurrentLocation(
              provider,
              request,
              signal,
              context.getMainExecutor(),
              location -> receive(token, location));
        } catch (SecurityException e) {
          fail("定位权限已改变，请在权限检查中重新授权");
        } catch (RuntimeException e) {
          receive(token, null); // Another provider may still be available.
        }
      }
    } catch (SecurityException e) {
      fail("定位权限已改变，请在权限检查中重新授权");
    } catch (RuntimeException e) {
      fail("系统定位暂时不可用，请稍后重试");
    }
  }

  // Return false only if a continuous listener should keep waiting for a usable reading.
  private boolean receive(int token, Location location) {
    if (!running || token != generation) return true;
    if (location != null) {
      boolean mock = LocationSources.mock(location);
      sawMock |= mock;
      long age = SystemClock.elapsedRealtimeNanos() - location.getElapsedRealtimeNanos();
      Coordinate point = null;
      if (!mock
          && location.getElapsedRealtimeNanos() > 0
          && age >= 0
          && age <= 30000000000L
          && location.hasAccuracy()
          && Float.isFinite(location.getAccuracy())
          && location.getAccuracy() >= 0) {
        try {
          point = new Coordinate(location.getLatitude(), location.getLongitude());
        } catch (IllegalArgumentException ignored) {
        }
      }
      // On Android 9–11 a stale or incomplete first fix can precede a fresh update.
      // getCurrentLocation is single-shot, and a mock fix must never become a bookmark.
      if (point == null && !mock && Build.VERSION.SDK_INT < 31) return false;
      if (point != null && (best == null || location.getAccuracy() < bestAccuracy)) {
        if (best == null) handler.postDelayed(acceptBest, 2500);
        best = point;
        bestAccuracy = location.getAccuracy();
      }
    }
    remaining--;
    if (best != null && (remaining <= 0 || bestAccuracy <= 25)) finishBest();
    else if (remaining <= 0) fail(sawMock ? "系统仍返回模拟位置，请停止模拟后重新获取" : "未取得新鲜有效的位置，请到信号较好的位置重试");
    return true;
  }

  private void finishBest() {
    if (!running || best == null) return;
    Callback result = callback;
    Coordinate point = best;
    float accuracy = bestAccuracy;
    cancel();
    result.onLocation(point, accuracy);
  }

  private void fail(String message) {
    if (!running) return;
    Callback result = callback;
    cancel();
    result.onFailure(message);
  }

  public void cancel() {
    running = false;
    generation++;
    callback = null;
    handler.removeCallbacks(timeout);
    handler.removeCallbacks(acceptBest);
    best = null;
    for (CancellationSignal signal : signals) {
      try {
        signal.cancel();
      } catch (RuntimeException ignored) {
      }
    }
    signals.clear();
    for (LocationListener listener : listeners) {
      try {
        manager.removeUpdates(listener);
      } catch (RuntimeException ignored) {
      }
    }
    listeners.clear();
  }
}
