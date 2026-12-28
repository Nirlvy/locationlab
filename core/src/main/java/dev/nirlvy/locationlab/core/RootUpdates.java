package dev.nirlvy.locationlab.core;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Timestamps of distinct source fixes, separate from module and recipient reports. */
public final class RootUpdates {
  private static final long MAX_AGE_NANOS =
      TimeUnit.MILLISECONDS.toNanos(DeliveryCheck.MAX_AGE_MILLIS);

  private static final class Source {
    long lastNanos;
    int count;
    String failure = "";
  }

  private final Map<String, Source> sources = new LinkedHashMap<>();
  private long afterNanos;
  private boolean subscribed;

  public void beginNanos(long nowNanos) {
    // A new subscription can receive its first sample exactly at start.
    afterNanos = nowNanos - 1;
    subscribed = true;
    sources.clear();
  }

  public void expect(String name, String failure) {
    Source source = new Source();
    source.failure = failure;
    sources.put(name, source);
  }

  public boolean subscribed() {
    return subscribed;
  }

  /** A confirmed point change keeps subscriptions and their errors, not old sample counts. */
  public void pointChangedNanos(long nowNanos) {
    if (!subscribed) return;
    // Existing listeners can have queued samples. A timestamp identical to the switch
    // cannot prove a new sample, but a later sample within that same millisecond can.
    afterNanos = nowNanos;
    for (Source source : sources.values()) source.count = 0;
  }

  public void stop() {
    subscribed = false;
  }

  public void receivedNanos(String name, long recordedNanos, long nowNanos) {
    Source s = sources.get(name);
    if (!subscribed
        || s == null
        || !s.failure.isEmpty()
        || recordedNanos <= afterNanos
        || recordedNanos <= s.lastNanos
        || !Lease.alive(true, recordedNanos, nowNanos, MAX_AGE_NANOS)) return;
    s.lastNanos = recordedNanos;
    s.count++;
  }

  public String summary(long nowMillis) {
    if (!subscribed) return "等待模块连接，尚未请求定位";
    long last = 0;
    boolean available = false;
    for (Source s : sources.values()) {
      if (s.count > 0) last = Math.max(last, TimeUnit.NANOSECONDS.toMillis(s.lastNanos));
      available |= s.failure.isEmpty();
    }
    if (!available) return "主动请求失败，查看通道详情";
    if (last == 0) return "正在请求定位 · 等待新数据";
    if (Lease.alive(true, last, nowMillis, DeliveryCheck.MAX_AGE_MILLIS)) return "已收到系统新数据";
    return "系统已 " + ((nowMillis - last) / 1000) + " 秒没有新数据";
  }

  public String report(long nowMillis) {
    StringBuilder out = new StringBuilder(summary(nowMillis));
    for (var entry : sources.entrySet()) {
      Source s = entry.getValue();
      out.append("\n").append(entry.getKey()).append(" · ");
      if (!s.failure.isEmpty()) out.append(s.failure);
      else if (s.count == 0) out.append("尚无新数据");
      else
        out.append(
            String.format(
                Locale.ROOT,
                "%d 次 · 最近 %.1f 秒前",
                s.count,
                (nowMillis - TimeUnit.NANOSECONDS.toMillis(s.lastNanos)) / 1000.0));
    }
    return out.toString();
  }
}
