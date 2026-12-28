package dev.nirlvy.locationlab.core;

import static org.junit.Assert.*;

import org.junit.Test;

public class RootUpdatesTest {
  private static final long MS = 1_000_000L;

  @Test
  public void cachedAndRepeatedFixesAreNotNewData() {
    RootUpdates updates = new RootUpdates();
    updates.beginNanos(2000 * MS);
    updates.expect("gps", "");
    updates.expect("network", "设备不支持");
    updates.receivedNanos("gps", 1500 * MS, 2050 * MS);
    updates.receivedNanos("gps", 2100 * MS, 2000 * MS);
    updates.receivedNanos("gps", 2050 * MS, 6000 * MS);
    assertTrue(updates.report(6000).contains("gps · 尚无新数据"));
    updates.receivedNanos("gps", 6100 * MS, 6101 * MS);
    updates.receivedNanos("gps", 6100 * MS, 6200 * MS);
    updates.receivedNanos("gps", 6050 * MS, 6220 * MS);
    assertTrue(updates.report(6300).contains("gps · 1 次"));
    assertTrue(updates.summary(10100).contains("4 秒没有新数据"));
    updates.stop();
    updates.receivedNanos("gps", 11000 * MS, 11010 * MS);
    assertTrue(updates.report(11100).contains("gps · 1 次"));
  }

  @Test
  public void changingPointRetainsSubscriptionsButRequiresNewSamples() {
    RootUpdates updates = new RootUpdates();
    assertFalse(updates.subscribed());
    updates.beginNanos(1000 * MS);
    updates.expect("gps", "");
    updates.expect("network", "设备不支持");
    updates.receivedNanos("gps", 1001 * MS, 1002 * MS);
    updates.receivedNanos("gps", 1200 * MS, 1200 * MS);
    updates.pointChangedNanos(1200 * MS);
    updates.receivedNanos("gps", 1199 * MS, 1201 * MS);
    updates.receivedNanos("gps", 1200 * MS, 1201 * MS);
    assertTrue(updates.subscribed());
    assertTrue(updates.summary(1201).contains("等待新数据"));
    assertTrue(updates.report(1201).contains("gps · 尚无新数据"));
    assertTrue(updates.report(1201).contains("network · 设备不支持"));
    updates.receivedNanos("gps", 1202 * MS, 1203 * MS);
    assertTrue(updates.report(1203).contains("gps · 1 次"));
    updates.stop();
    updates.pointChangedNanos(1300 * MS);
    assertFalse(updates.subscribed());
  }

  @Test
  public void queuedAndNewFixesInOneMillisecondStayOnTheirOwnSideOfTheSwitch() {
    RootUpdates updates = new RootUpdates();
    updates.beginNanos(1000 * MS);
    updates.expect("gps", "");
    long change = 1200 * MS + 500_000;
    updates.pointChangedNanos(change);
    // These samples were never observed before the switch. Deduplication alone cannot help.
    updates.receivedNanos("gps", change - 1, change + 10);
    updates.receivedNanos("gps", change, change + 10);
    assertTrue(updates.report(1200).contains("gps · 尚无新数据"));
    updates.receivedNanos("gps", change + 1, change + 10);
    updates.receivedNanos("gps", change + 1, change + 20);
    assertTrue(updates.report(1200).contains("gps · 1 次"));
    updates.pointChangedNanos(change + 30);
    updates.receivedNanos("gps", change + 20, change + 40);
    assertTrue(updates.summary(1200).contains("等待新数据"));
    updates.receivedNanos("gps", change + 40, change + 41);
    assertTrue(updates.summary(1200).contains("已收到系统新数据"));
  }

  @Test
  public void ageAndFutureChecksPreserveNanosecondPrecision() {
    RootUpdates updates = new RootUpdates();
    updates.beginNanos(1000 * MS);
    updates.expect("gps", "");
    long now = 5000 * MS;
    updates.receivedNanos("gps", now + 1, now);
    updates.receivedNanos("gps", now - 3500 * MS - 1, now);
    assertTrue(updates.report(5000).contains("gps · 尚无新数据"));
    updates.receivedNanos("gps", now - 3500 * MS, now);
    assertTrue(updates.report(5000).contains("gps · 1 次 · 最近 3.5 秒前"));
  }

  @Test
  public void rootChecksIncomingFixesButMockChecksStillRequireThePlatformFlag() {
    assertEquals(DeliveryCheck.Result.MATCH, DeliveryCheck.compareFix(5010, 5000, 5001, 0.5));
    assertEquals(DeliveryCheck.Result.DEVIATION, DeliveryCheck.compareFix(5010, 5000, 5001, 1.5));
    assertEquals(DeliveryCheck.Result.STALE, DeliveryCheck.compareFix(5010, 5000, 4999, 0));
    assertEquals(DeliveryCheck.Result.UNMARKED, DeliveryCheck.classify(5010, 5000, 5001, false, 0));
  }
}
