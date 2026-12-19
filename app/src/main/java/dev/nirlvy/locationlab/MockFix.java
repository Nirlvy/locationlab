package dev.nirlvy.locationlab;

import android.location.Location;
import android.os.Build;
import android.os.Bundle;
import dev.nirlvy.locationlab.core.Coordinate;

/** Synthetic stationary test fix. Android retains its mock flag on delivery. */
public final class MockFix {
  private MockFix() {}

  static Location create(String provider, Coordinate point, long wallTime, long elapsed) {
    Location fix = new Location(provider);
    fix.setTime(wallTime);
    fix.setElapsedRealtimeNanos(elapsed);
    fill(fix, point);
    return fix;
  }

  /** Apply the same test data to a recipient copy, preserving its source and timestamps. */
  public static void fill(Location fix, Coordinate point) {
    if (Build.VERSION.SDK_INT >= 31) fix.setMock(true);
    fix.setLatitude(point.latitude());
    fix.setLongitude(point.longitude());
    fix.setAccuracy(5f);
    fix.setAltitude(30);
    fix.setVerticalAccuracyMeters(10f);
    fix.setSpeed(0.01f);
    fix.setSpeedAccuracyMetersPerSecond(0.1f);
    fix.setBearing(1f);
    fix.setBearingAccuracyDegrees(1f);
    if ("gps".equals(fix.getProvider())) {
      // Legacy SDK compatibility metadata, not a simulated GNSS status callback.
      Bundle extras = new Bundle();
      extras.putInt("satellites", 9);
      extras.putInt("meanCn0", 35);
      extras.putInt("maxCn0", 45);
      fix.setExtras(extras);
    }
  }
}
