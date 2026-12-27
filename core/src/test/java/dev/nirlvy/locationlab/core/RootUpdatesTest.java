package dev.nirlvy.locationlab.core;

import static org.junit.Assert.*;

import org.junit.Test;

public class RootUpdatesTest {
  @Test
  public void cachedAndRepeatedFixesAreNotNewData() {
    RootUpdates updates = new RootUpdates();
    updates.begin(2000);
    updates.expect("gps", "");
    updates.expect("network", "设备不支持");
    updates.received("gps", 1500, 2050);
    updates.received("gps", 2100, 2000);
    updates.received("gps", 2050, 6000);
    assertTrue(updates.report(6000).contains("gps · 尚无新数据"));
    updates.received("gps", 6100, 6101);
    updates.received("gps", 6100, 6200);
    updates.received("gps", 6050, 6220);
    assertTrue(updates.report(6300).contains("gps · 1 次"));
    assertTrue(updates.summary(10100).contains("4 秒没有新数据"));
    updates.stop();
    updates.received("gps", 11000, 11010);
    assertTrue(updates.report(11100).contains("gps · 1 次"));
  }

  @Test
  public void changingPointRetainsSubscriptionsButRequiresNewSamples() {
    RootUpdates updates = new RootUpdates();
    assertFalse(updates.subscribed());
    updates.begin(1000);
    updates.expect("gps", "");
    updates.expect("network", "设备不支持");
    updates.received("gps", 1001, 1002);
    updates.received("gps", 1200, 1200);
    updates.pointChanged(1200);
    updates.received("gps", 1199, 1201);
    updates.received("gps", 1200, 1201);
    assertTrue(updates.subscribed());
    assertTrue(updates.summary(1201).contains("等待新数据"));
    assertTrue(updates.report(1201).contains("gps · 尚无新数据"));
    assertTrue(updates.report(1201).contains("network · 设备不支持"));
    updates.received("gps", 1202, 1203);
    assertTrue(updates.report(1203).contains("gps · 1 次"));
    updates.stop();
    updates.pointChanged(1300);
    assertFalse(updates.subscribed());
  }

  @Test
  public void rootChecksIncomingFixesButMockChecksStillRequireThePlatformFlag() {
    assertEquals(DeliveryCheck.Result.MATCH, DeliveryCheck.compareFix(5010, 5000, 5001, 0.5));
    assertEquals(DeliveryCheck.Result.DEVIATION, DeliveryCheck.compareFix(5010, 5000, 5001, 1.5));
    assertEquals(DeliveryCheck.Result.STALE, DeliveryCheck.compareFix(5010, 5000, 4999, 0));
    assertEquals(DeliveryCheck.Result.UNMARKED, DeliveryCheck.classify(5010, 5000, 5001, false, 0));
  }
}
