package dev.nirlvy.locationlab.core;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Timestamps of distinct source fixes, separate from module and recipient reports. */
public final class RootUpdates {
  private static final class Source {
    long last;
    int count;
    String failure = "";
  }

  private final Map<String, Source> sources = new LinkedHashMap<>();
  private long since;
  private boolean subscribed;

  public void begin(long now) {
    since = now;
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
  public void pointChanged(long now) {
    if (!subscribed) return;
    since = now;
    // Retain the timestamp only to reject a duplicate received in the same millisecond.
    for (Source source : sources.values()) source.count = 0;
  }

  public void stop() {
    subscribed = false;
  }

  public void received(String name, long recorded, long now) {
    Source s = sources.get(name);
    if (!subscribed
        || s == null
        || !s.failure.isEmpty()
        || recorded < since
        || recorded <= s.last
        || !Lease.alive(true, recorded, now, DeliveryCheck.MAX_AGE_MILLIS)) return;
    s.last = recorded;
    s.count++;
  }

  public String summary(long now) {
    if (!subscribed) return "等待模块连接，尚未请求定位";
    long last = 0;
    boolean available = false;
    for (Source s : sources.values()) {
      if (s.count > 0) last = Math.max(last, s.last);
      available |= s.failure.isEmpty();
    }
    if (!available) return "主动请求失败，查看通道详情";
    if (last == 0) return "正在请求定位 · 等待新数据";
    if (Lease.alive(true, last, now, DeliveryCheck.MAX_AGE_MILLIS)) return "已收到系统新数据";
    return "系统已 " + ((now - last) / 1000) + " 秒没有新数据";
  }

  public String report(long now) {
    StringBuilder out = new StringBuilder(summary(now));
    for (var entry : sources.entrySet()) {
      Source s = entry.getValue();
      out.append("\n").append(entry.getKey()).append(" · ");
      if (!s.failure.isEmpty()) out.append(s.failure);
      else if (s.count == 0) out.append("尚无新数据");
      else
        out.append(
            String.format(Locale.ROOT, "%d 次 · 最近 %.1f 秒前", s.count, (now - s.last) / 1000.0));
    }
    return out.toString();
  }
}
