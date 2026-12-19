package dev.nirlvy.locationlab.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Current session only. A report from one package says nothing about another package. */
public final class ModuleClients {
  public record Entry(String pkg, String version, long seen, long used) {
    public ModuleState state(long now) {
      return ModuleState.from(true, seen, used, now);
    }
  }

  private final Map<String, Entry> entries = new LinkedHashMap<>();

  public synchronized void record(String pkg, String version, long now, boolean used) {
    Entry old = entries.get(pkg);
    if (old == null && entries.size() >= 100) return;
    long lastUsed = old == null || !version.equals(old.version()) ? 0 : old.used();
    entries.put(pkg, new Entry(pkg, version, now, used ? now : lastUsed));
  }

  public synchronized List<Entry> snapshot() {
    return new ArrayList<>(entries.values());
  }
}
