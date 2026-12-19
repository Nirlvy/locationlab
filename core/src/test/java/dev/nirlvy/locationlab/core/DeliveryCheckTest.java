package dev.nirlvy.locationlab.core;

import static dev.nirlvy.locationlab.core.DeliveryCheck.Result.*;
import static org.junit.Assert.*;

import org.junit.Test;

public class DeliveryCheckTest {
  @Test
  public void onlyFreshMarkedPointsCanMatch() {
    assertEquals(MATCH, DeliveryCheck.classify(5000, 1000, 1500, true, 1));
    assertEquals(DEVIATION, DeliveryCheck.classify(5000, 1000, 4999, true, 1.1));
    assertEquals(UNMARKED, DeliveryCheck.classify(5000, 1000, 4999, false, 0));
    assertEquals(UNMARKED, DeliveryCheck.classify(5000, 1000, 4999, false, 500));
    assertEquals(STALE, DeliveryCheck.classify(5000, 1000, 1499, true, 0));
    assertEquals(STALE, DeliveryCheck.classify(5000, 4600, 4500, true, 0));
    assertEquals(STALE, DeliveryCheck.classify(5000, 4600, 5001, true, 0));
    assertEquals(MISSING, DeliveryCheck.classify(5000, 4600, 0, false, 0));
    assertEquals(MISSING, DeliveryCheck.classify(5000, 4600, 4900, true, Double.NaN));
  }

  @Test
  public void elapsedDeadlineSurvivesPausesAndNoBackfill() {
    DeliveryCheck c = new DeliveryCheck(10000, 60);
    assertFalse(c.sampleDue(10999));
    assertTrue(c.sampleDue(11000));
    assertTrue(c.sampleDue(23000));
    assertFalse(c.sampleDue(23001));
    assertTrue(c.report(23001).contains("12.0 秒"));
    assertEquals(1, c.remainingSeconds(69999));
    assertEquals(0, c.remainingSeconds(70001));
    assertTrue(c.expired(70000));
    assertFalse(c.sampleDue(70000));
    assertTrue(c.report(76000).contains("53.0 秒"));
    assertThrows(IllegalArgumentException.class, () -> new DeliveryCheck(0, 0));
  }

  @Test
  public void interruptedSleepIsCountedOncePerIntervalNotOncePerProvider() {
    DeliveryCheck c = new DeliveryCheck(1000, 60);
    c.observeScreen(1000, true);
    c.observeScreen(2500, false);
    c.observeScreen(3000, false);
    for (String provider : new String[] {"gps", "network", "fused"})
      c.record(DeliveryCheck.Phase.SCREEN_OFF, provider, MATCH);
    assertTrue(c.report(4000).contains("熄屏 1 段 · 合计 1.5 秒 · 最长 1.5 秒"));
    c.observeScreen(4500, true);
    c.observeScreen(4800, true);
    c.observeScreen(6000, false);
    assertTrue(c.report(11000).contains("熄屏 2 段 · 合计 7.0 秒 · 最长 5.0 秒"));
    c.observeScreen(11500, true);
    String report = c.report(30000);
    assertTrue(report.contains("熄屏 2 段 · 合计 7.5 秒 · 最长 5.5 秒"));
    assertTrue(report.contains("熄屏  3/3"));
  }

  @Test
  public void sleepBeforeFirstSampleDoesNotInventReadingsOrExtendPastTheTest() {
    DeliveryCheck c = new DeliveryCheck(0, 60);
    c.observeScreen(0, false);
    c.observeScreen(300, true);
    assertTrue(c.report(500).contains("熄屏 1 段 · 合计 0.3 秒 · 最长 0.3 秒"));
    assertTrue(c.report(500).contains("暂无有效采样周期"));
    c.observeScreen(58500, false);
    assertTrue(c.report(69000).contains("熄屏 2 段 · 合计 1.8 秒 · 最长 1.5 秒"));
    c.observeScreen(70000, true);
    c.observeScreen(71000, false);
    assertTrue(c.report(72000).contains("熄屏 2 段 · 合计 1.8 秒 · 最长 1.5 秒"));
  }

  @Test
  public void breakdownSeparatesInterruptedAndUnmarkedReadings() {
    DeliveryCheck c = new DeliveryCheck(0, 180);
    assertFalse(c.report(10).contains("熄屏"));
    c.record(DeliveryCheck.Phase.HOME, "gps", MATCH);
    c.record(DeliveryCheck.Phase.OTHER, "network", DEVIATION);
    c.record(DeliveryCheck.Phase.SCREEN_OFF, "gps", UNMARKED);
    c.record(DeliveryCheck.Phase.SCREEN_OFF, "network", MISSING);
    c.record(DeliveryCheck.Phase.SCREEN_OFF, "fused", STALE);
    String report = c.report(5000);
    assertTrue(report.contains("首页  1/1"));
    assertTrue(report.contains("熄屏  0/3 · 无模拟标记 1 · 过期 1 · 无数据 1"));
    assertTrue(report.contains("gps  1/2 · 无模拟标记 1"));
    assertTrue(report.contains("network  0/2 · 偏离 1 · 无数据 1"));
    assertTrue(report.contains("fused  0/1 · 过期 1"));
  }
}
