package dev.nirlvy.locationlab;

import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.Coordinates;
import java.util.*;
import org.json.*;

record PlaceResult(String name, String address, Coordinate point, String source) {
  static final int PHOTON_LIMIT = 20, AMAP_LIMIT = 25, SYSTEM_LIMIT = 5;

  PlaceResult(String name, String address, Coordinate point) {
    this(name, address, point, "");
  }

  PlaceResult {
    if (name == null || name.isBlank() || point == null)
      throw new IllegalArgumentException("地点缺少名称或坐标");
    name = bounded(name.trim(), 160);
    address = bounded(address == null ? "" : address.trim(), 400);
    source = bounded(source == null ? "" : source.trim(), 24);
  }

  private static String bounded(String value, int limit) {
    if (value.length() <= limit) return value;
    int end = Character.isHighSurrogate(value.charAt(limit - 1)) ? limit - 1 : limit;
    return value.substring(0, end);
  }

  JSONObject json() throws JSONException {
    return new JSONObject()
        .put("name", name)
        .put("address", address)
        .put("source", source)
        .put("lat", point.latitude())
        .put("lon", point.longitude());
  }

  static PlaceResult fromJson(JSONObject item) throws JSONException {
    return new PlaceResult(
        item.getString("name"),
        item.optString("address"),
        new Coordinate(item.getDouble("lat"), item.getDouble("lon")),
        item.optString("source"));
  }

  static List<PlaceResult> parsePhoton(String json) throws JSONException {
    JSONArray features = new JSONObject(json).getJSONArray("features");
    List<PlaceResult> result = new ArrayList<>();
    for (int i = 0; i < features.length() && result.size() < PHOTON_LIMIT; i++) {
      try {
        JSONObject feature = features.getJSONObject(i),
            geometry = feature.getJSONObject("geometry"),
            p = feature.getJSONObject("properties");
        if (!"Point".equals(geometry.optString("type"))) continue;
        JSONArray xy = geometry.getJSONArray("coordinates");
        // GeoJSON is longitude first; internal coordinates are WGS84 latitude first.
        Coordinate point = new Coordinate(xy.getDouble(1), xy.getDouble(0));
        String name = field(p, "name");
        if (name.isEmpty()) name = field(p, "street");
        if (name.isEmpty()) name = field(p, "city");
        if (name.isEmpty()) continue;
        String address =
            parts(
                p, name, "country", "state", "county", "city", "district", "street", "housenumber");
        addUnique(result, new PlaceResult(name, address, point, "Photon"));
      } catch (JSONException | IllegalArgumentException ignored) {
        /* Skip malformed individual results. */
      }
    }
    return List.copyOf(result);
  }

  private static String field(JSONObject item, String name) {
    return item.opt(name) instanceof String value ? value.trim() : "";
  }

  static List<PlaceResult> parseAmap(String json) throws JSONException {
    JSONObject body = new JSONObject(json);
    if (!"1".equals(body.get("status").toString())) {
      String code = body.optString("infocode", "");
      String message =
          switch (code) {
            case "10001", "10002", "10005", "10007", "10009" -> "请检查高德 Web 服务 Key 和搜索权限";
            case "10003", "10004", "10044" -> "高德搜索已达配额或请求过快";
            default -> "高德搜索暂不可用，请稍后重试或在「管理密钥」中检查 Key";
          };
      // Do not echo the service's message, URL or Key into the UI.
      throw new IllegalArgumentException(
          message + (code.matches("[0-9]{5}") ? "（" + code + "）" : ""));
    }
    JSONArray pois = body.getJSONArray("pois");
    List<PlaceResult> results = new ArrayList<>();
    for (int i = 0; i < pois.length() && results.size() < AMAP_LIMIT; i++) {
      JSONObject poi = pois.optJSONObject(i);
      if (poi == null) continue;
      String name = field(poi, "name");
      String[] pair = field(poi, "location").split(",", -1);
      if (name.isBlank() || pair.length != 2) continue;
      try {
        Coordinate gcj = new Coordinate(Double.parseDouble(pair[1]), Double.parseDouble(pair[0]));
        if (gcj.latitude() == 0 && gcj.longitude() == 0) continue;
        String address = parts(poi, name, "pname", "cityname", "adname", "address");
        addUnique(results, new PlaceResult(name, address, Coordinates.toWgs(gcj), "高德"));
      } catch (IllegalArgumentException ignored) {
        // Skip the malformed POI, preserving other matches.
      }
    }
    return List.copyOf(results);
  }

