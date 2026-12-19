package dev.nirlvy.locationlab;

import java.util.*;

/** A city hint must not turn names like 北京大学 into a search for 大学. */
record PlaceTerms(
    String original, String city, String keyword, boolean selectedCity, String district) {
  record Region(String city, String province, List<String> areas) {}

  static List<Region> regions(List<String> rows) {
    List<Region> result = new ArrayList<>(rows.size());
    for (String row : rows) {
      String[] fields = row.split("\\|");
      result.add(
          new Region(
              fields[0], fields[1], List.copyOf(Arrays.asList(fields).subList(2, fields.length))));
    }
    result.sort(Comparator.comparingInt((Region region) -> region.city.length()).reversed());
    return List.copyOf(result);
  }

  static String cityName(String text) {
    String name = text.trim();
    if (name.isEmpty() || name.equals("全国")) return "";
    if (!name.matches("[\\p{L}·]{2,24}")) throw new IllegalArgumentException("请输入城市名称，例如上海、苏州");
    return name.length() > 2 && name.endsWith("市") ? name.substring(0, name.length() - 1) : name;
  }

  static PlaceTerms of(String raw, String preferred, List<Region> names) {
    String original = raw.replace('　', ' ').trim().replaceAll("\\s+", " ");
    if (original.length() < 2 || original.length() > 100)
      throw new IllegalArgumentException("请输入 2～100 个字符的地点或地址");
    String selected = cityName(preferred);
    for (Region region : names) {
      String city = region.city;
      if (!selected.isEmpty() && !selected.equals(city)) continue;
      String rest = original;
      if (!rest.startsWith(city) && rest.startsWith(region.province)) {
        rest = rest.substring(region.province.length()).trim();
      }
      if (rest.startsWith(city)) {
        rest = rest.substring(city.length()).trim();
        if (rest.startsWith("市") && rest.length() >= 3) rest = rest.substring(1).trim();
      } else if (selected.isEmpty()) continue;
      else rest = original;
      if (rest.length() < 2) break;

      String district = "";
      for (String area : region.areas) {
        if (!rest.startsWith(area)) continue;
        String poi = rest.substring(area.length()).trim();
        if (poi.length() >= 2) {
          district = area;
          rest = poi;
        }
        break;
      }
      return new PlaceTerms(original, city, rest, !selected.isEmpty(), district);
    }
    return new PlaceTerms(original, selected, original, !selected.isEmpty(), "");
  }

  String systemQuery() {
    return selectedCity && !original.startsWith(city) && !original.contains(city + "市")
        ? city + " " + original
        : original;
  }

  String vendorQuery() {
    if (!city.isEmpty() && (original.startsWith(city + " ") || original.startsWith(city + "市 ")))
      return original.substring(original.indexOf(' ') + 1);
    return original;
  }

  // Preserve the user's exact spelling first. Retry only incomplete city-qualified matches.
  List<String> photonQueries() {
    Set<String> variants = new LinkedHashSet<>();
    variants.add(original);
    if (!city.isEmpty()) {
      variants.add(keyword);
      if (!keyword.startsWith(city)) variants.add(city + " " + keyword);
    }
    return List.copyOf(variants);
  }

  private boolean inCity(PlaceResult place) {
    if (city.isEmpty()) return true;
    for (String part : place.address().split(" · ")) {
      if (part.equals(city) || part.startsWith(city + "市") || part.equals(city + "地区")) return true;
    }
    return false;
  }

  boolean goodPhotonMatch(List<PlaceResult> places) {
    if (city.isEmpty()) return true;
    for (PlaceResult place : places) {
      if ((inCity(place) && place.name().contains(keyword))
          || (!selectedCity && place.name().equals(original))) return true;
    }
    return false;
  }

  List<PlaceResult> supplement(List<PlaceResult> places) {
    List<PlaceResult> matches = new ArrayList<>();
    for (PlaceResult place : places) if (inCity(place)) PlaceResult.addUnique(matches, place);
    return matches;
  }
}
