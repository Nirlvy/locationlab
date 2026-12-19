package dev.nirlvy.locationlab;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputFilter;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import dev.nirlvy.locationlab.access.UiKit;
import dev.nirlvy.locationlab.core.CoordinateSystem;
import java.util.function.Consumer;

final class FavoriteDialog {
  private FavoriteDialog() {}

  static void show(
      Activity activity,
      UiKit ui,
      PlaceLibrary library,
      CoordinateSystem datum,
      PlaceResult point,
      Consumer<PlaceResult> changed) {
    PlaceResult existing = PlaceLibrary.at(library.favorites(), point.point());
    PlaceResult initial = existing == null ? point : existing;
    LinearLayout panel = new LinearLayout(activity);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setPadding(ui.dp(22), ui.dp(10), ui.dp(22), ui.dp(4));
    EditText name = new EditText(activity);
    ui.input(name);
    name.setHint("给地点起个名字");
    name.setFilters(new InputFilter[] {new InputFilter.LengthFilter(80)});
    name.setText(initial.name());
    name.selectAll();
    panel.addView(name, new LinearLayout.LayoutParams(-1, ui.dp(52)));
    var detail = ui.text(datum.format(initial.point()) + "  " + datum.label, 12);
    detail.setTextColor(ui.muted);
    detail.setPadding(0, ui.dp(12), 0, ui.dp(6));
    panel.addView(detail);
    var builder =
        ui.dialog()
            .setTitle(existing == null ? "收藏位置" : "编辑收藏")
            .setView(panel)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null);
    if (existing != null) {
      builder.setNeutralButton(
          "移除",
          (d, w) ->
              ui.dialog()
                  .setTitle("移除收藏？")
                  .setMessage(existing.name())
                  .setNegativeButton("取消", null)
                  .setPositiveButton(
                      "移除",
                      (dlg, which) -> {
                        library.removeFavorite(existing.point());
                        changed.accept(null);
                        Toast.makeText(activity, "已移除收藏", Toast.LENGTH_SHORT).show();
                      })
                  .show());
    }
    AlertDialog dialog = builder.create();
    dialog.setOnShowListener(
        ignored ->
            dialog
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      String value = name.getText().toString().trim();
                      if (value.isBlank()) {
                        name.setError("请填写收藏名称");
                        return;
                      }
                      PlaceResult favorite =
                          new PlaceResult(value, initial.address(), initial.point());
                      library.saveFavorite(favorite);
                      changed.accept(favorite);
                      dialog.dismiss();
                      Toast.makeText(
                              activity, existing == null ? "已加入收藏夹" : "已更新收藏", Toast.LENGTH_SHORT)
                          .show();
                    }));
    name.requestFocus();
    if (dialog.getWindow() != null)
      dialog
          .getWindow()
          .setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
    dialog.show();
    ui.styleDialog(dialog);
  }
}
