package dev.nirlvy.locationlab.core;

import java.util.Locale;

/** WGS84 is the storage and Android provider format. All display modes use longitude first. */
public enum CoordinateSystem {
  GCJ02("GCJ-02"),
  WGS84("WGS84"),
  BD09("BD-09");

  public final String label;

  CoordinateSystem(String label) {
    this.label = label;
  }

  public static CoordinateSystem selected(String preference) {
    for (CoordinateSystem system : values()) if (system.name().equals(preference)) return system;
    return GCJ02;
  }

  public Coordinate display(Coordinate wgs) {
    return switch (this) {
      case WGS84 -> wgs;
      case GCJ02 -> Coordinates.toGcj(wgs);
      case BD09 -> Coordinates.toBaidu(wgs);
    };
  }

  public Coordinate toWgs(Coordinate entered) {
    return switch (this) {
      case WGS84 -> entered;
      case GCJ02 -> Coordinates.toWgs(entered);
      case BD09 -> Coordinates.baiduToWgs(entered);
    };
  }

  public String format(Coordinate wgs) {
    Coordinate value = display(wgs);
    return String.format(Locale.ROOT, "%.6f, %.6f", value.longitude(), value.latitude());
  }

  public Coordinate parse(String longitude, String latitude) {
    return toWgs(
        new Coordinate(Double.parseDouble(latitude.trim()), Double.parseDouble(longitude.trim())));
  }
}
