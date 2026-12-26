package dev.nirlvy.locationlab;

import java.util.*;

/** Retain ownership until the platform confirms removal, even after partial registration. */
final class MockProviders {
  interface Driver {
    boolean allowed();

    void add(String name);

    void publish(String name);

    boolean isEnabled(String name);

    void enable(String name);

    void remove(String name);

    void persist(Set<String> owned);
  }

  private final Driver driver;
  private final Set<String> owned;
  private final Map<String, String> failures = new LinkedHashMap<>();

  MockProviders(Driver driver, Set<String> previous) {
    this.driver = driver;
    owned = new LinkedHashSet<>(previous);
  }

  boolean needsCleanup() {
    return !owned.isEmpty();
  }

  String warnings() {
    return String.join(" · ", failures.values());
  }

  void start(List<String> providers) {
    if (needsCleanup()) throw new IllegalStateException("上次模拟尚未清理");
    requireAuthorization();
    failures.clear();
    for (String name : providers) {
      try {
        register(name);
      } catch (RuntimeException failure) {
        drop(name, failure);
      }
    }
    requireOutput();
  }

  private void register(String name) {
    driver.add(name);
    if (owned.add(name)) driver.persist(Set.copyOf(owned));
    driver.publish(name);
    driver.enable(name);
  }

  // A few devices keep accepting locations on a disabled test provider without delivering them.
  // Probe only our registered providers, and only at the service's slower health-check cadence.
  private boolean disabled(String name) {
    try {
      return !driver.isEnabled(name);
    } catch (RuntimeException unsupported) {
      return false;
    }
  }

  void push() {
    push(false);
  }

  void push(boolean checkEnabled) {
    requireAuthorization();
    for (String name : new ArrayList<>(owned)) {
      try {
        try {
          driver.publish(name);
          if (checkEnabled && disabled(name)) driver.enable(name);
        } catch (IllegalArgumentException removed) {
          // A removed test provider has to be registered again. The fresh registration
          // already publishes the new point, so do not replay the previous timestamp.
          register(name);
        }
      } catch (RuntimeException failure) {
        drop(name, failure);
      }
    }
    requireOutput();
  }

  private void requireOutput() {
    if (owned.isEmpty()) throw new IllegalStateException("没有可用的模拟通道 · " + warnings());
  }

  private void requireAuthorization() {
    if (!driver.allowed()) throw new SecurityException("请恢复定点的模拟位置授权后清理");
  }

  private void drop(String name, RuntimeException failure) {
    requireAuthorization();
    failures.put(name, name + " 不可用（" + failure.getClass().getSimpleName() + "）");
    if (owned.contains(name) && !remove(name))
      throw new IllegalStateException(name + " 无法清理，请停止后重试", failure);
  }

  private boolean remove(String name) {
    try {
      driver.remove(name);
      // Authorization can be revoked during the call. A silent no-op must stay recoverable.
      if (!driver.allowed()) return false;
    } catch (IllegalArgumentException absent) {
      // Already removed by the OS.
    } catch (RuntimeException notRemoved) {
      failures.put(name, name + " 清理失败（" + notRemoved.getClass().getSimpleName() + "）");
      return false;
    }
    owned.remove(name);
    try {
      driver.persist(Set.copyOf(owned));
    } catch (RuntimeException storageFailure) {
      // Retry a stale recovery record later, without skipping the other providers.
      owned.add(name);
      failures.put(name, name + " 清理记录未能保存，请检查存储空间");
      return false;
    }
    return true;
  }

  void cleanup() {
    for (String name : new ArrayList<>(owned)) {
      // Without the app-op, some ROMs silently ignore provider removal.
      if (!driver.allowed()) return;
      remove(name);
    }
  }
}
