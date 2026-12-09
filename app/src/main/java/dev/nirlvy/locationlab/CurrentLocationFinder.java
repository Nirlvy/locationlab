package dev.nirlvy.locationlab;

import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import android.location.LocationRequest;
import android.location.LocationListener;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import dev.nirlvy.locationlab.core.Coordinate;
import java.util.ArrayList;
import java.util.List;

/** One foreground fix, shared by both map renderers. Cancels all providers after completion. */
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
  private final Runnable timeout = () -> fail("获取当前位置超时，请到信号较好的位置重试");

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
    int token = generation;
    List<String> providers = new ArrayList<>();
    try {
      if (!manager.isLocationEnabled()) {
        fail("系统定位已关闭，请打开定位后重试");
        return;
      }
      for (String name : List.of(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
        // Global mode excludes this controller; prefer raw system GPS to avoid an external
        // network provider feeding back coordinates that it obtained for its own app identity.
        if (SessionStore.active(context)
            && "root".equals(SessionStore.prefs(context).getString("mode", ""))
            && LocationManager.NETWORK_PROVIDER.equals(name)) continue;
        if (manager.getAllProviders().contains(name) && manager.isProviderEnabled(name))
          providers.add(name);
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
          LocationListener listener = new LocationListener() {
            private boolean delivered;
            public void onLocationChanged(Location location) {
              if (delivered) return;
              delivered = true;
              receive(token, location);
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

  private void receive(int token, Location location) {
    if (!running || token != generation) return;
    remaining--;
    if (location != null) {
      boolean mock = Build.VERSION.SDK_INT >= 31 ? location.isMock() : location.isFromMockProvider();
      sawMock |= mock;
      long age = SystemClock.elapsedRealtimeNanos() - location.getElapsedRealtimeNanos();
      if (!mock
          && location.getElapsedRealtimeNanos() > 0
          && age >= 0
          && age <= 30000000000L
          && location.hasAccuracy()
          && Float.isFinite(location.getAccuracy())
          && location.getAccuracy() >= 0) {
        Coordinate point = null;
        try {
          point = new Coordinate(location.getLatitude(), location.getLongitude());
        } catch (IllegalArgumentException ignored) {
        }
        if (point != null) {
          Callback result = callback;
          cancel();
          result.onLocation(point, location.getAccuracy());
          return;
        }
      }
    }
    if (remaining <= 0) fail(sawMock ? "系统仍返回模拟位置，请停止模拟后重新获取" : "未取得新鲜有效的位置，请到信号较好的位置重试");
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
