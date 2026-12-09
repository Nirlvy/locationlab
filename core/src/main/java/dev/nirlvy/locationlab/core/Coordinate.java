package dev.nirlvy.locationlab.core;

public record Coordinate(double latitude, double longitude) {
  public Coordinate {
    if (!Double.isFinite(latitude)
        || !Double.isFinite(longitude)
        || latitude < -90
        || latitude > 90
        || longitude < -180
        || longitude > 180) throw new IllegalArgumentException("纬度应为 -90～90，经度应为 -180～180");
  }

  public boolean near(Coordinate other) {
    return other != null
        && Math.abs(latitude - other.latitude) < 0.0000005
        && Math.abs(longitude - other.longitude) < 0.0000005;
  }

  public static Coordinate fromMap(double latitude, double longitude) {
    if (!Double.isFinite(latitude) || !Double.isFinite(longitude))
      throw new IllegalArgumentException("地图坐标无效");
    return new Coordinate(
        Math.max(-90, Math.min(90, latitude)), ((longitude + 180) % 360 + 360) % 360 - 180);
  }
}
