package dev.nirlvy.locationlab;

import static org.junit.Assert.*;

import dev.nirlvy.locationlab.core.LocationMode;
import java.util.HashSet;
import java.util.Random;
import org.junit.Test;

public class MockFixTest {
  @Test
  public void sampleJitterStaysWithinConfiguredBoundsAndVariesAcrossFrames() {
    Random random = new Random(42L);
    var accuracies = new HashSet<Float>();
    var speeds = new HashSet<Float>();
    var bearings = new HashSet<Float>();
    var altitudes = new HashSet<Double>();
    var satellites = new HashSet<Integer>();
    var cn0s = new HashSet<Integer>();
    for (int i = 0; i < 500; i++) {
      MockFix.Sample s = MockFix.Sample.next(random);
      assertTrue("accuracy=" + s.accuracy(), s.accuracy() >= 4f && s.accuracy() <= 7f);
      assertTrue("speed=" + s.speed(), s.speed() >= 0f && s.speed() <= 0.03f);
      assertTrue("bearing=" + s.bearing(), s.bearing() >= 0f && s.bearing() <= 3f);
      assertTrue("altitude=" + s.altitude(), s.altitude() >= 24.0 && s.altitude() <= 36.0);
      assertTrue("satellites=" + s.satellites(), s.satellites() >= 7 && s.satellites() <= 11);
      assertTrue("meanCn0=" + s.meanCn0(), s.meanCn0() >= 30 && s.meanCn0() <= 40);
      assertTrue("maxCn0=" + s.maxCn0(), s.maxCn0() >= s.meanCn0());
      accuracies.add(s.accuracy());
      speeds.add(s.speed());
      bearings.add(s.bearing());
      altitudes.add(s.altitude());
      satellites.add(s.satellites());
      cn0s.add(s.meanCn0());
    }
    assertTrue(accuracies.size() > 50);
    assertTrue(speeds.size() > 50);
    assertTrue(bearings.size() > 50);
    assertTrue(altitudes.size() > 50);
    assertEquals(5, satellites.size());
    assertEquals(11, cn0s.size());
  }

  @Test
  public void mockTickBreaksFixed500msGridWithPlusMinus60msJitter() {
    Random random = new Random(7L);
    var seen = new HashSet<Long>();
    for (int i = 0; i < 500; i++) {
      long delay = LocationSessionService.tickIntervalMillis(LocationMode.MOCK, random);
      assertTrue("delay=" + delay, delay >= 440 && delay <= 560);
      seen.add(delay);
      assertEquals(1000L, LocationSessionService.tickIntervalMillis(LocationMode.ROOT, random));
    }
    assertTrue(seen.size() > 50);
    assertTrue(seen.stream().anyMatch(v -> v < 500));
    assertTrue(seen.stream().anyMatch(v -> v > 500));
  }

  @SuppressWarnings("unused")
  private static final class MethodBackedProperties {
    public boolean hasNetworkRequirement() {
      return false;
    }

    public boolean hasSatelliteRequirement() {
      return true;
    }

    public boolean hasCellRequirement() {
      return false;
    }

    public boolean hasMonetaryCost() {
      return false;
    }

    public boolean hasAltitudeSupport() {
      return true;
    }

    public boolean hasSpeedSupport() {
      return true;
    }

    public boolean hasBearingSupport() {
      return true;
    }

    public int getPowerUsage() {
      return 3;
    }

    public int getAccuracy() {
      return 1;
    }
  }

  @SuppressWarnings("unused")
  private static final class FieldBackedProperties {
    public final boolean mRequiresNetwork = true;
    public final boolean mRequiresSatellite = false;
    public final boolean mRequiresCell = true;
    public final boolean mHasMonetaryCost = false;
    public final boolean mSupportsAltitude = false;
    public final boolean mSupportsSpeed = false;
    public final boolean mSupportsBearing = false;
    public final int mPowerRequirement = 0; // out of range -> clamped to POWER_USAGE_LOW (1)
    public final int mAccuracy = 2;
  }

  @SuppressWarnings("unused")
  private static final class FakeProvider {
    private final Object props;

    FakeProvider(Object props) {
      this.props = props;
    }

    public Object getProperties() {
      return props;
    }
  }

  @Test
  public void reflectsProviderPropertiesAndFallsBackSafelyWhenUnavailable() {
    var gps =
        LocationSessionService.readReflectedProperties(
            new FakeProvider(new MethodBackedProperties()));
    assertNotNull(gps);
    assertTrue(gps.requiresSatellite());
    assertFalse(gps.requiresNetwork());
    assertEquals(3, gps.powerUsage());
    assertEquals(1, gps.accuracy());

    var network =
        LocationSessionService.readReflectedProperties(
            new FakeProvider(new FieldBackedProperties()));
    assertNotNull(network);
    assertTrue(network.requiresNetwork());
    assertTrue(network.requiresCell());
    assertFalse(network.supportsAltitude());
    assertEquals(1, network.powerUsage());
    assertEquals(2, network.accuracy());

    assertNull(LocationSessionService.readReflectedProperties(new FakeProvider(null)));
    assertNull(LocationSessionService.readReflectedProperties(new Object()));
    assertNull(LocationSessionService.readReflectedProperties(null));
  }
}
