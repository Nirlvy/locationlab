package dev.nirlvy.locationlab.hook;

import static org.junit.Assert.*;

import org.junit.Test;

/** Synthetic contracts only. These tests do not load an Android service or module framework. */
public class EmergencyCheckTest {
  private static boolean initialized;

  private static class Manager {
    static {
      initialized = true;
    }

    private Guard mEmergencyHelper;
  }

  private interface Guard {
    boolean isInEmergency(long interval);
  }

  private interface WrongReturn {
    String isInEmergency(long interval);
  }

  private static class Mismatch {
    private WrongReturn mEmergencyHelper;
  }

  private static class Shared {
    private static Guard mEmergencyHelper;
  }

  private static boolean available(int api, Class<?> fixture) {
    return EmergencyCheck.available(api, fixture.getClassLoader(), fixture.getName());
  }

  @Test
  public void versionAloneNeverEstablishesSupport() {
    assertFalse(available(30, Manager.class));
    assertFalse(available(35, Object.class));
    assertFalse(available(35, Mismatch.class));
    assertFalse(available(35, Shared.class));
    assertTrue(available(31, Manager.class));
    assertFalse(initialized);
  }

  @Test
  public void missingOrInaccessibleContractStopsBeforeInitialization() {
    assertFalse(EmergencyCheck.available(35, getClass().getClassLoader(), "test.missing.Manager"));
    for (boolean denied : new boolean[] {true, false}) {
      var loader =
          new ClassLoader() {
            @Override
            public Class<?> loadClass(String name) {
              if (denied) throw new SecurityException();
              throw new NoClassDefFoundError();
            }
          };
      assertFalse(EmergencyCheck.available(35, loader, Manager.class.getName()));
    }
    assertFalse(initialized);
  }
}
