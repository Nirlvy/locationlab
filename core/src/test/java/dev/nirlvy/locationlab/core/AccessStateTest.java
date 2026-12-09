package dev.nirlvy.locationlab.core;

import static org.junit.Assert.*;

import java.util.List;
import org.junit.Test;

public class AccessStateTest {
  @Test
  public void coarseOnlyDoesNotPermitPreciseTesting() {
    var s = new AccessState(false, true, true, true);
    assertEquals(List.of(AccessState.Missing.PRECISE_LOCATION), s.missing(false));
    assertFalse(s.ready(true));
  }

  @Test
  public void mockAuthorizationGatesOnlyMockMode() {
    var s = new AccessState(true, true, true, false);
    assertTrue(s.ready(false));
    assertEquals(List.of(AccessState.Missing.MOCK_APP), s.missing(true));
  }

  @Test
  public void disabledLocationGatesBothModesAndReportsAllMissingConditions() {
    var s = new AccessState(false, false, false, false);
    assertEquals(3, s.missing(true).size());
    assertEquals(2, s.missing(false).size());
    assertFalse(new AccessState(true, true, false, true).ready(false));
    assertTrue(new AccessState(true, true, true, true).ready(true));
  }

  @Test
  public void denialFlowDistinguishesFirstAskRetryAndSettings() {
    assertFalse(AccessState.needsSettings(false, false, false));
    assertFalse(AccessState.needsSettings(false, true, true));
    assertTrue(AccessState.needsSettings(false, true, false));
    assertFalse(AccessState.needsSettings(true, true, false));
  }

  @Test
  public void oldUsageCannotClaimSuccessInStoppedOrDisconnectedSession() {
    assertEquals(ModuleState.INACTIVE, ModuleState.from(false, 10000, 10000, 11000));
    assertEquals(ModuleState.WAITING, ModuleState.from(true, 0, 10000, 11000));
    assertEquals(ModuleState.WAITING, ModuleState.from(true, 10000, 10000, 15000));
  }

  @Test
  public void handshakeAndActualUsageAreDistinct() {
    assertEquals(ModuleState.CONNECTED, ModuleState.from(true, 10000, 0, 11000));
    assertEquals(ModuleState.USED, ModuleState.from(true, 10000, 10000, 11000));
  }
}
