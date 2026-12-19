package dev.nirlvy.locationlab.core;

import static dev.nirlvy.locationlab.core.DeliveryCheck.Result.*;
import static org.junit.Assert.*;

import org.junit.Test;

public class CallbackCheckTest {
  @Test
  public void onlyFollowTheSameActiveTargetWithinTheOriginalTimeLimit() {
    CallbackCheck c = new CallbackCheck(3000, 1000, 61000);
    assertTrue(c.follows(4500, true, 1000, 1000, 61000));
    assertFalse(c.follows(4501, true, 1000, 1000, 61000));
    assertTrue(c.follows(21000, true, 20700, 1000, 61000));
    assertFalse(c.follows(4500, false, 4500, 1000, 61000));
    assertFalse(c.follows(4500, true, 4500, 2000, 61000));
    assertFalse(c.follows(4500, true, 4500, 1000, 181000));
    assertFalse(c.follows(61000, true, 61000, 1000, 61000));
    assertThrows(IllegalArgumentException.class, () -> new CallbackCheck(3000, 3001, 61000));
    assertThrows(IllegalArgumentException.class, () -> new CallbackCheck(3000, 1000, 183001));
  }

  @Test
  public void deferredCallbacksNeedANewConfirmationOfTheSameSession() {
    CallbackCheck c = new CallbackCheck(1000, 1000, 61000);
    c.expect("gps");
    c.record("gps", 6000, true, DEVIATION);
    c.record("gps", 6300, true, STALE);
    assertTrue(c.report(6400).contains("待核对 2"));
    assertTrue(c.report(6400).contains("gps  0/0"));
    assertTrue(c.confirm(6500, true, 6400, 1000, 61000));
    assertTrue(c.confirm(6600, true, 6550, 1000, 61000));
    String summary = c.report(6900);
    assertTrue(summary.contains("gps  0/2 · 熄屏 0/2 · 最长 5.0 秒 · 偏离 1 · 过期 1"));
    assertTrue(summary.contains("补核 2"));
    c.record("gps", 10900, true, UNMARKED);
    assertFalse(c.confirm(11000, true, 10900, 9000, 61000));
    assertTrue(c.report(11000).contains("gps  0/2"));
    assertTrue(c.report(11000).contains("待核对 1"));
  }

  @Test
  public void includeSilenceAtBothEndsAndKeepTransientFailuresAfterRecovery() {
    CallbackCheck c = new CallbackCheck(1000, 1000, 61000);
    c.expect("gps");
    c.expect("fused");
    c.record("gps", 4000, false, MATCH);
    assertTrue(c.confirm(4200, true, 4100, 1000, 61000));
    c.record("gps", 5000, true, DEVIATION);
    c.record("gps", 6100, true, UNMARKED);
    c.record("gps", 7100, true, MATCH);
    c.record("gps", 7200, false, MATCH);
    c.record("gps", 61000, false, MATCH);
    String report = c.report(8000);
    assertTrue(report.contains("gps  3/5 · 熄屏 1/3 · 最长 3.0 秒 · 偏离 1 · 无模拟标记 1"));
    assertTrue(report.contains("fused  0/0 · 熄屏 0/0 · 最长 7.0 秒"));
    assertTrue(c.report(12000).contains("最长 4.8 秒"));
    assertTrue(c.report(70000).contains("最长 53.8 秒"));
  }
}
