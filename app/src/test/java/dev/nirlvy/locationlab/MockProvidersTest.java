package dev.nirlvy.locationlab;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class MockProvidersTest {
  private static final List<String> ALL = List.of("gps", "network", "fused");
  private final Fake driver = new Fake();
  private final MockProviders session = new MockProviders(driver, Set.of());

  private static final class Fake implements MockProviders.Driver {
    boolean allowed = true, failStorage, revokeOnRemove;
    Set<String> record = Set.of();
    Set<String> disabled = new HashSet<>(), unreadable = new HashSet<>();
    List<String> enabled = new ArrayList<>();
    Set<String> unsupported = new HashSet<>(),
        failEnable = new HashSet<>(),
        installed = new HashSet<>(),
        failRemove = new HashSet<>();
    List<String> sent = new ArrayList<>();

    public boolean allowed() {
      return allowed;
    }

    public void add(String name) {
      if (unsupported.contains(name)) throw new UnsupportedOperationException();
      installed.add(name);
    }

    public void publish(String name) {
      if (!installed.contains(name)) throw new IllegalArgumentException();
      assertTrue(record.contains(name));
      sent.add(name);
    }

    public boolean isEnabled(String name) {
      if (unreadable.contains(name)) throw new UnsupportedOperationException();
      return !disabled.contains(name);
    }

    public void enable(String name) {
      enabled.add(name);
      disabled.remove(name);
      if (failEnable.contains(name)) throw new SecurityException();
    }

    public void remove(String name) {
      if (revokeOnRemove) {
        // Some implementations silently ignore removeTestProvider after the app-op changes.
        allowed = false;
        return;
      }
      if (failRemove.contains(name)) throw new SecurityException();
      if (!installed.remove(name)) throw new IllegalArgumentException();
    }

    public void persist(Set<String> owned) {
      if (failStorage) throw new IllegalStateException("disk full");
      record = owned;
    }
  }

  @Test
  public void onlySupportedProvidersAreUsedWhenAnOemRejectsOne() {
    driver.unsupported.add("fused");
    session.start(ALL);
    session.push();
    assertEquals(Set.of("gps", "network"), driver.record);
    assertEquals(List.of("gps", "network", "gps", "network"), driver.sent);
    assertTrue(session.warnings().contains("fused"));
    session.cleanup();
    assertTrue(driver.installed.isEmpty());
    assertTrue(driver.record.isEmpty());
  }

  @Test
  public void partiallyRegisteredProviderIsRemovedBeforeContinuing() {
    driver.failEnable.add("network");
    session.start(ALL);
    assertEquals(Set.of("gps", "fused"), driver.installed);
    assertEquals(driver.installed, driver.record);
    assertTrue(session.warnings().contains("network"));
  }

  @Test
  public void onlyDisabledOwnedChannelsAreReenabledOnChecks() {
    driver.unsupported.add("fused");
    session.start(ALL);
    driver.enabled.clear();
    driver.disabled.addAll(List.of("network", "fused"));
    driver.unreadable.add("gps");
    session.push();
    assertTrue(driver.enabled.isEmpty());
    session.push(true);
    session.push(true);
    assertEquals(List.of("network"), driver.enabled);
    assertEquals(Set.of("gps", "network"), driver.installed);
    assertEquals(Set.of("fused"), driver.disabled);
    driver.allowed = false;
    assertThrows(SecurityException.class, () -> session.push(true));
    assertEquals(List.of("network"), driver.enabled);
  }

  @Test
  public void aFailedEnableDoesNotDropWorkingChannels() {
    session.start(ALL);
    driver.disabled.add("network");
    driver.failEnable.add("network");
    session.push(true);
    assertEquals(Set.of("gps", "fused"), driver.installed);
    assertTrue(session.warnings().contains("network"));
    session.cleanup();
    assertTrue(driver.record.isEmpty());
  }

  @Test
  public void aRemovedProviderGetsOneFreshFixOnReRegistration() {
    session.start(ALL);
    driver.installed.remove("gps");
    driver.sent.clear();
    session.push();
    assertEquals(ALL, driver.sent);
    assertEquals(Set.copyOf(ALL), driver.installed);
    assertTrue(session.warnings().isEmpty());
  }

  @Test
  public void failedRepairCannotTakeDownOtherChannels() {
    session.start(ALL);
    driver.installed.remove("fused");
    driver.unsupported.add("fused");
    session.push();
    session.push();
    assertEquals(Set.of("gps", "network"), driver.record);
    assertTrue(session.warnings().contains("fused"));
  }

  @Test
  public void noOutputFailsInsteadOfClaimingToBeRunning() {
    driver.unsupported.addAll(ALL);
    assertThrows(IllegalStateException.class, () -> session.start(ALL));
    assertFalse(session.needsCleanup());
    assertTrue(driver.sent.isEmpty());
  }

  @Test
  public void deniedStartDoesNotTouchAnyProvider() {
    driver.allowed = false;
    assertThrows(SecurityException.class, () -> session.start(ALL));
    assertTrue(driver.installed.isEmpty());
    assertTrue(driver.record.isEmpty());
    assertTrue(driver.sent.isEmpty());
  }

  @Test
  public void revocationDuringRemovalMustKeepTheRecoveryRecord() {
    session.start(ALL);
    driver.revokeOnRemove = true;
    session.cleanup();
    assertEquals(Set.copyOf(ALL), driver.installed);
    assertEquals(driver.installed, driver.record);
    assertTrue(session.needsCleanup());

    driver.revokeOnRemove = false;
    driver.allowed = true;
    var restarted = new MockProviders(driver, driver.record);
    restarted.cleanup();
    assertFalse(restarted.needsCleanup());
    assertTrue(driver.installed.isEmpty());
    assertTrue(driver.record.isEmpty());
  }

  @Test
  public void revokedAccessKeepsOwnershipAcrossServiceRestart() {
    session.start(ALL);
    driver.allowed = false;
    assertThrows(SecurityException.class, session::push);
    session.cleanup();
    assertEquals(Set.copyOf(ALL), driver.record);
    MockProviders restarted = new MockProviders(driver, driver.record);
    assertThrows(IllegalStateException.class, () -> restarted.start(ALL));
    driver.allowed = true;
    restarted.cleanup();
    assertTrue(driver.record.isEmpty());
    assertTrue(driver.installed.isEmpty());
  }

  @Test
  public void cleanupContinuesEvenWhenPersistentStorageFails() {
    session.start(ALL);
    driver.failStorage = true;
    session.cleanup();
    assertTrue(driver.installed.isEmpty());
    assertTrue(session.needsCleanup());
    assertTrue(session.warnings().contains("记录"));
    driver.failStorage = false;
    session.cleanup();
    assertFalse(session.needsCleanup());
    assertTrue(driver.record.isEmpty());
  }

  @Test
  public void noFixIsPublishedWithoutRecoveryInformation() {
    driver.failStorage = true;
    assertThrows(IllegalStateException.class, () -> session.start(ALL));
    assertTrue(driver.installed.isEmpty());
    assertTrue(driver.sent.isEmpty());
    session.cleanup();
    assertTrue(driver.installed.isEmpty());
  }

  @Test
  public void failedCleanupRequiresExplicitRetry() {
    driver.failEnable.add("network");
    driver.failRemove.add("network");
    assertThrows(IllegalStateException.class, () -> session.start(ALL));
    session.cleanup();
    assertEquals(Set.of("network"), driver.record);
    driver.failRemove.clear();
    session.cleanup();
    assertFalse(session.needsCleanup());
    assertTrue(driver.record.isEmpty());
  }
}
