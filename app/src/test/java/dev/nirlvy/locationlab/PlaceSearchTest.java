package dev.nirlvy.locationlab;

import static org.junit.Assert.*;

import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.CoordinateSystem;
import dev.nirlvy.locationlab.core.Coordinates;
import java.io.*;
import java.util.*;
import org.json.*;
import org.junit.Test;

public class PlaceSearchTest {
  private static PlaceResult point(int index) {
    return new PlaceResult("站点 " + index, "徐汇区", new Coordinate(31 + index * .01, 121));
  }

  @Test
  public void libraryRestoresMoreThanEightAndKeepsHistorySeparate() {
    List<PlaceResult> favorites = List.of(), recent = List.of();
    for (int i = 0; i < 26; i++) {
      favorites = PlaceLibrary.prepend(favorites, point(i), Integer.MAX_VALUE);
      recent = PlaceLibrary.prepend(recent, point(i), 6);
    }
    assertEquals(6, recent.size());
    assertEquals(point(20), recent.get(5));
    assertEquals(26, favorites.size());
    assertEquals(favorites, PlaceLibrary.decode(PlaceLibrary.encode(favorites)));
    assertEquals(26, PlaceLibrary.matching(favorites, " 徐汇 ").size());
    assertEquals(List.of(point(19)), PlaceLibrary.matching(favorites, "点 19"));
  }

  @Test
  public void renamingIsByPositionAndAllowsSameNamesAtDifferentLocations() {
    PlaceResult p = new PlaceResult("Home", "浦东", new Coordinate(31.0000001, 121));
    List<PlaceResult> places = PlaceLibrary.prepend(List.of(point(0), point(1)), p, 100);
    assertEquals(List.of(p, point(1)), places);
    assertEquals(p, PlaceLibrary.at(places, point(0).point()));
    assertEquals(List.of(p), PlaceLibrary.matching(places, "HOME"));
    assertEquals(
        3,
        PlaceLibrary.prepend(places, new PlaceResult("Home", "上海", new Coordinate(31.1, 121)), 100)
            .size());
  }

  @Test
  public void legacyHistoryAndUnreadableRows() {
    String rows =
        """
        [null,{"lat":100,"lon":0,"name":"bad"},{"name":"上海","lat":31,"lon":121}]
        """;
    assertEquals(
        List.of(new PlaceResult("上海", "", new Coordinate(31, 121))), PlaceLibrary.decode(rows));
    assertTrue(PlaceLibrary.decode("broken").isEmpty());
  }

  @Test
  public void coordinatesAndAmapMarkersAreResolvedLocally() {
    CoordinateSystem gcj = CoordinateSystem.GCJ02, wgs = CoordinateSystem.WGS84;
    Coordinate raw = new Coordinate(31.25, 121.5);
    assertEquals(raw, PlaceQuery.local("31.25，121.5", wgs).point());
    assertEquals(raw, PlaceQuery.local("WGS84 121.5,31.25", gcj).point());
    assertEquals(new Coordinate(-1, -2), PlaceQuery.local("-2, -1", gcj).point());
    Coordinate shifted = Coordinates.toWgs(raw);
    assertEquals(shifted, PlaceQuery.local("121.5,31.25", gcj).point());
    assertEquals(shifted, PlaceQuery.local("31.25，121.5", gcj).point());
    assertEquals(shifted, PlaceQuery.local("高德 121.5,31.25", wgs).point());
    assertEquals(shifted, PlaceQuery.local("GCJ-02：121.5,31.25", wgs).point());
    String marker = "https://uri.amap.com/marker?position=121.5%2C31.25&name=地铁站";
    assertEquals(shifted, PlaceQuery.local(marker, wgs).point());
    assertEquals("地铁站", PlaceQuery.local(marker, gcj).name());
    assertEquals(raw, PlaceQuery.local(marker + "&coordinate=wgs84", gcj).point());
    assertNull(PlaceQuery.local("高德 大厦", gcj));
    assertNull(PlaceQuery.local("上海虹桥站", gcj));
  }

