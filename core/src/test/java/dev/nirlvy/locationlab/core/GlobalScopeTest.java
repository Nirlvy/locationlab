package dev.nirlvy.locationlab.core;

import static org.junit.Assert.*;

import java.util.Set;
import org.junit.Test;

public class GlobalScopeTest {
  private static final String OWNER = "dev.nirlvy.locationlab";

  @Test
  public void embeddedMapSdksKeepRadioSourcesEvenWhenGlobalIsolationIsRequested() {
    assertFalse(GlobalScope.isolateSources(true, true, "com.example.embeddedmaps"));
    assertFalse(GlobalScope.isolateSources(true, true, "com.autonavi.minimap.other"));
    assertFalse(GlobalScope.isolateSources(true, true, "com.alibaba.android.rimet.other"));
    assertFalse(GlobalScope.isolateSources(true, true, null));
    assertTrue(GlobalScope.isolateSources(true, true, "com.autonavi.minimap"));
    assertTrue(GlobalScope.isolateSources(true, true, "com.alibaba.android.rimet"));
  }

  @Test
  public void sourceIsolationNeedsBothAnActiveSessionAndExplicitSetting() {
    assertFalse(GlobalScope.isolateSources(false, true, "com.autonavi.minimap"));
    assertFalse(GlobalScope.isolateSources(true, false, "com.autonavi.minimap"));
    assertFalse(GlobalScope.isolateSources(false, true, "com.alibaba.android.rimet"));
    assertFalse(GlobalScope.isolateSources(true, false, "com.alibaba.android.rimet"));
  }

  @Test
  public void multipleAppsAreIncludedWithoutPackageConfiguration() {
    assertTrue(GlobalScope.replace(10123, 10456, "one.app", OWNER, false, false, Set.of()));
    assertTrue(GlobalScope.replace(10789, 10456, "another.app", OWNER, false, false, Set.of()));
  }

  @Test
  public void controllerSystemAndIsolatedProcessesAreExcluded() {
    assertFalse(GlobalScope.application(10456, 10456, OWNER, OWNER));
    assertFalse(GlobalScope.application(10456, 10456, "same.uid", OWNER));
    assertFalse(GlobalScope.application(10123, -1, "one.app", OWNER));
    assertFalse(GlobalScope.application(1000, 10456, "android", OWNER));
    assertFalse(GlobalScope.application(99001, 10456, "one.app", OWNER));
    assertFalse(GlobalScope.application(20123, 10456, "one.app", OWNER));
    assertFalse(GlobalScope.application(10123, 10456, null, OWNER));
  }

  @Test
  public void aProviderRunningUnderAnOrdinaryUidCannotReceiveItsOwnTestInput() {
    Set<Integer> providers = Set.of(1000, 10422);
    assertFalse(
        GlobalScope.replace(10422, 10456, "vendor.location", OWNER, false, false, providers));
    assertFalse(GlobalScope.replace(10422, 10456, "vendor.shared", OWNER, false, false, providers));
    assertTrue(GlobalScope.replace(10423, 10456, "regular.app", OWNER, false, false, providers));
  }

  @Test
  public void otherUsersAndEmergencyBypassDoNotReceiveReplacement() {
    assertFalse(GlobalScope.replace(110123, 10456, "one.app", OWNER, false, false, Set.of()));
    assertTrue(GlobalScope.replace(110123, 110456, "one.app", OWNER, false, false, Set.of()));
    assertFalse(GlobalScope.replace(10123, 10456, "one.app", OWNER, true, false, Set.of()));
    assertFalse(GlobalScope.replace(10123, 10456, "one.app", OWNER, false, true, Set.of()));
  }
}
