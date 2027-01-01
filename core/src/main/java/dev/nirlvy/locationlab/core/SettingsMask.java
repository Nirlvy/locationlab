package dev.nirlvy.locationlab.core;

import java.util.Set;

/** Policy for masking mock and developer settings from external readers inside system_server. */
public final class SettingsMask {
  private static final Set<String> MASKED_KEYS =
      Set.of("mock_location", "development_settings_enabled", "adb_enabled");

  private SettingsMask() {}

  public static boolean isMaskedKey(String name) {
    return name != null && MASKED_KEYS.contains(name);
  }

  public static boolean isMaskedMethod(String method) {
    return "GET_secure".equals(method) || "GET_global".equals(method);
  }

  public static boolean isMaskedTable(String table) {
    return "secure".equals(table) || "global".equals(table);
  }

  /**
   * Mask only ordinary same-user application callers. System, shell, root, other privileged
   * non-app UIDs, other Android users, and the controller itself remain unaffected.
   */
  public static boolean shouldMaskCaller(int callingUid, int ownerUid) {
    if (callingUid < 0 || ownerUid < 0) return false;
    if (callingUid == ownerUid) return false;
    if (callingUid / 100000 != ownerUid / 100000) return false;
    int appId = callingUid % 100000;
    return appId >= 10000 && appId <= 19999;
  }
}
