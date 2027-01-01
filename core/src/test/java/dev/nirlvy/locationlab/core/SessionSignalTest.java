package dev.nirlvy.locationlab.core;

import static org.junit.Assert.*;

import org.junit.Test;

public class SessionSignalTest {
  @Test
  public void signalOnlyBundleUnbindsIsolationFromCoordinatesAndRespectsLeaseBoundary() {
    SessionSignal signal = SessionSignal.parse(false, false, false, 0, 0, true, 1000, true);
    assertNull(signal.point());
    assertTrue(signal.isolate());
    assertFalse(signal.hasPoint(1000));
    assertTrue(signal.isMasking(1000));
    assertTrue(signal.isIsolating(1000));
    assertFalse(signal.isIsolatingWifi(1000));
    assertTrue(signal.isMasking(4500)); // exactly 3500 ms TTL
    assertTrue(signal.isIsolating(4500));
    assertFalse(signal.isMasking(4501)); // expired
    assertFalse(signal.isIsolating(4501));
    assertFalse(signal.isMasking(999)); // clock before beat
    assertFalse(signal.isIsolating(999));

    SessionSignal noIsolation = SessionSignal.parse(false, false, false, 0, 0, true, 1000, false);
    assertTrue(noIsolation.isMasking(1000));
    assertFalse(noIsolation.isIsolating(1000));
    assertFalse(noIsolation.isIsolatingWifi(1000));
  }

  @Test
  public void wifiIsolationUsesItsOwnFlagAndTheSameLease() {
    SessionSignal wifi = SessionSignal.parse(false, false, false, 0, 0, true, 1000, false, true);
    assertTrue(wifi.isolateWifi());
    assertFalse(wifi.isIsolating(1000));
    assertFalse(wifi.isIsolatingWifi(999));
    assertTrue(wifi.isIsolatingWifi(4500));
    assertFalse(wifi.isIsolatingWifi(4501));

    SessionSignal off = SessionSignal.parse(false, false, false, 0, 0, false, 1000, true, true);
    assertSame(SessionSignal.OFF, off);
    assertFalse(off.isolate());
    assertFalse(off.isolateWifi());
  }

  @Test
  public void coordinateBundleEnablesPointMaskAndIsolationWithinLease() {
    SessionSignal full = SessionSignal.parse(true, true, true, 31.2, 121.5, false, 2000, true, true);
    assertEquals(new Coordinate(31.2, 121.5), full.point());
    assertTrue(full.isolate());
    assertTrue(full.hasPoint(2000));
    assertTrue(full.isMasking(5500));
    assertTrue(full.isIsolating(5500));
    assertTrue(full.isIsolatingWifi(5500));
    assertFalse(full.hasPoint(5501));
    assertFalse(full.isMasking(5501));
    assertFalse(full.isIsolating(5501));
    assertFalse(full.isIsolatingWifi(5501));
  }

  @Test
  public void missingOrInvalidCoordinatesFallBackCleanlyWithoutZeroFallback() {
    SessionSignal missing = SessionSignal.parse(true, true, false, 0, 0, false, 2000, true);
    assertEquals(SessionSignal.OFF, missing);
    assertFalse(missing.hasPoint(2000));
    assertFalse(missing.isMasking(2000));
    assertFalse(missing.isIsolating(2000));

    SessionSignal invalid =
        SessionSignal.parse(true, true, true, Double.NaN, 121.5, true, 2000, true);
    assertNull(invalid.point());
    assertTrue(invalid.isolate());
    assertFalse(invalid.hasPoint(2000));
    assertTrue(invalid.isMasking(2000));
    assertTrue(invalid.isIsolating(2000));
  }
}
