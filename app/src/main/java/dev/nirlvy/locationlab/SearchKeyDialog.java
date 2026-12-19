package dev.nirlvy.locationlab;

import android.app.*;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import dev.nirlvy.locationlab.PlaceSearchClient.Source;
import dev.nirlvy.locationlab.access.UiKit;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.*;

/** Manage credentials without changing which free sources participate in searches. */
final class SearchKeyDialog {
  private final Activity activity;
  private final UiKit ui;
  private final Map<Source, SearchKey> keys;
  private final Runnable changed;

  SearchKeyDialog(Activity activity, UiKit ui, Map<Source, SearchKey> keys, Runnable changed) {
    this.activity = activity;
    this.ui = ui;
    this.keys = keys;
    this.changed = changed;
  }

  private String label(Source source) {
    return source.label + (keys.get(source).configured() ? "（已配置）" : "（未配置）");
  }

  void show() {
    Source[] vendors = keys.keySet().toArray(new Source[0]);
    String[] labels = new String[vendors.length];
    for (int i = 0; i < vendors.length; i++) labels[i] = label(vendors[i]);
    ui.dialog()
        .setTitle("地图服务密钥")
        .setItems(labels, (dialog, i) -> edit(vendors[i]))
        .setNegativeButton("取消", null)
        .show();
  }

  private void edit(Source source) {
    SearchKey key = keys.get(source);
    String type =
        switch (source) {
          case AMAP -> "高德 Web 服务 Key";
          case BAIDU -> "百度地图服务端 AK";
          case TENCENT -> "腾讯位置服务 WebService Key";
          default -> throw new IllegalArgumentException("这个来源无需密钥");
        };
    LinearLayout panel = new LinearLayout(activity);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0);
    TextView note = ui.text("填写自己的" + type + "，需已开通地点检索权限。密钥在本机加密保存，只发给对应服务。保存后，多源搜索会自动查询该地图。", 13);
    note.setTextColor(ui.muted);
    note.setPadding(0, 0, 0, ui.dp(12));
    panel.addView(note);
    EditText field = new EditText(activity);
    ui.input(field);
    field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    field.setSaveEnabled(false);
    field.setHint(key.configured() ? "已配置，输入新密钥可替换" : type);
    panel.addView(field, new LinearLayout.LayoutParams(-1, ui.dp(52)));
    var builder =
        ui.dialog()
            .setTitle(source.label + "搜索设置")
            .setView(panel)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null);
    if (key.configured())
      builder.setNeutralButton(
          "清除",
          (d, w) -> {
            key.clear();
            changed.run();
          });
    AlertDialog dialog = builder.create();
    dialog.setOnShowListener(
        ignored ->
            dialog
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      String value = field.getText().toString().trim();
                      if (!value.matches(
                          source == Source.AMAP ? "[A-Za-z0-9]{32}" : "[A-Za-z0-9_-]{16,80}")) {
                        field.setError(
                            source == Source.AMAP ? "请填写 32 位高德 Web 服务 Key" : "请检查" + type + "的格式");
                        return;
                      }
                      try {
                        key.save(value);
                        changed.run();
                        dialog.dismiss();
                      } catch (GeneralSecurityException | IOException | RuntimeException failure) {
                        field.setError("系统密钥库不可用，未能保存");
                      }
                    }));
    dialog.show();
    ui.styleDialog(dialog);
  }
}
