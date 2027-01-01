package dev.nirlvy.locationlab.hook;

import android.content.ContentProvider;
import android.content.ContentResolver;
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
                if (segments == null || segments.isEmpty() || segments.size() > 2) return;
                if (!SettingsMask.isMaskedTable(segments.get(0))) return;
                String uriKey = segments.size() == 2 ? segments.get(1) : null;
                if (uriKey != null && !SettingsMask.isMaskedKey(uriKey)) return;
                if (!SystemLocationHook.shouldMaskSettings(Binder.getCallingUid())) return;
                if (!(p.getResult() instanceof Cursor cursor) || cursor.getCount() == 0) return;
                MatrixCursor masked = maskCursor(cursor, uriKey, p.args);
                if (masked != null) {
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

  private static MatrixCursor maskCursor(Cursor cursor, String uriKey, Object[] args) {
    String[] columns = cursor.getColumnNames();
    int valueIndex = cursor.getColumnIndex("value");
    if (valueIndex < 0) return null;
    int nameIndex = cursor.getColumnIndex("name");
    boolean forceAllRows = uriKey != null || (nameIndex < 0 && selectionTargetsMaskedKey(args));
    if (!forceAllRows && nameIndex < 0) return null;
    int savedPos = cursor.getPosition();
    boolean changed = false;
    MatrixCursor copy = new MatrixCursor(columns, cursor.getCount());
    try {
      if (cursor.moveToFirst()) {
        do {
          boolean maskRow =
              forceAllRows || SettingsMask.isMaskedKey(cursor.getString(nameIndex));
          Object[] row = new Object[columns.length];
          for (int i = 0; i < columns.length; i++) {
            if (i == valueIndex && maskRow) {
              row[i] = "0";
              changed = true;
            } else {
              row[i] = readColumn(cursor, i);
            }
          }
          copy.addRow(row);
        } while (cursor.moveToNext());
      }
    } finally {
      if (!changed) cursor.moveToPosition(savedPos);
    }
    return changed ? copy : null;
  }

  private static Object readColumn(Cursor cursor, int index) {
    return switch (cursor.getType(index)) {
      case Cursor.FIELD_TYPE_NULL -> null;
      case Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index);
      case Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index);
      case Cursor.FIELD_TYPE_BLOB -> cursor.getBlob(index);
      default -> cursor.getString(index);
    };
  }

  private static boolean selectionTargetsMaskedKey(Object[] args) {
    String selection = null;
    String[] selectionArgs = null;
    if (args.length >= 4 && args[2] instanceof String s) {
      selection = s;
      if (args[3] instanceof String[] sa) selectionArgs = sa;
    } else if (args.length >= 3 && args[2] instanceof Bundle queryArgs) {
      selection = queryArgs.getString(ContentResolver.QUERY_ARG_SQL_SELECTION);
      selectionArgs = queryArgs.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS);
    }
    if (selectionArgs != null) {
      for (String arg : selectionArgs) {
        if (SettingsMask.isMaskedKey(arg)) return true;
      }
    }
    if (selection != null) {
      return selection.contains("mock_location")
          || selection.contains("development_settings_enabled")
          || selection.contains("adb_enabled");
    }
    return false;
  }
}
