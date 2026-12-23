package dev.nirlvy.locationlab.core;

import static org.junit.Assert.*;

import org.junit.Test;

public class RootAvailabilityTest {
  private final RootAvailability modules = new RootAvailability("2");

  @Test
  public void neverUsesSavedModeOrApplicationClaimsAlone() {
    modules.application(100, "2", false);
    assertFalse(modules.allows(LocationMode.preference("root"), 100));
    assertFalse(modules.allows(LocationMode.ROOT_COMPAT, 100));
    assertTrue(modules.allows(LocationMode.MOCK, 100));
    assertFalse(modules.allows(null, 100));
    modules.application(110, "1", true);
    assertEquals(RootAvailability.State.UNAVAILABLE, modules.state(110));
    modules.application(120, "2", true);
    assertEquals(RootAvailability.State.APP, modules.state(120));
    assertFalse(modules.periodic(120));
    assertFalse(modules.allows(LocationMode.ROOT, 4121));
  }

  @Test
  public void needsUsableCurrentSystemAndExpiresInBothModes() {
    modules.system(100, "1", 3, true);
    assertEquals(RootAvailability.State.VERSION_MISMATCH, modules.state(100));
    modules.system(200, "2", 0, false);
    assertEquals(RootAvailability.State.NO_ROUTES, modules.state(200));
    modules.system(300, "2", 2, false);
    assertTrue(modules.allows(LocationMode.ROOT, 300));
    assertFalse(modules.periodic(300));
    modules.system(310, "2", 0, true);
    assertTrue(modules.periodic(4310));
    for (LocationMode mode : new LocationMode[] {LocationMode.ROOT, LocationMode.ROOT_COMPAT}) {
      assertFalse(modules.allows(mode, 309));
      assertTrue(modules.allows(mode, 4310));
      assertFalse(modules.allows(mode, 4311));
    }
    assertFalse(modules.periodic(4311));
  }
}
