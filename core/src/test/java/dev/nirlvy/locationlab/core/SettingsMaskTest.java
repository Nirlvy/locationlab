package dev.nirlvy.locationlab.core;

import static org.junit.Assert.*;

import org.junit.Test;

public class SettingsMaskTest {
  @Test
  public void masksOnlySpecifiedMockAndDeveloperSettingKeys() {
    assertTrue(SettingsMask.isMaskedKey("mock_location"));
    assertTrue(SettingsMask.isMaskedKey("development_settings_enabled"));
    assertTrue(SettingsMask.isMaskedKey("adb_enabled"));
    assertFalse(SettingsMask.isMaskedKey("location_mode"));
    assertFalse(SettingsMask.isMaskedKey("android_id"));
    assertFalse(SettingsMask.isMaskedKey(""));
    assertFalse(SettingsMask.isMaskedKey(null));
  }

  @Test
  public void masksOnlySecureAndGlobalReads() {
    assertTrue(SettingsMask.isMaskedMethod("GET_secure"));
    assertTrue(SettingsMask.isMaskedMethod("GET_global"));
    assertFalse(SettingsMask.isMaskedMethod("GET_system"));
    assertFalse(SettingsMask.isMaskedMethod("PUT_secure"));
    assertFalse(SettingsMask.isMaskedMethod(null));

    assertTrue(SettingsMask.isMaskedTable("secure"));
    assertTrue(SettingsMask.isMaskedTable("global"));
    assertFalse(SettingsMask.isMaskedTable("system"));
    assertFalse(SettingsMask.isMaskedTable(null));
  }

  @Test
  public void exemptsSystemShellControllerOtherUsersAndIsolatedProcesses() {
    int owner = 10456;
    assertFalse(SettingsMask.shouldMaskCaller(0, owner)); // root
    assertFalse(SettingsMask.shouldMaskCaller(1000, owner)); // system
    assertFalse(SettingsMask.shouldMaskCaller(2000, owner)); // shell
    assertFalse(SettingsMask.shouldMaskCaller(1001, owner)); // phone
    assertFalse(SettingsMask.shouldMaskCaller(owner, owner)); // controller itself
    assertFalse(SettingsMask.shouldMaskCaller(10123, -1));
    assertFalse(SettingsMask.shouldMaskCaller(-1, owner));
    assertFalse(SettingsMask.shouldMaskCaller(110123, owner)); // another user
    assertFalse(SettingsMask.shouldMaskCaller(99001, owner)); // isolated process
    assertFalse(SettingsMask.shouldMaskCaller(20123, owner)); // shared/non-app range

    assertTrue(SettingsMask.shouldMaskCaller(10123, owner));
    assertTrue(SettingsMask.shouldMaskCaller(110123, 110456));
  }
}
