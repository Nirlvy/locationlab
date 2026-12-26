package dev.nirlvy.locationlab;

import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.CoordinateSystem;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;
import java.util.Locale;
import java.util.regex.Pattern;
import okhttp3.HttpUrl;

/** Explicit coordinates and supported map links are always resolved on the device. */
final class PlaceQuery {
  private PlaceQuery() {}

  private static final Pattern DATUM =
      Pattern.compile(
          "^(高德|腾讯|百度|bd-?09(?:ll)?|gcj-?02|wgs-?84|gps)(?:\\s*[:：]\\s*|\\s+)",
          Pattern.CASE_INSENSITIVE);
  // Treat an unsupported semicolon as a coordinate typo, never an online place name.
  private static final Pattern NUMERIC = Pattern.compile("[+\\-\\d.eE,，;；\\s]+");
  private static final Pattern SEPARATOR = Pattern.compile("[,，;；\\s]");

  static PlaceResult local(String input, CoordinateSystem current) {
    String query = input.replace('　', ' ').trim();
    if (query.regionMatches(true, 0, "geo:", 0, 4)) return geoUri(query);
    if (!query.contains("://") && query.toLowerCase(Locale.ROOT).contains("geo:"))
      throw new IllegalArgumentException("请单独粘贴一个 geo: 地图链接");
    // Copied coordinates often contain a typographic minus or non-breaking spaces.
    String numeric =
        query.replace('\u2212', '-').replace('\u00a0', ' ').replace('\u202f', ' ').trim();
    var prefix = DATUM.matcher(numeric);
    if (prefix.find() && NUMERIC.matcher(numeric.substring(prefix.end())).matches()) {
      String type = prefix.group(1).toLowerCase(Locale.ROOT);
      CoordinateSystem datum =
          switch (type) {
            case "gps", "wgs84", "wgs-84" -> CoordinateSystem.WGS84;
            case "百度", "bd09", "bd-09", "bd09ll", "bd-09ll" -> CoordinateSystem.BD09;
            default -> CoordinateSystem.GCJ02;
          };
      return parsePair(numeric.substring(prefix.end()), datum, "经纬度位置", false);
    }
    if (NUMERIC.matcher(numeric).matches() && SEPARATOR.matcher(numeric).find())
      return parsePair(numeric, current, "经纬度位置", false);
    if (query.contains("://")) {
      String link = MapLinks.extract(query);
      HttpUrl url = MapLinks.validated(link);
      if ("wb.amap.com".equals(url.host())) return MapLinks.redirect(link);
      if ("uri.amap.com".equals(url.host()) && "/marker".equals(url.encodedPath())) {
        if (url.queryParameterValues("position").size() != 1
            || url.queryParameterValues("coordinate").size() > 1
            || url.queryParameterNames().contains("coordinate")
                && url.queryParameter("coordinate") == null)
          throw new IllegalArgumentException("请检查高德标注的坐标信息");
        String position = url.queryParameter("position");
        String name = url.queryParameter("name");
        String datum = url.queryParameter("coordinate");
        if (position != null && (datum == null || "gaode".equals(datum) || "wgs84".equals(datum)))
          return parsePair(
              position,
              "wgs84".equals(datum) ? CoordinateSystem.WGS84 : CoordinateSystem.GCJ02,
              name == null || name.isBlank() ? "高德标注" : name,
              true);
      }
      if ("api.map.baidu.com".equals(url.host()) && "/marker".equals(url.encodedPath()))
        return baiduMarker(url);
      throw new IllegalArgumentException("请粘贴含坐标的高德或百度标注链接，或输入地点名称");
    }
    return null;
  }

  private static PlaceResult baiduMarker(HttpUrl url) {
    String pair = url.queryParameter("location"), type = url.queryParameter("coord_type");
    if (pair == null
        || url.queryParameterValues("location").size() != 1
        || url.queryParameterValues("coord_type").size() > 1
        || (url.queryParameterNames().contains("coord_type") && type == null))
      throw new IllegalArgumentException("请检查百度标注中的经纬度和坐标类型");
    CoordinateSystem datum =
        switch (type == null ? "bd09ll" : type.toLowerCase(Locale.ROOT)) {
          case "bd09ll" -> CoordinateSystem.BD09;
          case "gcj02" -> CoordinateSystem.GCJ02;
          case "wgs84" -> CoordinateSystem.WGS84;
          default -> throw new IllegalArgumentException("只支持百度经纬度、GCJ-02 和 WGS84 标注");
        };
    String name = url.queryParameter("title");
    // The web marker protocol puts latitude first, including when coord_type is WGS84.
    String[] fields = pair.split(",", -1);
    if (fields.length != 2) throw new IllegalArgumentException("请检查百度标注中的经纬度");
    try {
      return new PlaceResult(
          name == null || name.isBlank() ? "百度标注" : name,
          datum.label + " · 百度标注",
          datum.parse(fields[1], fields[0]),
          "本地");
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException("请检查百度标注中的经纬度");
    }
  }

  // Android geo: URIs have their own latitude-first WGS84 convention. A q= address
  // must not be sent to a network service or silently select the placeholder 0,0.
  private static PlaceResult geoUri(String query) {
    try {
      // Split raw delimiters first. An escaped ampersand belongs to its label or parameter.
      String value = URI.create(query.replace(" ", "%20")).getRawSchemeSpecificPart();
      String[] parts = value.split("\\?", 2);
      String pair = URLDecoder.decode(parts[0].replace("+", "%2B"), "UTF-8"), name = "地图标注";
      if (parts.length == 2) {
        boolean hasQueryPoint = false;
        for (String parameter : parts[1].split("&")) {
          String[] field = parameter.split("=", 2);
          if (!"q".equals(URLDecoder.decode(field[0], "UTF-8"))) continue;
          if (hasQueryPoint || field.length != 2) throw new IllegalArgumentException();
          hasQueryPoint = true;
          pair = URLDecoder.decode(field[1], "UTF-8");
          int index = pair.indexOf('(');
          if (index >= 0 && pair.endsWith(")")) {
            String label = pair.substring(index + 1, pair.length() - 1).trim();
            if (!label.isBlank()) name = label;
            pair = pair.substring(0, index);
          }
        }
      }
      String[] fields = pair.split(",", -1);
      if (fields.length != 2) throw new IllegalArgumentException();
      return new PlaceResult(
          name, "WGS84 · 地图链接", CoordinateSystem.WGS84.parse(fields[1], fields[0]), "本地");
    } catch (IllegalArgumentException | UnsupportedEncodingException invalid) {
      throw new IllegalArgumentException("请粘贴含有效经纬度的 geo 链接");
    }
  }

  private static PlaceResult parsePair(
      String value, CoordinateSystem datum, String name, boolean marker) {
    try {
      String[] pair =
          marker || value.contains(",") || value.contains("，")
              ? value.split("[,，]", -1)
              : value.trim().split("\\s+");
      if (pair.length != 2 || pair[0].isBlank() || pair[1].isBlank())
        throw new IllegalArgumentException();
      double first = Double.parseDouble(pair[0].trim());
      double second = Double.parseDouble(pair[1].trim());
      // Accept the former latitude-first order only when it is unambiguous.
      boolean reversed = !marker && Math.abs(second) > 90 && Math.abs(first) <= 90;
      Coordinate point = reversed ? new Coordinate(first, second) : new Coordinate(second, first);
      return new PlaceResult(
          name, datum.label + (reversed ? " · 已识别纬度在前" : " · 经度在前"), datum.toWgs(point), "本地");
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException("请输入有效的经度, 纬度。经度 ±180，纬度 ±90");
    }
  }
}