  static List<PlaceResult> parseBaidu(String json) throws JSONException {
    JSONObject body = new JSONObject(json);
    checkStatus(body, "百度");
    if ("city_type".equals(body.optString("result_type")))
      throw new IllegalArgumentException("百度返回了多个城市，请指定城市再搜");
    List<PlaceResult> places = new ArrayList<>();
    parseDomestic(body.getJSONArray("results"), true, places, 20);
    return List.copyOf(places);
  }

  static List<PlaceResult> parseTencent(String json) throws JSONException {
    JSONObject body = new JSONObject(json);
    checkStatus(body, "腾讯");
    List<PlaceResult> places = new ArrayList<>();
    parseDomestic(body.getJSONArray("data"), false, places, 20);
    JSONArray entrances = body.optJSONArray("sub_pois");
    if (entrances != null) parseDomestic(entrances, false, places, 40);
    return List.copyOf(places);
  }

  private static void checkStatus(JSONObject body, String provider) throws JSONException {
    String code = body.get("status").toString();
    if (!code.equals("0"))
      throw new IllegalArgumentException(
          provider + "查询失败，请检查密钥、权限或额度" + (code.matches("[0-9]{1,6}") ? "（" + code + "）" : ""));
  }

  private static void parseDomestic(
      JSONArray rows, boolean baidu, List<PlaceResult> places, int limit) {
    for (int i = 0; i < rows.length() && places.size() < limit; i++) {
      JSONObject row = rows.optJSONObject(i);
      if (row == null) continue;
      JSONObject location = row.optJSONObject("location");
      if (location == null) continue;
      String name = field(row, baidu ? "name" : "title");
      if (name.isBlank()) continue;
      try {
        double lat = location.getDouble("lat"), lon = location.getDouble("lng");
        if (lat == 0 && lon == 0) continue;
        // Tencent uses GCJ-02. Baidu requests ret_coordtype=gcj02ll explicitly.
        Coordinate raw = Coordinates.toWgs(new Coordinate(lat, lon));
        String address =
            parts(row, name, "province", "city", baidu ? "area" : "district", "address");
        addUnique(places, new PlaceResult(name, address, raw, baidu ? "百度" : "腾讯"));
      } catch (JSONException | IllegalArgumentException invalidRow) {
        // Region summaries, incomplete suggestions and bad rows have no usable POI.
      }
    }
  }

  static List<PlaceResult> parseTowns(String json) throws JSONException {
    JSONObject body = new JSONObject(json);
    if (!body.has("results") && body.has("generationtime_ms") && !body.optBoolean("error"))
      return List.of();
    JSONArray rows = body.getJSONArray("results");
    List<PlaceResult> places = new ArrayList<>();
    for (int i = 0; i < rows.length() && places.size() < 20; i++) {
      JSONObject row = rows.optJSONObject(i);
      if (row == null) continue;
      try {
        String name = field(row, "name");
        Coordinate point = new Coordinate(row.getDouble("latitude"), row.getDouble("longitude"));
        addUnique(
            places,
            new PlaceResult(
                name, parts(row, name, "admin1", "admin2", "admin3", "admin4"), point, "GeoNames"));
      } catch (JSONException | IllegalArgumentException invalidRow) {
        // Skip entries without a name or a valid WGS84 pair.
      }
    }
    return List.copyOf(places);
  }

  private static String parts(JSONObject row, String name, String... fields) {
    Set<String> parts = new LinkedHashSet<>();
    for (String key : fields) {
      String part = field(row, key);
      if (!part.isEmpty() && !part.equals(name)) parts.add(part);
    }
    return String.join(" · ", parts);
  }

  static void addUnique(List<PlaceResult> results, PlaceResult next) {
    for (PlaceResult existing : results) {
      if (!existing.name().equalsIgnoreCase(next.name())) continue;
      // The same POI can differ by a few metres between geocoders. Keep distant branches.
      if (Math.abs(existing.point().latitude() - next.point().latitude()) < .0001
          && Math.abs(existing.point().longitude() - next.point().longitude()) < .0001) return;
    }
    results.add(next);
  }
}