  @Test
  public void pastedCoordinatesWithSpacesStayOnDevice() {
    Coordinate wgs = new Coordinate(31.25, 121.5);
    CoordinateSystem gcj = CoordinateSystem.GCJ02;
    assertEquals(wgs, PlaceQuery.local("GPS 121.5  31.25", gcj).point());
    assertEquals(Coordinates.toWgs(wgs), PlaceQuery.local("121.5 31.25", gcj).point());
    assertEquals(Coordinates.toWgs(wgs), PlaceQuery.local("31.25\t121.5", gcj).point());
    assertEquals(wgs, PlaceQuery.local("geo:31.25,121.5?z=16", gcj).point());
    var marked = PlaceQuery.local("geo:0,0?q=31.25%2C121.5(%E7%AB%99)", gcj);
    assertEquals("站", marked.name());
    assertEquals(wgs, marked.point());
    assertNull(PlaceQuery.local("上海 2026", gcj));
  }

  @Test
  public void typographicCoordinatesNeverFallThroughToOnlinePlaceSearch() {
    var expected = new Coordinate(51.5072, -0.1276);
    assertEquals(
        expected, PlaceQuery.local("WGS84 −0.1276,\u00a051.5072", CoordinateSystem.GCJ02).point());
    assertEquals(
        expected, PlaceQuery.local("-0.1276\u202f51.5072", CoordinateSystem.WGS84).point());
    for (String input : List.of("121.5；31.25", "GPS 121.5; 31.25")) {
      assertThrows(
          input,
          IllegalArgumentException.class,
          () -> PlaceQuery.local(input, CoordinateSystem.GCJ02));
    }
    assertNull(PlaceQuery.local("滨江路 123 号", CoordinateSystem.WGS84));
  }

  @Test
  public void geoLinksDecodeIndividualValuesWithoutTreatingLabelTextAsAnotherPoint() {
    var wgs = new Coordinate(31.25, 121.5);
    var datum = CoordinateSystem.GCJ02;
    var labeled = PlaceQuery.local("geo:0,0?z=15&q=31.25%2C121.5(A%26B+%2B+C)", datum);
    assertEquals(wgs, labeled.point());
    assertEquals("A&B + C", labeled.name());
    assertEquals(wgs, PlaceQuery.local("geo:31.25,121.5?label=A%26q%3D0%2C0", datum).point());
  }

  @Test
  public void geoLinksWithMissingOrCompetingQueryPointsStayLocalAndAreRejected() {
    for (String input :
        List.of(
            "geo:0,0?q",
            "geo:0,0?q=",
            "geo:0,0?q=31,121&q=32,122",
            "geo:0,0?q=31,121&%71=32,122",
            "geo:0,0?q=31,121&q")) {
      assertThrows(
          input,
          IllegalArgumentException.class,
          () -> PlaceQuery.local(input, CoordinateSystem.GCJ02));
    }
  }

  @Test
  public void malformedCoordinatesAndLinksAreNeverTreatedAsNetworkQueries() {
    for (String input :
        List.of(
            "181,31",
            "1e309,0",
            "1,2,3",
            "1,",
            "181 31",
            "geo:91,10",
            "geo:0,0?q=address",
            "geo:0,0?q=91,10",
            "高德 121,91",
            "https://example.org/marker?position=120,30",
            "https://uri.amap.com/marker?position=120,30&coordinate=unknown")) {
      assertThrows(
          IllegalArgumentException.class, () -> PlaceQuery.local(input, CoordinateSystem.GCJ02));
    }
  }

  @Test
  public void amapExtractsDifferentBranchesAndConvertsOnlyOnce() throws Exception {
    String response =
        """
{"status":"1","pois":[{},null,{"name":"错误","location":"1,x"},
  {"name":"地铁","location":"116.403714,39.910226","pname":"北京","cityname":"北京","adname":"东城","address":[]},
  {"name":"地铁","location":"116.403715,39.910228"},
  {"name":"地铁","location":"116.45,39.93"}]}
""";
    var result = PlaceResult.parseAmap(response);
    assertEquals(2, result.size());
    assertEquals("北京 · 东城", result.get(0).address());
    assertEquals("高德", result.get(0).source());
    assertEquals(39.908823, result.get(0).point().latitude(), .000003);
    assertEquals(116.397470, result.get(0).point().longitude(), .000003);
    assertEquals(result, PlaceLibrary.decode(PlaceLibrary.encode(result)));
  }

  @Test
  public void amapFailurePointsToAnExistingControl() {
    String message = assertThrows(IllegalArgumentException.class,
        () -> PlaceResult.parseAmap("{\"status\":\"0\",\"infocode\":\"19999\"}")).getMessage();
    assertTrue(message.contains("管理密钥"));
    assertFalse(message.contains("切换搜索来源"));
    assertTrue(message.contains("19999"));
  }

