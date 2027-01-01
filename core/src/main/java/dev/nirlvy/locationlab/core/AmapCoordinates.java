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

  public static Integer trustedLevel(
      boolean masking, int errorCode, String type, Boolean offset, int highLevel) {
    if (!masking || errorCode != 0) return null;
    return confirmedType(type, offset) == null ? null : highLevel;
  }

  public static Fix select(Coordinate wgs, int errorCode, String type, Boolean offset) {
    if (wgs == null || errorCode != 0) return null;
    type = confirmedType(type, offset);
    if (type == null) return null;
    return new Fix("GCJ02".equals(type) ? Coordinates.toGcj(wgs) : wgs, type);
  }

  private static String confirmedType(String type, Boolean offset) {
    if (type == null || type.isBlank()) {
      if (offset == null) return null;
      return offset ? "GCJ02" : "WGS84";
    }
    return switch (type) {
      case "WGS84", "GCJ02" -> type;
      default -> null;
    };
  }
}
