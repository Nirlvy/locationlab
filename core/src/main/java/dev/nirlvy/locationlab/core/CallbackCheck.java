package dev.nirlvy.locationlab.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Independent callback counts and elapsed-time gaps, without retaining a single coordinate. */
public final class CallbackCheck {
  private static final class Channel {
    final DeliveryCheck.Counts all = new DeliveryCheck.Counts(), dark = new DeliveryCheck.Counts();
    long last, longest;

    Channel(long started) {
      last = started;
    }
  }

  private record Pending(
      String name, long received, boolean screenOff, DeliveryCheck.Result result) {}

  private final ArrayList<Pending> pending = new ArrayList<>();
  private long verified;
  private int recoveries, replayed;
  private final Map<String, Channel> streams = new LinkedHashMap<>();
  private final long started, applied, deadline;

  public CallbackCheck(long now, long applied, long deadline) {
    if (applied <= 0 || applied > now || deadline <= now || deadline - now > 180_000)
      throw new IllegalArgumentException("请先在定点开启限时测试");
    this.started = verified = now;
    this.applied = applied;
    this.deadline = deadline;
  }

  public boolean follows(
      long now, boolean active, long beat, long currentApplied, long currentDeadline) {
    return now < deadline
        && applied == currentApplied
        && deadline == currentDeadline
        && Lease.alive(active, beat, now, 3500);
  }

  public boolean confirm(
      long now, boolean active, long beat, long currentApplied, long currentDeadline) {
    if (!follows(now, active, beat, currentApplied, currentDeadline)) return false;
    if (now - verified > 3500) recoveries++;
    verified = now;
    for (Pending sample : pending)
      count(sample.name, sample.received, sample.screenOff, sample.result);
    replayed += pending.size();
    pending.clear();
    return true;
  }

  public void expect(String name) {
    streams.computeIfAbsent(name, k -> new Channel(started));
  }

  public void record(String name, long now, boolean screenOff, DeliveryCheck.Result result) {
    if (now < started || now >= deadline) return;
    // After a scheduling pause, retain only the comparison and arrival time. A changed
    // session must not inherit a backlog of callbacks from the previous target.
    if (now - verified > 3500) {
      pending.add(new Pending(name, now, screenOff, result));
      return;
    }
    count(name, now, screenOff, result);
  }

  private void count(String name, long now, boolean screenOff, DeliveryCheck.Result result) {
    expect(name);
    Channel c = streams.get(name);
    c.longest = Math.max(c.longest, now - c.last);
    c.last = now;
    c.all.add(result);
    if (screenOff) c.dark.add(result);
  }

  public String report(long now) {
    long end = Math.min(deadline, now);
    StringBuilder out =
        new StringBuilder(
            String.format(Locale.ROOT, "独立接收 %.1f 秒 · 一致次数 / 回调次数", (end - started) / 1000.0));
    streams.forEach(
        (name, c) ->
            out.append(
                String.format(
                    Locale.ROOT,
                    "\n%s  %d/%d · 熄屏 %d/%d · 最长 %.1f 秒%s",
                    name,
                    c.all.matches,
                    c.all.total(),
                    c.dark.matches,
                    c.dark.total(),
                    Math.max(c.longest, end - c.last) / 1000.0,
                    c.all.issues())));
    if (recoveries > 0 || !pending.isEmpty())
      out.append("\n接收端延迟后复核 ")
          .append(recoveries)
          .append(" 次 · 补核 ")
          .append(replayed)
          .append(" 条 · 待核对 ")
          .append(pending.size())
          .append(" 条。请检查接收端的后台耗电设置。");
    return out.toString();
  }
}