  @Test
  public void amapRejectsErrorsWithoutEchoingCredentials() throws Exception {
    String denied =
        """
        {"status":"0","info":"SECRET ECHO","infocode":"10001"}
        """;
    String error =
        assertThrows(IllegalArgumentException.class, () -> PlaceResult.parseAmap(denied))
            .getMessage();
    assertTrue(error.contains("10001"));
    assertFalse(error.contains("SECRET"));
    assertThrows(JSONException.class, () -> PlaceResult.parseAmap("{\"status\":1}"));
    assertTrue(PlaceResult.parseAmap("{\"status\":1,\"pois\":[]}").isEmpty());
  }

  @Test
  public void photonAllowsMoreMatchesAndCapsValidRows() throws Exception {
    JSONArray features = new JSONArray();
    for (int i = 0; i < 30; i++)
      features.put(
          new JSONObject()
              .put(
                  "geometry",
                  new JSONObject()
                      .put("type", "Point")
                      .put("coordinates", new JSONArray().put(121).put(32)))
              .put("properties", new JSONObject().put("name", "站" + i)));
    assertEquals(
        20, PlaceResult.parsePhoton(new JSONObject().put("features", features).toString()).size());
  }

  @Test
  public void fixedKeyDestinationAndEscaping() {
    String query = "上海 #01 & 苏州";
    var amap = PlaceSearchClient.amapUrl(query, "key");
    assertTrue(amap.isHttps());
    assertEquals("restapi.amap.com", amap.host());
    assertEquals("/v5/place/text", amap.encodedPath());
    assertEquals(Set.of("keywords", "key", "page_size"), amap.queryParameterNames());
    assertEquals(query, amap.queryParameter("keywords"));
    assertEquals("25", amap.queryParameter("page_size"));
    assertThrows(
        IllegalArgumentException.class, () -> PlaceSearchClient.amapUrl("a".repeat(81), "k"));
    var photon = PlaceSearchClient.photonUrl(PlaceSearchClient.DEFAULT_ENDPOINT, query);
    assertEquals(query, photon.queryParameter("q"));
    assertEquals("20", photon.queryParameter("limit"));
    assertEquals(Set.of("q", "limit", "lang"), photon.queryParameterNames());
    assertFalse(PlaceSearchClient.validEndpoint("http://example.org/"));
    assertFalse(PlaceSearchClient.validEndpoint("https://alice@example.org/"));
    assertFalse(PlaceSearchClient.validEndpoint("https://example.org/?key=foo"));
  }

  @Test
  public void boundedResults() throws Exception {
    assertEquals(
        512000, PlaceSearchClient.readBody(new ByteArrayInputStream(new byte[512000])).length());
    assertThrows(
        IOException.class,
        () -> PlaceSearchClient.readBody(new ByteArrayInputStream(new byte[512001])));
  }

  @Test
  public void baiduInputAndMarkersHonorTheirOwnDatumAndAxisOrder() {
    CoordinateSystem bd = CoordinateSystem.BD09, wgs = CoordinateSystem.WGS84;
    Coordinate converted = bd.parse("116.410369", "39.921337");
    for (String prefix : List.of("百度", "BD09", "bd-09", "bd09ll"))
      assertEquals(converted, PlaceQuery.local(prefix + " 116.410369,39.921337", wgs).point());
    assertNull(PlaceQuery.local("百度 大厦", bd));
    String marker = "https://api.map.baidu.com/marker?location=39.921337%2C116.410369&title=测试点";
    assertEquals(converted, PlaceQuery.local(marker, wgs).point());
    assertEquals("测试点", PlaceQuery.local(marker, bd).name());
    assertEquals(
        new Coordinate(39.921337, 116.410369),
        PlaceQuery.local(marker + "&coord_type=wgs84", bd).point());
    assertEquals(
        PlaceQuery.local("腾讯 116.410369 39.921337", bd).point(),
        PlaceQuery.local(marker + "&coord_type=gcj02", wgs).point());
    for (String invalid :
        List.of(
            marker + "&coord_type=bd09mc",
            marker + "&coord_type=unknown",
            marker + "&location=1,2",
            marker.replace("39.921337", "123"),
            marker.replace("api.map.baidu.com", "api.map.baidu.com.example.org")))
      assertThrows(IllegalArgumentException.class, () -> PlaceQuery.local(invalid, wgs));
  }
}
