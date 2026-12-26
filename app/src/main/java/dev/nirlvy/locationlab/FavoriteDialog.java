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

final class FavoriteDialog {
  // Only the in-memory draft crosses a configuration change, never a view or Activity.
  private record Draft(PlaceResult place, String text, int start, int end) {}

  private record Editor(AlertDialog dialog, EditText input, PlaceResult place) {}

  private final Activity activity;
  private final UiKit ui;
  private final PlaceLibrary library;
  private final Runnable changed;
  private Editor editor;
  private AlertDialog removal;

  FavoriteDialog(Activity activity, UiKit ui, PlaceLibrary library, Runnable changed) {
    this.activity = activity;
    this.ui = ui;
    this.library = library;
    this.changed = changed;
  }

  Object retainDraft() {
    if (editor == null || !editor.dialog().isShowing()) return null;
    EditText input = editor.input();
    return new Draft(
        editor.place(),
        input.getText().toString(),
        input.getSelectionStart(),
        input.getSelectionEnd());
  }

  void restoreDraft(CoordinateSystem datum) {
    if (activity.getLastNonConfigurationInstance() instanceof Draft draft)
      show(datum, draft.place(), draft);
  }

  void close() {
    if (editor != null) editor.dialog().dismiss();
    if (removal != null) removal.dismiss();
  }

  void show(CoordinateSystem datum, PlaceResult point) {
    show(datum, point, null);
  }

  private void confirmRemoval(PlaceResult existing) {
    // A configuration change cancels this confirmation. Only a new explicit tap can delete.
    removal =
        ui.dialog()
            .setTitle("移除收藏？")
            .setMessage(existing.name())
            .setNegativeButton("取消", null)
            .setPositiveButton(
                "移除",
                (dlg, which) -> {
                  library.removeFavorite(existing.point());
                  changed.run();
                  Toast.makeText(activity, "已移除收藏", Toast.LENGTH_SHORT).show();
                })
            .setOnDismissListener(
                dismissed -> {
                  if (removal == dismissed) removal = null;
                })
            .show();
  }

  private void show(CoordinateSystem datum, PlaceResult point, Draft draft) {
    PlaceResult existing = PlaceLibrary.at(library.favorites(), point.point());
    PlaceResult initial = existing == null ? point : existing;
    LinearLayout panel = new LinearLayout(activity);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setPadding(ui.dp(22), ui.dp(10), ui.dp(22), ui.dp(4));
    EditText name = new EditText(activity);
    ui.input(name);
    name.setHint("给地点起个名字");
    name.setFilters(new InputFilter[] {new InputFilter.LengthFilter(80)});
    name.setText(draft == null ? initial.name() : draft.text());
    if (draft == null) name.selectAll();
    else if (draft.start() >= 0 && draft.end() >= 0) name.setSelection(draft.start(), draft.end());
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
    if (existing != null) builder.setNeutralButton("移除", (d, w) -> confirmRemoval(existing));
    AlertDialog dialog = builder.create();
    editor = new Editor(dialog, name, initial);
    dialog.setOnDismissListener(
        dismissed -> {
          if (editor != null && editor.dialog() == dismissed) editor = null;
        });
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
                      changed.run();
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
