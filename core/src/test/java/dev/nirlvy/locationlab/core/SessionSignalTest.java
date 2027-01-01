package dev.nirlvy.locationlab.core;

import static org.junit.Assert.*;

import org.junit.Test;

public class SessionSignalTest {
  @Test
  public void signalOnlyBundleNeverFabricatesZeroCoordinatesAndRespectsLeaseBoundary() {
    SessionSignal signal = SessionSignal.parse(false, false, false, 0, 0, true, 1000, true);
    assertNull(signal.point());
    assertFalse(signal.isolate());
    assertFalse(signal.hasPoint(1000));
    assertTrue(signal.isMasking(1000));
    assertTrue(signal.isMasking(4500)); // exactly 3500 ms TTL
    assertFalse(signal.isMasking(4501)); // expired
    assertFalse(signal.isMasking(999)); // clock before beat
  }

  @Test
  public void coordinateBundleEnablesBothCoordinateAndMaskWithinLease() {
    SessionSignal full = SessionSignal.parse(true, true, true, 31.2, 121.5, false, 2000, true);
    assertEquals(new Coordinate(31.2, 121.5), full.point());
    assertTrue(full.isolate());
    assertTrue(full.hasPoint(2000));
    assertTrue(full.isMasking(5500));
    assertFalse(full.hasPoint(5501));
    assertFalse(full.isMasking(5501));
  }

  @Test
  public void missingOrInvalidCoordinatesFallBackCleanlyWithoutZeroFallback() {
    SessionSignal missing = SessionSignal.parse(true, true, false, 0, 0, false, 2000, true);
    assertEquals(SessionSignal.OFF, missing);
    assertFalse(missing.hasPoint(2000));
    assertFalse(missing.isMasking(2000));

    SessionSignal invalid =
        SessionSignal.parse(true, true, true, Double.NaN, 121.5, true, 2000, true);
    assertNull(invalid.point());
    assertFalse(invalid.isolate());
    assertFalse(invalid.hasPoint(2000));
    assertTrue(invalid.isMasking(2000));
  }
}
