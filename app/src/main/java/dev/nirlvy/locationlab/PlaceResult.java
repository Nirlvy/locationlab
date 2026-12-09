package dev.nirlvy.locationlab;

import dev.nirlvy.locationlab.core.Coordinate;
import java.util.*;
import org.json.*;

record PlaceResult(String name, String address, Coordinate point) {
  JSONObject json() throws JSONException {
    return new JSONObject()
        .put("name", name)
        .put("address", address)
        .put("lat", point.latitude())
        .put("lon", point.longitude());
  }

  static PlaceResult fromJson(JSONObject item) throws JSONException {
    return new PlaceResult(
        item.getString("name"),
        item.optString("address"),
        new Coordinate(item.getDouble("lat"), item.getDouble("lon")));
  }

  static List<PlaceResult> parsePhoton(String json) throws JSONException {
    JSONArray features = new JSONObject(json).getJSONArray("features");
    List<PlaceResult> result = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < features.length() && result.size() < 8; i++) {
      try {
        JSONObject feature = features.getJSONObject(i),
            geometry = feature.getJSONObject("geometry"),
            p = feature.getJSONObject("properties");
        if (!"Point".equals(geometry.optString("type"))) continue;
        JSONArray xy = geometry.getJSONArray("coordinates");
        // GeoJSON is longitude first; internal coordinates are WGS84 latitude first.
        Coordinate point = new Coordinate(xy.getDouble(1), xy.getDouble(0));
        String name = p.optString("name", p.optString("street", p.optString("city", "地点")));
        LinkedHashSet<String> parts = new LinkedHashSet<>();
        for (String key :
            List.of("country", "state", "city", "district", "street", "housenumber")) {
          String part = p.optString(key, "").trim();
          if (!part.isBlank() && !part.equals(name)) parts.add(part);
        }
        String identity = name + "|" + point;
        if (seen.add(identity)) result.add(new PlaceResult(name, String.join(" · ", parts), point));
      } catch (JSONException | IllegalArgumentException ignored) {
        /* Skip malformed individual results. */
      }
    }
    return List.copyOf(result);
  }
}
