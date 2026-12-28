package dev.nirlvy.locationlab;

import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import dev.nirlvy.locationlab.access.LocationSources;
import dev.nirlvy.locationlab.core.RootUpdates;
import java.util.ArrayList;
import java.util.List;

/**
 * Keep real providers requested while the user's Root session has a connected module. Only the
 * elapsed time of a fix is used here. The controller is excluded from module delivery.
 */
final class RootLocationRequests {
  private final LocationManager manager;
  private final RootUpdates stats;
  private final List<LocationListener> subscriptions = new ArrayList<>();
  private boolean requesting;

  RootLocationRequests(LocationManager manager, RootUpdates stats) {
    this.manager = manager;
    this.stats = stats;
  }

  void update(boolean connected) {
    if (connected == requesting) return;
    if (!connected) {
      stop();
      return;
    }
    requesting = true;
    stats.beginNanos(SystemClock.elapsedRealtimeNanos());
    for (String name : LocationSources.system(manager)) {
      LocationListener listener =
          new LocationListener() {
            @Override
            public void onLocationChanged(Location fix) {
              if (subscriptions.contains(this)) {
                stats.receivedNanos(
                    name, fix.getElapsedRealtimeNanos(), SystemClock.elapsedRealtimeNanos());
              }
            }

            @Override
            public void onProviderEnabled(String provider) {}

            @Override
            public void onProviderDisabled(String provider) {}

            @Override
            public void onStatusChanged(String provider, int status, Bundle extras) {}
          };
      try {
        manager.requestLocationUpdates(name, 1000L, 0f, listener, Looper.getMainLooper());
        subscriptions.add(listener);
        stats.expect(name, "");
      } catch (SecurityException rejected) {
        stats.expect(name, "系统拒绝定位请求");
      } catch (IllegalArgumentException absent) {
        stats.expect(name, "设备不支持");
      }
    }
  }

  void stop() {
    requesting = false;
    stats.stop();
    for (LocationListener listener : subscriptions) {
      try {
        manager.removeUpdates(listener);
      } catch (RuntimeException failure) {
        // Continue releasing the remaining subscriptions even when an OEM channel is gone.
      }
    }
    subscriptions.clear();
  }
}
