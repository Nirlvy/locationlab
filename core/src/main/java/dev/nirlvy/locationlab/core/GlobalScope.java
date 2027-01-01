package dev.nirlvy.locationlab.core;

import java.util.Set;

/** Scope decisions shared by IPC and system delivery. Android UIDs include a user prefix. */
public final class GlobalScope {
  private GlobalScope() {}

  private static final Set<String> ISOLATION_PACKAGES =
      Set.of("com.autonavi.minimap", "com.alibaba.android.rimet");

  /** Clearing radio inputs is limited to explicitly verified apps, not arbitrary embedded SDKs. */
  public static boolean isolateSources(boolean active, boolean requested, String callerPackage) {
    return active
        && requested
        && callerPackage != null
        && ISOLATION_PACKAGES.contains(callerPackage);
  }

  public static boolean application(int uid, int ownerUid, String pkg, String controller) {
    int appId = uid % 100000;
    return uid >= 0
        && ownerUid >= 0
        && uid != ownerUid
        && uid / 100000 == ownerUid / 100000
        && appId >= 10000
        && appId <= 19999
        && pkg != null
        && !pkg.isBlank()
        && !controller.equals(pkg);
  }

  public static boolean replace(
      int uid,
      int ownerUid,
      String pkg,
      String controller,
      boolean bypass,
      boolean emergency,
      Set<Integer> providerUids) {
    // Some OEM network providers run under ordinary app UIDs and consume GPS themselves.
    return !bypass
        && !emergency
        && !providerUids.contains(uid)
        && application(uid, ownerUid, pkg, controller);
  }
}
