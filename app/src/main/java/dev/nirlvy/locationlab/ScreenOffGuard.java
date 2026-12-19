package dev.nirlvy.locationlab;

import android.content.Context;
import android.os.PowerManager;

/** A bounded CPU lease for a user-started foreground simulation. Never lights the display. */
final class ScreenOffGuard {
  static final String OPTION = "screen_off_updates";
  private static final long TIMEOUT_MS = 90_000, RENEW_MS = 60_000;
  private final PowerManager power;
  private final boolean enabled;
  private PowerManager.WakeLock lock;
  private long renewAt;
  private boolean unavailable, observed;

  ScreenOffGuard(Context context) {
    power = context.getSystemService(PowerManager.class);
    enabled = context.getSharedPreferences("config", Context.MODE_PRIVATE).getBoolean(OPTION, true);
  }

  boolean isInteractive() {
    return power.isInteractive();
  }

  void update(boolean interactive, long now) {
    if (interactive) {
      release();
      return;
    }
    if (!enabled || unavailable) return;
    try {
      if (lock == null) {
        lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LocationLab:ScreenOffUpdates");
        lock.setReferenceCounted(false);
      }
      if (!lock.isHeld() || now >= renewAt) {
        lock.acquire(TIMEOUT_MS);
        renewAt = now + RENEW_MS;
      }
      observed |= lock.isHeld();
    } catch (RuntimeException denied) {
      // Power policy varies by ROM. Keep working location providers running.
      unavailable = true;
      release();
    }
  }

  String status() {
    if (unavailable) return "熄屏保活不可用，请检查后台耗电设置";
    if (!enabled) return "熄屏保活已关闭";
    if (lock != null && lock.isHeld()) return "熄屏保活中";
    return observed ? "本次熄屏已申请保活" : "熄屏保活已开启";
  }

  void release() {
    try {
      if (lock != null && lock.isHeld()) lock.release();
    } catch (RuntimeException ignored) {
      unavailable = true;
    } finally {
      lock = null;
    }
  }
}
