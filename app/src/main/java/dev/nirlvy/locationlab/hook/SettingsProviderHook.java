package dev.nirlvy.locationlab.hook;

import android.content.ContentProvider;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import dev.nirlvy.locationlab.core.SettingsMask;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Masks mock and developer settings inside system_server for external readers during an active
 * session while leaving system, shell and the controller itself unaffected.
 */
final class SettingsProviderHook {
  private static final String SETTINGS_PROVIDER =
      "com.android.providers.settings.SettingsProvider";
  private static final AtomicBoolean installed = new AtomicBoolean();
  private static final AtomicBoolean watching = new AtomicBoolean();

  private SettingsProviderHook() {}

  static void installFromSystemServer(ClassLoader loader) {
    Class<?> provider = XposedHelpers.findClassIfExists(SETTINGS_PROVIDER, loader);
    if (provider != null) {
      installClass(provider);
      return;
    }
    // SettingsProvider.apk is loaded into system_server under its own PathClassLoader.
    if (!watching.compareAndSet(false, true)) return;
    try {
      XposedBridge.hookAllMethods(
          ContentProvider.class,
          "attachInfo",
          new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
              if (installed.get() || p.thisObject == null) return;
              Class<?> type = p.thisObject.getClass();
              if (SETTINGS_PROVIDER.equals(type.getName())) installClass(type);
            }
          });
    } catch (Throwable e) {
      XposedBridge.log("DingDian: settings provider watch unavailable");
    }
  }

  static void install(ClassLoader loader) {
    Class<?> provider = XposedHelpers.findClassIfExists(SETTINGS_PROVIDER, loader);
    if (provider != null) installClass(provider);
  }

  private static void installClass(Class<?> provider) {
    if (!installed.compareAndSet(false, true)) return;
    boolean callHooked = false;
    try {
      XposedHelpers.findAndHookMethod(
          provider,
          "call",
          String.class,
          String.class,
          Bundle.class,
          new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
              try {
                if (!(p.args[0] instanceof String method) || !(p.args[1] instanceof String name))
                  return;
                if (!SettingsMask.isMaskedMethod(method) || !SettingsMask.isMaskedKey(name)) return;
                if (!SystemLocationHook.shouldMaskSettings(Binder.getCallingUid())) return;
                // Omit generation tracking keys so clients never cache a masked read past stop.
                Bundle masked = new Bundle();
                masked.putString("value", "0");
                p.setResult(masked);
              } catch (Throwable ignored) {
              }
            }
          });
      callHooked = true;
    } catch (Throwable e) {
      XposedBridge.log("DingDian: settings provider call hook unavailable");
    }
    try {
      XposedBridge.hookAllMethods(
          provider,
          "query",
          new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
              try {
                if (p.hasThrowable() || p.args.length < 1 || !(p.args[0] instanceof Uri uri)) return;
                if (!"settings".equals(uri.getAuthority())) return;
                List<String> segments = uri.getPathSegments();
                if (segments == null || segments.size() != 2) return;
                if (!SettingsMask.isMaskedTable(segments.get(0))) return;
                String key = segments.get(1);
                if (!SettingsMask.isMaskedKey(key)) return;
                if (!SystemLocationHook.shouldMaskSettings(Binder.getCallingUid())) return;
                if (p.getResult() instanceof Cursor cursor && cursor.getCount() > 0) {
                  String[] columns = cursor.getColumnNames();
                  MatrixCursor masked = new MatrixCursor(columns, 1);
                  Object[] row = new Object[columns.length];
                  for (int i = 0; i < columns.length; i++) {
                    if ("value".equals(columns[i])) row[i] = "0";
                    else if ("name".equals(columns[i])) row[i] = key;
                    else if ("_id".equals(columns[i])) row[i] = 1L;
                  }
                  masked.addRow(row);
                  cursor.close();
                  p.setResult(masked);
                }
              } catch (Throwable ignored) {
              }
            }
          });
    } catch (Throwable e) {
      if (!callHooked) installed.set(false);
      XposedBridge.log("DingDian: settings provider query hook unavailable");
    }
  }
}
