package dev.nirlvy.locationlab;

import android.location.Location;
import android.os.Bundle;
import dev.nirlvy.locationlab.core.Coordinate;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/** Synthetic stationary test fix. Preserves the caller's or platform's mock flag as-is. */
public final class MockFix {
  public record Sample(
      float accuracy,
      double altitude,
      float speed,
      float bearing,
      int satellites,
      int meanCn0,
      int maxCn0) {
    public static Sample next() {
      return next(ThreadLocalRandom.current());
    }

    static Sample next(Random random) {
      float accuracy = 4f + random.nextFloat() * 3f;
      double altitude = 24.0 + random.nextDouble() * 12.0;
      float speed = random.nextFloat() * 0.03f;
      float bearing = random.nextFloat() * 3f;
      int satellites = 7 + random.nextInt(5);
      int meanCn0 = 30 + random.nextInt(11);
      int maxCn0 = meanCn0 + 5 + random.nextInt(6);
      return new Sample(accuracy, altitude, speed, bearing, satellites, meanCn0, maxCn0);
    }
  }

  private MockFix() {}

  static Location create(String provider, Coordinate point, long wallTime, long elapsed) {
    return create(provider, point, wallTime, elapsed, Sample.next());
  }

  static Location create(
      String provider, Coordinate point, long wallTime, long elapsed, Sample sample) {
    Location fix = new Location(provider);
    fix.setTime(wallTime);
    fix.setElapsedRealtimeNanos(elapsed);
    fill(fix, point, sample);
    return fix;
  }

  /** Apply synthetic test data to a recipient copy, preserving its source, timestamps and flags. */
  public static void fill(Location fix, Coordinate point) {
    fill(fix, point, Sample.next());
  }

  /** Apply a shared per-frame sample so channels emitted in one round agree on fix metadata. */
  public static void fill(Location fix, Coordinate point, Sample sample) {
    Sample frame = sample == null ? Sample.next() : sample;
    fix.setLatitude(point.latitude());
    fix.setLongitude(point.longitude());
    fix.setAccuracy(frame.accuracy());
    fix.setAltitude(frame.altitude());
    fix.setVerticalAccuracyMeters(10f);
    fix.setSpeed(frame.speed());
    fix.setSpeedAccuracyMetersPerSecond(0.1f);
    fix.setBearing(frame.bearing());
    fix.setBearingAccuracyDegrees(1f);
    if ("gps".equals(fix.getProvider())) {
      // Legacy SDK compatibility metadata, not a simulated GNSS status callback.
      Bundle existing = fix.getExtras();
      Bundle extras = existing == null ? new Bundle() : new Bundle(existing);
      extras.putInt("satellites", frame.satellites());
      extras.putInt("meanCn0", frame.meanCn0());
      extras.putInt("maxCn0", frame.maxCn0());
      fix.setExtras(extras);
    }
  }
}
