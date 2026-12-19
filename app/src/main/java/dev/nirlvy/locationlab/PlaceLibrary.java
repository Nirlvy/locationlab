package dev.nirlvy.locationlab;

import android.content.SharedPreferences;
import dev.nirlvy.locationlab.core.Coordinate;
import java.util.*;
import org.json.*;

/**
 * The selected point, favorites and history have distinct lifetimes. All edits run on the UI
 * thread.
 */
final class PlaceLibrary {
  private static final String HISTORY = "place_history", FAVORITES = "place_favorites";
  private final SharedPreferences prefs;

  PlaceLibrary(SharedPreferences prefs) {
    this.prefs = prefs;
  }

  List<PlaceResult> favorites() {
    return decode(prefs.getString(FAVORITES, "[]"));
  }

  List<PlaceResult> recent() {
    return decode(prefs.getString(HISTORY, "[]"));
  }

  void clearRecent() {
    prefs.edit().remove(HISTORY).apply();
  }

  void remember(PlaceResult place) {
    prefs.edit().putString(HISTORY, encode(prepend(recent(), place, 6))).apply();
  }

  void saveFavorite(PlaceResult place) {
    prefs
        .edit()
        .putString(FAVORITES, encode(prepend(favorites(), place, Integer.MAX_VALUE)))
        .apply();
  }

  void removeFavorite(Coordinate point) {
    List<PlaceResult> saved = new ArrayList<>(favorites());
    saved.removeIf(p -> p.point().near(point));
    prefs.edit().putString(FAVORITES, encode(saved)).apply();
  }

  static PlaceResult at(List<PlaceResult> places, Coordinate point) {
    for (PlaceResult p : places) if (p.point().near(point)) return p;
    return null;
  }

  static List<PlaceResult> prepend(List<PlaceResult> existing, PlaceResult next, int limit) {
    List<PlaceResult> updated = new ArrayList<>();
    updated.add(next);
    for (PlaceResult p : existing) {
      if (updated.size() >= limit) break;
      if (!p.point().near(next.point())) updated.add(p);
    }
    return List.copyOf(updated);
  }

  static List<PlaceResult> matching(List<PlaceResult> places, String query) {
    String word = query.trim().toLowerCase(Locale.ROOT);
    if (word.isEmpty()) return places;
    List<PlaceResult> matches = new ArrayList<>();
    for (PlaceResult place : places) {
      if (place.name().toLowerCase(Locale.ROOT).contains(word)
          || place.address().toLowerCase(Locale.ROOT).contains(word)) matches.add(place);
    }
    return matches;
  }

  static List<PlaceResult> decode(String json) {
    List<PlaceResult> places = new ArrayList<>();
    try {
      JSONArray array = new JSONArray(json);
      for (int i = 0; i < array.length(); i++) {
        try {
          places.add(PlaceResult.fromJson(array.getJSONObject(i)));
        } catch (JSONException | IllegalArgumentException invalidRow) {
          // One corrupted entry should not hide the other saved places.
        }
      }
    } catch (JSONException invalidArray) {
      return List.of();
    }
    return List.copyOf(places);
  }

  static String encode(List<PlaceResult> places) {
    JSONArray array = new JSONArray();
    for (PlaceResult place : places) {
      try {
        array.put(place.json());
      } catch (JSONException e) {
        throw new IllegalArgumentException("地点数据无法保存", e);
      }
    }
    return array.toString();
  }
}
