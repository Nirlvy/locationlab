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
  private Set<String> requested = Set.of();
  private final Set<String> retryable = new LinkedHashSet<>();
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

  Set<String> requested() {
    return requested;
  }

  boolean canRetry() {
    return !owned.isEmpty() && !retryable.isEmpty();
  }

  void start(List<String> providers) {
    if (needsCleanup()) throw new IllegalStateException("上次模拟尚未清理");
    requireAuthorization();
    requested = Set.copyOf(providers);
    retryable.clear();
    failures.clear();
    for (String name : providers) tryRegister(name);
    requireOutput();
  }

  private void tryRegister(String name) {
    try {
      register(name);
    } catch (RuntimeException failure) {
      drop(name, failure);
    }
  }

  private void register(String name) {
    requireAuthorization();
    driver.add(name);
    if (owned.add(name)) driver.persist(Set.copyOf(owned));
    requireAuthorization();
    driver.publish(name);
    driver.enable(name);
    failures.remove(name);
    retryable.remove(name);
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
    push(checkEnabled, false);
  }

  void push(boolean checkEnabled, boolean retryMissing) {
    requireAuthorization();
    if (requested.isEmpty()) throw new IllegalStateException("没有运行中的模拟会话");
    var current = new ArrayList<>(owned);
    // Retry only a previous transient failure on a user action. register() sends its own
    // first fix, so the new provider must not receive this frame a second time.
    if (retryMissing && canRetry()) {
      for (String name : new ArrayList<>(retryable)) tryRegister(name);
    }
    for (String name : current) {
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
    retryable.remove(name);
    String reason =
        failure instanceof UnsupportedOperationException
            ? " 不支持"
            : failure instanceof IllegalStateException ? " 暂时不可用" : " 不可用";
    failures.put(name, name + reason + "（" + failure.getClass().getSimpleName() + "）");
    if (owned.contains(name) && !remove(name)) {
      requested = Set.of();
      retryable.clear();
      throw new IllegalStateException(name + " 无法清理，请停止后重试", failure);
    }
    // Permission errors, invalid arguments and unsupported operations need external changes.
    if (failure instanceof IllegalStateException) retryable.add(name);
  }

  private boolean remove(String name) {
    try {
      driver.remove(name);
    } catch (IllegalArgumentException absent) {
      // Already removed by the OS.
    } catch (RuntimeException notRemoved) {
      failures.put(name, name + " 清理失败（" + notRemoved.getClass().getSimpleName() + "）");
      return false;
    }
    // A revocation during the call can look like a no-op or a missing provider.
    if (!driver.allowed()) return false;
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
    requested = Set.of();
    retryable.clear();
    for (String name : new ArrayList<>(owned)) {
      // Without the app-op, some ROMs silently ignore provider removal.
      if (!driver.allowed()) return;
      remove(name);
    }
  }
}
