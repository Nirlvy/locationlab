package dev.nirlvy.locationlab.core;

import static org.junit.Assert.*;

import org.junit.Test;

public class LocationModeTest {
  @Test
  public void existingSettingsKeepTheirOutputAndPermissionRequirements() {
    assertEquals(LocationMode.MOCK, LocationMode.preference("mock"));
    assertEquals(LocationMode.ROOT, LocationMode.preference("root"));
    assertFalse(LocationMode.MOCK.usesModule);
    assertFalse(LocationMode.ROOT.usesMock);
    assertTrue(new AccessState(true, true, true, false).ready(LocationMode.ROOT.usesMock));
    assertFalse(LocationMode.hasMockOutput("root"));
    assertNull(LocationMode.from("unknown"));
    assertFalse(LocationMode.hasMockOutput(null));
  }

  @Test
  public void compatibilityKeepsTheSameProviderCadenceAndNeedsMockAuthorization() {
    LocationMode mode = LocationMode.from("root_compat");
    assertEquals(mode, LocationMode.preference(mode.id));
    assertTrue(mode.usesModule);
    assertTrue(LocationMode.hasMockOutput(mode.id));
    assertEquals(500, mode.intervalMillis());
    assertEquals(LocationMode.MOCK.intervalMillis(), mode.intervalMillis());
    assertFalse(new AccessState(true, true, true, false).ready(mode.usesMock));
    assertTrue(new AccessState(true, true, true, true).ready(mode.usesMock));
  }

  @Test
  public void aReportFromAnotherPackageCannotMakeAnAppLookActive() {
    ModuleClients clients = new ModuleClients();
    clients.record("example.chat", "1", 1000, false);
    clients.record("example.map", "1", 2000, true);
    var entries = clients.snapshot();
    assertEquals(ModuleState.CONNECTED, entries.get(0).state(2000));
    assertEquals(ModuleState.USED, entries.get(1).state(2000));
    assertEquals(ModuleState.WAITING, entries.get(0).state(5001));
    clients.record("example.map", "1", 3000, false);
    assertEquals(ModuleState.USED, clients.snapshot().get(1).state(3000));
    clients.record("example.map", "2", 3100, false);
    assertEquals(ModuleState.CONNECTED, clients.snapshot().get(1).state(3100));
  }
}
