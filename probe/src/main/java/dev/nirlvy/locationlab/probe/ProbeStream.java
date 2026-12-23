package dev.nirlvy.locationlab.probe;

import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.common.GoogleApiAvailability;
import com.google.android.gms.location.*;
import dev.nirlvy.locationlab.access.AccessChecks;
import dev.nirlvy.locationlab.access.LocationSources;
import java.util.*;
import java.util.function.BiConsumer;

/** A single-use set of main-thread subscriptions, shared by manual and timed checks. */
final class ProbeStream implements AutoCloseable {
  private final Context context;
  private final LocationManager manager;
  private final List<android.location.LocationListener> listeners = new ArrayList<>();
  final Set<String> channels = new LinkedHashSet<>();
  final List<String> unavailable = new ArrayList<>();
  private FusedLocationProviderClient google;
  private LocationCallback googleCallback;
  private boolean closed;
  String cleanupWarning = "";
  private final BiConsumer<String, Location> receiver;
  private final Runnable changed;

  ProbeStream(Context context, BiConsumer<String, Location> receiver, Runnable changed) {
    this.context = context.getApplicationContext();
    this.manager = this.context.getSystemService(LocationManager.class);
    this.receiver = receiver;
    this.changed = changed;
  }

  void start() {
    List<String> providers = new ArrayList<>(LocationSources.system(manager));
    providers.add(LocationManager.PASSIVE_PROVIDER);
    for (String provider : providers) {
      try {
        if (!LocationSources.canRequest(manager, provider)) {
          unavailable.add(provider + " 未启用");
          continue;
        }
        var listener =
            new android.location.LocationListener() {
              public void onLocationChanged(Location location) {
                if (!closed) receiver.accept(provider, location);
              }

              public void onProviderEnabled(String name) {}

              public void onProviderDisabled(String name) {}

              public void onStatusChanged(String name, int status, Bundle extras) {}
            };
        manager.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper());
        listeners.add(listener);
        channels.add(provider);
      } catch (SecurityException e) {
        if (!AccessChecks.read(context).ready(false)) {
          unavailable.add("请检查精确定位权限和系统开关");
          close();
          changed.run();
          return;
        }
        unavailable.add(provider + " 拒绝订阅");
      } catch (RuntimeException e) {
        unavailable.add(provider + " 不可用");
      }
    }
    subscribeGoogle();
    changed.run();
  }

  private void subscribeGoogle() {
    try {
      if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
          != ConnectionResult.SUCCESS) {
        unavailable.add("Google 服务不可用");
        return;
      }
      google = LocationServices.getFusedLocationProviderClient(context);
      var request =
          new com.google.android.gms.location.LocationRequest.Builder(
                  Priority.PRIORITY_HIGH_ACCURACY, 1000L)
              .setMaxUpdateAgeMillis(0L)
              .setMinUpdateIntervalMillis(500L)
              .setWaitForAccurateLocation(false)
              .build();
      LocationCallback callback =
          new LocationCallback() {
            @Override
            public void onLocationResult(LocationResult result) {
              if (!closed)
                for (Location fix : result.getLocations()) receiver.accept("Google FLP", fix);
            }
          };
      googleCallback = callback;
      google
          .requestLocationUpdates(request, callback, Looper.getMainLooper())
          .addOnCompleteListener(
              task -> {
                if (closed) {
                  if (task.isSuccessful()) removeGoogle(callback);
                  return;
                }
                if (task.isSuccessful()) channels.add("Google FLP");
                else {
                  googleCallback = null;
                  unavailable.add("Google FLP 订阅失败");
                }
                changed.run();
              });
    } catch (SecurityException e) {
      googleCallback = null;
      unavailable.add("Google FLP 拒绝订阅");
    } catch (RuntimeException e) {
      googleCallback = null;
      unavailable.add("Google FLP 不可用");
    }
  }

  boolean canReceive() {
    return !closed && (!channels.isEmpty() || googleCallback != null);
  }

  String status() {
    String message =
        !canReceive()
            ? "没有可用来源"
            : channels.isEmpty() ? "等待连接 Google FLP" : "正在读取 " + String.join(" / ", channels);
    return unavailable.isEmpty() ? message : message + "\n" + String.join(" · ", unavailable);
  }

  private void removeGoogle(LocationCallback callback) {
    try {
      google.removeLocationUpdates(callback);
    } catch (RuntimeException failure) {
      cleanupWarning = context.getString(R.string.google_cleanup_unconfirmed);
    }
  }

  @Override
  public void close() {
    if (closed) return;
    closed = true;
    for (var listener : listeners) {
      try {
        manager.removeUpdates(listener);
      } catch (RuntimeException failure) {
        cleanupWarning = "系统未确认取消订阅";
      }
    }
    listeners.clear();
    if (googleCallback != null) removeGoogle(googleCallback);
    googleCallback = null;
  }
}
