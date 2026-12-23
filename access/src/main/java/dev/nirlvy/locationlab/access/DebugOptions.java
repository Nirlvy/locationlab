package dev.nirlvy.locationlab.access;

import android.content.Context;
import android.content.SharedPreferences;

/** Opt-in diagnostics, independent of the platform's debuggable flag. */
public final class DebugOptions {
  private DebugOptions() {}

  private static SharedPreferences config(Context context) {
    return context.getSharedPreferences("config", Context.MODE_PRIVATE);
  }

  public static boolean enabled(Context context) {
    return config(context).getBoolean("debug", false);
  }

  public static void setEnabled(Context context, boolean value) {
    config(context).edit().putBoolean("debug", value).apply();
  }
}
