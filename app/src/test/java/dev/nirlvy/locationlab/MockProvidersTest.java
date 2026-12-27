package dev.nirlvy.locationlab;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class MockProvidersTest {
  private static final List<String> ALL = List.of("gps", "network", "fused");
  private final Fake driver = new Fake();
  private final MockProviders session = new MockProviders(driver, Set.of());

  static final class Fake implements MockProviders.Driver {
    boolean allowed = true, failStorage, revokeOnRemove;
    boolean revokeOnAdd, absentAfterRevocation;
    List<String> attempts = new ArrayList<>();
    Set<String> busy = new HashSet<>(), offline = new HashSet<>();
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
      attempts.add(name);
      if (unsupported.contains(name)) throw new UnsupportedOperationException();
      if (busy.contains(name)) throw new IllegalStateException();
      installed.add(name);
      if (revokeOnAdd) allowed = false;
    }

    public void publish(String name) {
      if (!installed.contains(name)) throw new IllegalArgumentException();
      assertTrue(record.contains(name));
      if (offline.contains(name)) throw new IllegalStateException();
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
        if (absentAfterRevocation) throw new IllegalArgumentException();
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
  public void temporaryStartupFailureNeedsUserActionAndRecoversOnlyTheMissingChannel() {
    driver.busy.add("fused");
    session.start(ALL);
    assertEquals(Set.copyOf(ALL), session.requested());
    assertTrue(session.canRetry());
    driver.busy.clear();
    for (int i = 0; i < 12; i++) session.push(true);
    assertEquals(ALL, driver.attempts);
    assertEquals(Set.of("gps", "network"), driver.record);

    driver.sent.clear();
    driver.attempts.clear();
    session.push(false, true);
    assertEquals(List.of("fused"), driver.attempts);
    assertEquals(3, driver.sent.size());
    assertEquals(Set.copyOf(ALL), Set.copyOf(driver.sent));
    assertEquals(Set.copyOf(ALL), driver.record);
    assertTrue(session.warnings().isEmpty());
    assertFalse(session.canRetry());
    session.push(false, true);
    assertEquals(List.of("fused"), driver.attempts);
    session.cleanup();
    assertTrue(driver.installed.isEmpty());
    assertTrue(driver.record.isEmpty());
  }

  @Test
  public void runtimeFailureGetsOnlyOneAttemptPerLaterConfirmation() {
    session.start(ALL);
    driver.offline.add("network");
    session.push(false, true);
    assertTrue(session.canRetry());
    assertEquals(ALL, driver.attempts);
    assertEquals(Set.of("gps", "fused"), driver.record);
    driver.attempts.clear();
    session.push(true, true);
    assertEquals(List.of("network"), driver.attempts);
    assertEquals(Set.of("gps", "fused"), driver.installed);
    assertEquals(driver.installed, driver.record);
    assertTrue(session.canRetry());
    driver.offline.clear();
    session.push(true);
    assertEquals(List.of("network"), driver.attempts);
    session.push(false, true);
    assertEquals(List.of("network", "network"), driver.attempts);
    assertEquals(Set.copyOf(ALL), driver.record);
    assertFalse(session.canRetry());
  }

  @Test
  public void unsupportedOrDeniedChannelsAreNotRetriedEvenAfterATemporaryFailure() {
    driver.busy.add("fused");
    driver.failEnable.add("network");
    session.start(ALL);
    driver.attempts.clear();
    driver.unsupported.add("fused");
    session.push(false, true);
    assertFalse(session.canRetry());
    driver.unsupported.clear();
    driver.busy.clear();
    driver.failEnable.clear();
    session.push(true, true);
    assertEquals(List.of("fused"), driver.attempts);
    assertEquals(Set.of("gps"), driver.record);
    assertTrue(session.warnings().contains("不支持"));
    assertTrue(session.warnings().contains("SecurityException"));
  }

  @Test
  public void revocationBeforeOrDuringRetryDoesNotLoseNewlyOwnedProvider() {
    driver.busy.add("fused");
    session.start(ALL);
    driver.busy.clear();
    driver.allowed = false;
    driver.sent.clear();
    assertThrows(SecurityException.class, () -> session.push(false, true));
    assertEquals(ALL, driver.attempts);
    driver.allowed = true;
    driver.revokeOnAdd = true;
    assertThrows(SecurityException.class, () -> session.push(false, true));
    assertTrue(driver.sent.isEmpty());
    session.cleanup();
    assertEquals(Set.copyOf(ALL), driver.record);
    assertEquals(driver.record, driver.installed);
    assertFalse(session.canRetry());
    driver.allowed = true;
    var restarted = new MockProviders(driver, driver.record);
    assertThrows(IllegalStateException.class, () -> restarted.push(false, true));
    restarted.cleanup();
    assertTrue(driver.installed.isEmpty());
    assertTrue(driver.record.isEmpty());
  }

  @Test
  public void failedRollbackOfRetryRequiresCleanupBeforeAnyNewStart() {
    driver.busy.add("fused");
    session.start(ALL);
    driver.busy.clear();
    driver.offline.add("fused");
    driver.failRemove.add("fused");
    assertThrows(IllegalStateException.class, () -> session.push(false, true));
    assertFalse(session.canRetry());
    assertEquals(Set.copyOf(ALL), driver.record);
    assertThrows(IllegalStateException.class, () -> session.push(false, true));
    session.cleanup();
    assertEquals(Set.of("fused"), driver.record);
    assertThrows(IllegalStateException.class, () -> session.start(ALL));
    driver.failRemove.clear();
    session.cleanup();
    assertTrue(driver.installed.isEmpty());
    assertTrue(driver.record.isEmpty());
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
  public void missingProviderErrorDuringRevocationStillRequiresCleanup() {
    session.start(ALL);
    driver.revokeOnRemove = driver.absentAfterRevocation = true;
    session.cleanup();
    assertEquals(Set.copyOf(ALL), driver.record);
    assertTrue(session.needsCleanup());
    driver.revokeOnRemove = false;
    driver.allowed = true;
    session.cleanup();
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
