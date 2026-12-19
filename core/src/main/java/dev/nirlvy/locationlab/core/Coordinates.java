package dev.nirlvy.locationlab.core;

/** Approximate GCJ-02 and BD-09 adapters. All internal/session coordinates are WGS84. */
public final class Coordinates {
  private Coordinates() {}

  private static boolean outside(Coordinate p) {
    return p.longitude() < 72.004
        || p.longitude() > 137.8347
        || p.latitude() < 0.8293
        || p.latitude() > 55.8271;
  }

  public static Coordinate toGcj(Coordinate p) {
    if (outside(p)) return p;
    double x = p.longitude() - 105, y = p.latitude() - 35;
    double lat = -100 + 2 * x + 3 * y + .2 * y * y + .1 * x * y + .2 * Math.sqrt(Math.abs(x));
    double lon = 300 + x + 2 * y + .1 * x * x + .1 * x * y + .1 * Math.sqrt(Math.abs(x));
    double common = (20 * Math.sin(6 * x * Math.PI) + 20 * Math.sin(2 * x * Math.PI)) * 2 / 3;
    lat +=
        common
            + (20 * Math.sin(y * Math.PI) + 40 * Math.sin(y / 3 * Math.PI)) * 2 / 3
            + (160 * Math.sin(y / 12 * Math.PI) + 320 * Math.sin(y * Math.PI / 30)) * 2 / 3;
    lon +=
        common
            + (20 * Math.sin(x * Math.PI) + 40 * Math.sin(x / 3 * Math.PI)) * 2 / 3
            + (150 * Math.sin(x / 12 * Math.PI) + 300 * Math.sin(x / 30 * Math.PI)) * 2 / 3;
    double rad = p.latitude() * Math.PI / 180,
        magic = 1 - 0.00669342162296594323 * Math.sin(rad) * Math.sin(rad),
        sqrt = Math.sqrt(magic);
    lat = lat * 180 / ((6378245 * (1 - 0.00669342162296594323)) / (magic * sqrt) * Math.PI);
    lon = lon * 180 / (6378245 / sqrt * Math.cos(rad) * Math.PI);
    return new Coordinate(p.latitude() + lat, p.longitude() + lon);
  }

  private static final double BD_PHASE = Math.PI * 3000 / 180;

  // BD-09 geographic degrees (BD09LL), not Baidu's projected metre coordinates.
  private static Coordinate gcjToBaidu(Coordinate gcj) {
    double x = gcj.longitude(), y = gcj.latitude();
    double distance = Math.hypot(x, y) + 0.00002 * Math.sin(y * BD_PHASE);
    double angle = Math.atan2(y, x) + 0.000003 * Math.cos(x * BD_PHASE);
    return new Coordinate(distance * Math.sin(angle) + 0.006, distance * Math.cos(angle) + 0.0065);
  }

  static Coordinate toBaidu(Coordinate wgs) {
    return outside(wgs) ? wgs : gcjToBaidu(toGcj(wgs));
  }

  static Coordinate baiduToWgs(Coordinate bd) {
    if (outside(bd)) return bd;
    Coordinate gcj = new Coordinate(bd.latitude() - 0.006, bd.longitude() - 0.0065);
    for (int i = 0; i < 6; i++) {
      Coordinate predicted = gcjToBaidu(gcj);
      double dy = predicted.latitude() - bd.latitude(), dx = predicted.longitude() - bd.longitude();
      gcj = new Coordinate(gcj.latitude() - dy, gcj.longitude() - dx);
      if (Math.abs(dx) + Math.abs(dy) < 1e-9) break;
    }
    return toWgs(gcj);
  }

  public static Coordinate toWgs(Coordinate gcj) {
    if (outside(gcj)) return gcj;
    Coordinate p = gcj;
    for (int i = 0; i < 10; i++) {
      Coordinate f = toGcj(p);
      double dy = f.latitude() - gcj.latitude(), dx = f.longitude() - gcj.longitude();
      p = new Coordinate(p.latitude() - dy, p.longitude() - dx);
      if (Math.abs(dx) + Math.abs(dy) < 1e-9) break;
    }
    return p;
  }
}
