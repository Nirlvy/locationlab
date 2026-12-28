package dev.nirlvy.locationlab.core;

import static org.junit.Assert.*;

import org.junit.Test;

public class RootAvailabilityTest {
  private final RootAvailability modules = new RootAvailability("2");

  @Test
  public void failedSystemChecksOverrideLiveClaimsUntilRecheckedOrExpired() {
    for (var reason :
        new RootAvailability.State[] {
          RootAvailability.State.CHECK_REQUIRED,
          RootAvailability.State.UNSUPPORTED,
          RootAvailability.State.SYSTEM_ERROR
        }) {
      var live = new RootAvailability("2");
      live.system(100, "2", 3, true);
      live.rejectSystem(200, "2", reason);
      live.application(210, "2", true);
      var refused = live.snapshot(210);
      assertEquals(reason, refused.state());
      assertFalse(refused.allows(LocationMode.ROOT));
      assertTrue(refused.allows(LocationMode.MOCK));
      assertFalse(refused.periodic());
      assertEquals(0, refused.routes());
      assertEquals(reason, live.state(4200));
      assertEquals(RootAvailability.State.APP, live.state(4201));
      live.rejectSystem(4500, "1", reason);
      assertEquals(RootAvailability.State.VERSION_MISMATCH, live.state(4500));
      live.system(4600, "2", 2, false);
      assertEquals(RootAvailability.State.SYSTEM, live.state(4600));
      assertFalse(live.periodic(4600));
    }
  }

  @Test
  public void neverUsesSavedModeOrApplicationClaimsAlone() {
    modules.application(100, "2", false);
    assertFalse(modules.allows(LocationMode.preference("root"), 100));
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
  public void aLiveAppCanContinueButCannotClaimExpiredSystemCapabilities() {
    modules.system(100, "2", 3, true);
    modules.application(3500, "2", true);
    assertTrue(modules.periodic(4100));
    assertEquals(RootAvailability.State.APP, modules.state(4101));
    assertTrue(modules.allows(LocationMode.ROOT, 4101));
    assertFalse(modules.periodic(4101));
    assertEquals(0, modules.routes(4101));
    modules.system(4200, "2", 1, false);
    assertEquals(RootAvailability.State.SYSTEM, modules.state(4200));
    assertFalse(modules.periodic(4200));
    assertFalse(modules.allows(LocationMode.ROOT, 8201));
  }

  @Test
  public void rootExpiresWhileMockRemainsAvailable() {
    modules.system(100, "1", 3, true);
    assertEquals(RootAvailability.State.VERSION_MISMATCH, modules.state(100));
    modules.system(200, "2", 0, false);
    assertEquals(RootAvailability.State.NO_ROUTES, modules.state(200));
    modules.system(300, "2", 2, false);
    assertTrue(modules.allows(LocationMode.ROOT, 300));
    assertFalse(modules.periodic(300));
    modules.system(310, "2", 0, true);
    assertTrue(modules.periodic(4310));
    assertFalse(modules.allows(LocationMode.ROOT, 309));
    assertTrue(modules.allows(LocationMode.ROOT, 4310));
    assertFalse(modules.allows(LocationMode.ROOT, 4311));
    assertTrue(modules.allows(LocationMode.MOCK, 4311));
    assertFalse(modules.periodic(4311));
  }
}
