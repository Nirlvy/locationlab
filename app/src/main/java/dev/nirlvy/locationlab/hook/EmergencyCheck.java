package dev.nirlvy.locationlab.hook;

import java.lang.reflect.Modifier;

/** Require the existing emergency exclusion before advertising any system location capability. */
final class EmergencyCheck {
  private EmergencyCheck() {}

  static boolean available(int api, ClassLoader loader, String manager) {
    if (api < 31) return false;
    try {
      // Inspect only the contract. Do not initialize a system class or call into a live service.
      var type = Class.forName(manager, false, loader);
      var field = type.getDeclaredField("mEmergencyHelper");
      var method = field.getType().getMethod("isInEmergency", long.class);
      return !Modifier.isStatic(field.getModifiers())
          && !Modifier.isStatic(method.getModifiers())
          && method.getReturnType() == boolean.class;
    } catch (ReflectiveOperationException | LinkageError | SecurityException unavailable) {
      return false;
    }
  }
}
