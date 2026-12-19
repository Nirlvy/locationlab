package dev.nirlvy.locationlab.core;

import static org.junit.Assert.*;

import org.junit.Test;

public class CoordinateSystemTest {
  @Test
  public void gcjIsDefaultIncludingOnUpgrade() {
    assertSame(CoordinateSystem.GCJ02, CoordinateSystem.selected(null));
    assertSame(CoordinateSystem.GCJ02, CoordinateSystem.selected(""));
    assertSame(CoordinateSystem.GCJ02, CoordinateSystem.selected("legacy"));
    assertSame(CoordinateSystem.WGS84, CoordinateSystem.selected("WGS84"));
  }

  @Test
  public void displayAndEntryUseLongitudeFirstInAllModes() {
    var gps = new Coordinate(39.908823, 116.397470);
    assertEquals("116.397470, 39.908823", CoordinateSystem.WGS84.format(gps));
    assertTrue(CoordinateSystem.GCJ02.format(gps).startsWith("116.403"));
    for (CoordinateSystem system : CoordinateSystem.values()) {
      String[] pair = system.format(gps).split(",");
      var read = system.parse(pair[0], pair[1]);
      assertEquals(gps.latitude(), read.latitude(), 0.000001);
      assertEquals(gps.longitude(), read.longitude(), 0.000001);
    }
  }

  @Test
  public void baiduDegreesAreConvertedExactlyOnceViaGcj() {
    var gcj = new Coordinate(39.915, 116.404);
    var gps = Coordinates.toWgs(gcj);
    var bd = CoordinateSystem.BD09;
    assertSame(bd, CoordinateSystem.selected("BD09"));
    assertEquals("116.410369, 39.921337", bd.format(gps));
    var reread = bd.parse("116.41036949371", "39.92133699351");
    assertEquals(gps.latitude(), reread.latitude(), 1e-8);
    assertEquals(gps.longitude(), reread.longitude(), 1e-8);
    assertEquals("116.404000, 39.915000", CoordinateSystem.GCJ02.format(reread));
    var outside = new Coordinate(-33.8688, 151.2093);
    assertSame(outside, bd.toWgs(outside));
    assertSame(outside, bd.display(outside));
  }

  @Test
  public void repeatedDisplayDoesNotMutateStoredWgs() {
    var gps = new Coordinate(31.237, 121.487);
    String text = CoordinateSystem.GCJ02.format(gps);
    assertNotEquals(text, CoordinateSystem.WGS84.format(gps));
    for (int i = 0; i < 5; i++) {
      assertEquals("121.487000, 31.237000", CoordinateSystem.WGS84.format(gps));
      assertEquals(text, CoordinateSystem.GCJ02.format(gps));
    }
    assertSame(gps, CoordinateSystem.WGS84.display(gps));
    assertThrows(IllegalArgumentException.class, () -> CoordinateSystem.GCJ02.parse("181", "31"));
    assertThrows(IllegalArgumentException.class, () -> CoordinateSystem.WGS84.parse("0", "-91"));
  }
}
