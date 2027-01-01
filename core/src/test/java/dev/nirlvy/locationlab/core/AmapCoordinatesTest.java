package dev.nirlvy.locationlab.core;

import static org.junit.Assert.*;

import org.junit.Test;

public class AmapCoordinatesTest {
  private final Coordinate point = new Coordinate(31.237, 121.487);

  @Test
  public void successfulMaskedFixesUseHighTrustForConfirmedDatum() {
    Integer high = 7;
    assertEquals(high, AmapCoordinates.trustedLevel(true, 0, "WGS84", true, high));
    assertEquals(high, AmapCoordinates.trustedLevel(true, 0, "GCJ02", false, high));
    assertEquals(high, AmapCoordinates.trustedLevel(true, 0, null, true, high));
    assertEquals(high, AmapCoordinates.trustedLevel(true, 0, null, false, high));
    assertEquals(high, AmapCoordinates.trustedLevel(true, 0, "", false, high));
    assertEquals(high, AmapCoordinates.trustedLevel(true, 0, " \t", true, high));
  }

  @Test
  public void unmaskedFailedOrUnconfirmedDatumFixesKeepOriginalTrust() {
    assertNull(AmapCoordinates.trustedLevel(true, 0, null, null, 1));
    assertNull(AmapCoordinates.trustedLevel(true, 0, "", null, 1));
    assertNull(AmapCoordinates.trustedLevel(true, 0, " \t", null, 1));
    assertNull(AmapCoordinates.trustedLevel(false, 0, "WGS84", false, 1));
    assertNull(AmapCoordinates.trustedLevel(true, 13, "GCJ02", true, 1));
    assertNull(AmapCoordinates.trustedLevel(true, 0, "BD09", true, 1));
  }

  @Test
  public void explicitlyWgsResultIsNotShiftedEvenIfOffsetFlagDisagrees() {
    assertEquals(point, AmapCoordinates.select(point, 0, "WGS84", true).point());
  }

  @Test
  public void gcjResultCanBeRoundTrippedToTheSelectedWgsPoint() {
    var fix = AmapCoordinates.select(point, 0, "GCJ02", false);
    assertEquals("GCJ02", fix.type());
    assertFalse(point.near(fix.point()));
    assertTrue(point.near(Coordinates.toWgs(fix.point())));
  }

  @Test
  public void errorsAndUnknownCoordinateSystemsPassThrough() {
    assertNull(AmapCoordinates.select(point, 13, "GCJ02", true));
    assertNull(AmapCoordinates.select(point, 12, "GCJ02", true));
    assertNull(AmapCoordinates.select(point, 0, "BD09", true));
    assertNull(AmapCoordinates.select(point, 0, null, null));
    assertNull(AmapCoordinates.select(null, 0, "WGS84", false));
  }

  @Test
  public void legacySdkOffsetFlagAndOverseasPointsAreHandled() {
    assertEquals(point, AmapCoordinates.select(point, 0, "", false).point());
    assertEquals("GCJ02", AmapCoordinates.select(point, 0, null, true).type());
    var overseas = new Coordinate(51.5, -0.12);
    assertEquals(overseas, AmapCoordinates.select(overseas, 0, "GCJ02", true).point());
  }

  @Test
  public void syntheticAddressIsEmittedOnlyWhenDebugIsEnabled() {
    assertEquals("", AmapCoordinates.debugAddress(false, point));
    assertEquals("", AmapCoordinates.debugAddress(true, null));
    String text = AmapCoordinates.debugAddress(true, point);
    assertTrue(text, text.startsWith("测试位置 "));
    assertTrue(text, text.contains("31.237000"));
    assertTrue(text, text.contains("121.487000"));
  }
}
