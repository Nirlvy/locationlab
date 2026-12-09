package dev.nirlvy.locationlab;

import static org.junit.Assert.*;

import dev.nirlvy.locationlab.core.Coordinate;
import org.json.JSONException;
import org.junit.Test;

public class PlaceResultTest {
  private static final String POINT =
      """
      {"type":"Feature","geometry":{"type":"Point","coordinates":[121.3161097,31.1961169]},
       "properties":{"name":"上海虹桥站","country":"中国","state":"上海市","city":"闵行区"}}
      """;

  @Test
  public void geoJsonLongitudeFirstBecomesWgsLatitudeFirstWithoutGcjShift() throws Exception {
    var result = PlaceResult.parsePhoton("{\"features\":[" + POINT + "]}").get(0);
    assertEquals(new Coordinate(31.1961169, 121.3161097), result.point());
    assertEquals("上海虹桥站", result.name());
    assertEquals("中国 · 上海市 · 闵行区", result.address());
  }

  @Test
  public void malformedAndNonPointItemsDoNotDiscardValidMatches() throws Exception {
    String invalid =
        """
        {"geometry":{"type":"Point","coordinates":[181,95]},"properties":{"name":"bad"}},
        {"geometry":{"type":"Polygon","coordinates":[]},"properties":{}},{}
        """;
    var result =
        PlaceResult.parsePhoton("{\"features\":[" + invalid + "," + POINT + "," + POINT + "]}");
    assertEquals(1, result.size());
    assertEquals("上海虹桥站", result.get(0).name());
  }

  @Test
  public void emptyResultRemainsEmpty() throws Exception {
    assertTrue(PlaceResult.parsePhoton("{\"features\":[]}").isEmpty());
  }

  @Test(expected = JSONException.class)
  public void invalidEnvelopeIsNotShownAsNoMatches() throws Exception {
    PlaceResult.parsePhoton("{\"error\":\"unavailable\"}");
  }

  @Test
  public void localHistoryPreservesUnicodeAddressAndCoordinatePrecision() throws Exception {
    PlaceResult original =
        new PlaceResult("虹桥站", "上海 · 闵行", new Coordinate(31.1961169, 121.3161097));
    assertEquals(original, PlaceResult.fromJson(original.json()));
  }
}
