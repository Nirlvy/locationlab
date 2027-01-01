package dev.nirlvy.locationlab;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;
import dev.nirlvy.locationlab.access.UiKit;
import dev.nirlvy.locationlab.core.LocationMode;
import dev.nirlvy.locationlab.core.RootAvailability;
import java.util.EnumMap;
import java.util.function.Consumer;

/** Keep the chooser open across a new module heartbeat, and re-check on selection. */
final class ModeDialog {
  private final EnumMap<LocationMode, RadioButton> rows = new EnumMap<>(LocationMode.class);
  private final LocationMode current;
  private final RootTestScope scope;
  private final TextView reason;
  private final AlertDialog dialog;
  private RootAvailability.State displayed;
  private boolean locked;

  ModeDialog(Activity activity, UiKit ui, LocationMode current, Consumer<LocationMode> select) {
    this.current = current;
    scope = RootTestScope.selected(activity);
    LinearLayout column = new LinearLayout(activity);
    column.setOrientation(LinearLayout.VERTICAL);
    column.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0);
    ScrollView scroll = new ScrollView(activity);
    scroll.addView(column);
    dialog = ui.dialog().setTitle("定位模式").setView(scroll).setNegativeButton("取消", null).create();
    for (LocationMode mode : LocationMode.values()) {
      RadioButton row = new RadioButton(activity);
      row.setText(
          switch (mode) {
            case MOCK -> "无 Root · 系统模拟";
            case ROOT -> "仅 Root 模块 · 无需模拟位置授权";
          });
      row.setTextColor(ui.foreground);
      row.setTextSize(15);
      row.setMinHeight(ui.dp(50));
      row.setOnClickListener(
          v -> {
            if (!SessionStore.running()
                && !SessionStore.needsCleanup(activity)
                && allows(mode, SessionStore.currentConnection().state())) {
              select.accept(mode);
              dialog.dismiss();
            } else {
              displayed = null;
              refresh();
            }
          });
      rows.put(mode, row);
      column.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }
    reason = ui.text("", 13);
    reason.setTextColor(ui.muted);
    reason.setPadding(ui.dp(6), ui.dp(12), ui.dp(6), ui.dp(6));
    reason.setLineSpacing(ui.dp(3), 1);
    column.addView(reason);
    dialog.show();
    ui.styleDialog(dialog);
    refresh();
  }

  private boolean allows(LocationMode mode, RootAvailability.State state) {
    return !mode.usesModule
        || (scope.restricted() ? state == RootAvailability.State.SYSTEM : state.ready());
  }

  void refresh() {
    if (!dialog.isShowing()) return;
    var state = SessionStore.currentConnection().state();
    boolean busy = SessionStore.running() || SessionStore.needsCleanup(dialog.getContext());
    if (state == displayed && locked == busy) return;
    locked = busy;
    displayed = state;
    for (var entry : rows.entrySet()) {
      RadioButton row = entry.getValue();
      boolean available = allows(entry.getKey(), state);
      row.setEnabled(available && !locked);
      row.setChecked(available && current == entry.getKey());
      row.setAlpha(available && (!locked || current == entry.getKey()) ? 1f : .45f);
    }
    var context = dialog.getContext();
    String message;
    if (!state.ready()) {
      message = SessionStore.moduleIssue(state) + "。可手动选择无 Root 模式。";
      if (scope.restricted()) message += "\n已保留测试范围 " + scope.pkg();
    } else if (scope.restricted()) {
      message =
          context.getString(
              R.string.root_scope_summary,
              scope.pkg(),
              context.getString(
                  state == RootAvailability.State.SYSTEM
                      ? R.string.root_system_connected
                      : R.string.root_system_required));
    } else if (state == RootAvailability.State.SYSTEM) {
      message = "系统框架已连接。系统受理后，请在自有接收端核对新读数。";
    } else {
      message = "仅同签名、精确位置已授权且主动参与的调试应用可直接接入。";
    }
    if (state.ready()) message += "\nRoot 仍需开启系统定位并允许栖点使用精确位置。";
    reason.setText(locked ? context.getString(R.string.mode_wait_for_cleanup, message) : message);
  }

  void dismiss() {
    dialog.dismiss();
  }
}
