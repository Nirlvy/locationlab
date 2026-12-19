package dev.nirlvy.locationlab.core;

import static org.junit.Assert.*;

import org.junit.Test;

public class CoordinateTest {
  @Test
  public void knownBeijingReference() {
    Coordinate p = Coordinates.toGcj(new Coordinate(39.908823, 116.397470));
    assertEquals(39.910226, p.latitude(), 0.000003);
    assertEquals(116.403714, p.longitude(), 0.000003);
  }

  @Test
  public void mapRoundTripDoesNotDrift() {
    for (Coordinate p :
        new Coordinate[] {
          new Coordinate(31.237, 121.487),
          new Coordinate(22.5431, 114.0579),
          new Coordinate(30.67, 104.06),
          new Coordinate(51.5, -0.12)
        }) {
      Coordinate restored = Coordinates.toWgs(Coordinates.toGcj(p));
      assertEquals(p.latitude(), restored.latitude(), 1e-7);
      assertEquals(p.longitude(), restored.longitude(), 1e-7);
    }
  }

  @Test
  public void rejectInvalidInputs() {
    for (double x : new double[] {Double.NaN, Double.POSITIVE_INFINITY, 91, -91}) {
      try {
        new Coordinate(x, 0);
        fail();
      } catch (IllegalArgumentException expected) {
      }
    }
  }

  @Test
  public void staleAndPreviousBootLeasesExpire() {
    assertTrue(Lease.alive(true, 10000, 11000, 3000));
    assertFalse(Lease.alive(true, 10000, 14000, 3000));
    assertFalse(Lease.alive(true, 10000, 500, 3000));
    assertFalse(Lease.alive(false, 10000, 11000, 3000));
  }

  @Test
  public void controllerRestartCannotRevivePersistedState() {
    SessionLatch original = new SessionLatch();
    original.start();
    assertTrue(original.alive(true, 10000, 11000, 3500));
    SessionLatch restarted = new SessionLatch();
    assertFalse(restarted.alive(true, 10000, 11000, 3500));
    original.stop();
    assertFalse(original.alive(true, 10000, 11000, 3500));
  }

  @Test
  public void aStalledServiceCanStillBeStoppedWithoutAdvertisingAnOldPosition() {
    SessionLatch latch = new SessionLatch();
    assertFalse(latch.owned());
    latch.start();
    assertTrue(latch.owned());
    assertFalse(latch.alive(true, 1000, 4501, 3500));
    assertTrue(latch.owned());
    latch.stop();
    assertFalse(latch.owned());
  }

  @Test
  public void wrappedMapsNormalizeDateLine() {
    assertEquals(-179, Coordinate.fromMap(0, 181).longitude(), 0);
    assertEquals(179, Coordinate.fromMap(0, -181).longitude(), 0);
    assertEquals(-180, Coordinate.fromMap(0, 540).longitude(), 0);
  }
}
