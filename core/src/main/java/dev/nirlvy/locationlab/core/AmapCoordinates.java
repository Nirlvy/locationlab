package dev.nirlvy.locationlab.core;

import java.util.Locale;

/** Keeps SDK coordinate semantics separate from Android's WGS84 system locations. */
public final class AmapCoordinates {
  private AmapCoordinates() {}

  public record Fix(Coordinate point, String type) {}

  public static String debugAddress(boolean debug, Coordinate point) {
    return debug && point != null
        ? String.format(Locale.ROOT, "测试位置 %.6f, %.6f", point.latitude(), point.longitude())
        : "";
  }

  public static Fix select(Coordinate wgs, int errorCode, String type, Boolean offset) {
    if (wgs == null || errorCode != 0) return null;
    if (type == null || type.isBlank()) {
      if (offset == null) return null;
      type = offset ? "GCJ02" : "WGS84";
    }
    return switch (type) {
      case "WGS84" -> new Fix(wgs, type);
      case "GCJ02" -> new Fix(Coordinates.toGcj(wgs), type);
      default -> null;
    };
  }
}
