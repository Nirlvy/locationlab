package dev.nirlvy.locationlab;

import android.location.Location;
import android.os.Bundle;
import dev.nirlvy.locationlab.core.Coordinate;

/** Synthetic stationary test fix. Android retains its mock flag on delivery. */
final class MockFix {
  private MockFix() {}

  static Location create(String provider, Coordinate point, long wallTime, long elapsed) {
    Location fix = new Location(provider);
    fix.setLatitude(point.latitude());
    fix.setLongitude(point.longitude());
    fix.setTime(wallTime);
    fix.setElapsedRealtimeNanos(elapsed);
    fix.setAccuracy(5f);
    fix.setAltitude(30);
    fix.setVerticalAccuracyMeters(10f);
    fix.setSpeed(0.01f);
    fix.setSpeedAccuracyMetersPerSecond(0.1f);
    fix.setBearing(1f);
    fix.setBearingAccuracyDegrees(1f);
    if ("gps".equals(provider)) {
      // Legacy SDK compatibility metadata, not a simulated GNSS status callback.
      Bundle extras = new Bundle();
      extras.putInt("satellites", 9);
      extras.putInt("meanCn0", 35);
      extras.putInt("maxCn0", 45);
      fix.setExtras(extras);
    }
    return fix;
  }
}
