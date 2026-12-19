package dev.nirlvy.locationlab.core;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Timed readback of Android's last delivered locations. No location history is retained. */
public final class DeliveryCheck {
  public enum Phase {
    HOME("首页"),
    OTHER("其他界面"),
    SCREEN_OFF("熄屏");
    final String label;

    Phase(String label) {
      this.label = label;
    }
  }

  public enum Result {
    MATCH,
    DEVIATION,
    UNMARKED,
    STALE,
    MISSING
  }

  static final class Counts {
    int matches, deviations, unmarked, stale, missing;

    void add(Result r) {
      switch (r) {
        case MATCH -> matches++;
        case DEVIATION -> deviations++;
        case UNMARKED -> unmarked++;
        case STALE -> stale++;
        case MISSING -> missing++;
      }
    }

    int total() {
      return matches + deviations + unmarked + stale + missing;
    }

    String issues() {
      return (deviations == 0 ? "" : " · 偏离 " + deviations)
          + (unmarked == 0 ? "" : " · 无模拟标记 " + unmarked)
          + (stale == 0 ? "" : " · 过期 " + stale)
          + (missing == 0 ? "" : " · 无数据 " + missing);
    }
  }

  private final long started, deadline;
  private long lastSample, longestGap;
  private long screenOffSince = -1, screenOffTotal, longestScreenOff;
  private int screenOffPeriods;
  private final Map<Phase, Counts> phases = new EnumMap<>(Phase.class);
  private final Map<String, Counts> sources = new LinkedHashMap<>();

  public DeliveryCheck(long now, int seconds) {
    if (seconds != 60 && seconds != 180) throw new IllegalArgumentException("无效测试时长");
    started = lastSample = now;
    deadline = now + seconds * 1000L;
  }

  public long deadline() {
    return deadline;
  }

  public boolean expired(long now) {
    return now >= deadline;
  }

  public long remainingSeconds(long now) {
    return Math.max(0, deadline - now + 999) / 1000;
  }

  // Power events and periodic ticks can both observe the same transition. Count it only once.
  public void observeScreen(long now, boolean interactive) {
    if (!interactive && screenOffSince < 0 && now >= started && now < deadline) {
      screenOffSince = now;
      screenOffPeriods++;
    } else if (interactive && screenOffSince >= 0) {
      long duration = currentScreenOff(now);
      screenOffTotal += duration;
      longestScreenOff = Math.max(longestScreenOff, duration);
      screenOffSince = -1;
    }
  }

  private long currentScreenOff(long now) {
    return screenOffSince < 0 ? 0 : Math.max(0, Math.min(now, deadline) - screenOffSince);
  }

  public boolean sampleDue(long now) {
    if (expired(now) || now - lastSample < 1000) return false;
    longestGap = Math.max(longestGap, now - lastSample);
    lastSample = now;
    return true;
  }

  public static Result classify(
      long now, long applied, long recorded, boolean mock, double metres) {
    Result result = compareFix(now, applied, recorded, metres);
    if (!mock && (result == Result.MATCH || result == Result.DEVIATION)) return Result.UNMARKED;
    return result;
  }

  /** Root trials compare a recipient's fresh coordinates independently of Android's mock flag. */
  public static Result compareFix(long now, long applied, long recorded, double metres) {
    if (recorded <= 0 || !Double.isFinite(metres) || metres < 0) return Result.MISSING;
    if (recorded < applied || recorded > now || now - recorded > 3500) return Result.STALE;
    return metres <= 1.0 ? Result.MATCH : Result.DEVIATION;
  }

  public void record(Phase phase, String provider, Result result) {
    phases.computeIfAbsent(phase, k -> new Counts()).add(result);
    sources.computeIfAbsent(provider, k -> new Counts()).add(result);
  }

  public String timing(long now) {
    StringBuilder text =
        new StringBuilder(String.format(Locale.ROOT, "已测 %.1f 秒", (now - started) / 1000.0));
    if (screenOffPeriods != 0) {
      long current = currentScreenOff(now);
      text.append(
          String.format(
              Locale.ROOT,
              "\n熄屏 %d 段 · 合计 %.1f 秒 · 最长 %.1f 秒",
              screenOffPeriods,
              (screenOffTotal + current) / 1000.0,
              Math.max(longestScreenOff, current) / 1000.0));
    }
    return text.toString();
  }

  public String report(long now) {
    StringBuilder text = new StringBuilder(timing(now));
    text.append(
        String.format(
            Locale.ROOT, " · 最长回读间隔 %.1f 秒", Math.max(longestGap, now - lastSample) / 1000.0));
    if (phases.isEmpty()) return text.append("\n暂无有效采样周期").toString();
    text.append("\n一致次数 / 回读次数");
    phases.forEach((phase, count) -> append(text, phase.label, count));
    sources.forEach((name, count) -> append(text, name, count));
    return text.toString();
  }

  private static void append(StringBuilder out, String label, Counts count) {
    out.append("\n")
        .append(label)
        .append("  ")
        .append(count.matches)
        .append("/")
        .append(count.total())
        .append(count.issues());
  }
}
