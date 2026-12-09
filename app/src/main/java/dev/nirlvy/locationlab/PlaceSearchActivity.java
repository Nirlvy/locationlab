package dev.nirlvy.locationlab;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import dev.nirlvy.locationlab.access.UiKit;
import java.util.*;
import org.json.*;

/** Destination selection changes only the map candidate, never the active location session. */
public final class PlaceSearchActivity extends Activity {
  private UiKit ui;
  private EditText input;
  private TextView heading, description;
  private LinearLayout results;
  private Button search, clearHistory;
  private ProgressBar progress;
  private PlaceSearchClient client;
  private boolean busy;
  private List<PlaceResult> displayed = List.of();

  private android.content.SharedPreferences config() {
    return getSharedPreferences("config", MODE_PRIVATE);
  }

  private LinearLayout column() {
    LinearLayout v = new LinearLayout(this);
    v.setOrientation(LinearLayout.VERTICAL);
    return v;
  }

  private LinearLayout.LayoutParams margins(int width, int height, int vertical) {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width, height);
    p.setMargins(ui.dp(18), ui.dp(vertical), ui.dp(18), 0);
    return p;
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    ui = new UiKit(this);
    client = new PlaceSearchClient();
    LinearLayout root = column();
    root.setBackgroundColor(ui.background);
    setContentView(root);
    ui.window(this, root, true);
    getWindow()
        .setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
    LinearLayout toolbar = new LinearLayout(this);
    toolbar.setGravity(Gravity.CENTER_VERTICAL);
    toolbar.addView(
        ui.icon("back", "返回地图", this::finish), new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
    TextView title = ui.text("搜索目的地", 23);
    ui.medium(title);
    title.setPadding(ui.dp(12), 0, 0, 0);
    toolbar.addView(title);
    root.addView(toolbar, margins(-1, ui.dp(64), 4));

    LinearLayout box = new LinearLayout(this);
    box.setGravity(Gravity.CENTER_VERTICAL);
    box.setBackground(ui.shape(ui.surface, 18));
    input = new EditText(this);
    input.setSingleLine(true);
    input.setTextSize(15);
    input.setTextColor(ui.foreground);
    input.setHintTextColor(ui.muted);
    input.setHint("地点、地址或经纬度");
    input.setBackground(null);
    input.setPadding(ui.dp(16), 0, 0, 0);
    input.setSelectAllOnFocus(false);
    input.setInputType(InputType.TYPE_CLASS_TEXT);
    input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
    input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(100)});
    box.addView(input, new LinearLayout.LayoutParams(0, -1, 1));
    ImageButton clear = ui.icon("close", "清空搜索词", () -> input.setText(""));
    box.addView(clear, new LinearLayout.LayoutParams(ui.dp(40), ui.dp(44)));
    search = ui.button("搜索");
    search.setTextColor(ui.accent);
    search.setBackground(ui.ripple(ui.tint, 14));
    search.setOnClickListener(v -> submit());
    LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ui.dp(64), ui.dp(44));
    sp.rightMargin = ui.dp(6);
    box.addView(search, sp);
    root.addView(box, margins(-1, ui.dp(56), 6));
    description = ui.text("加上城市名，更容易找到目标", 12);
    description.setTextColor(ui.muted);
    description.setPadding(0, ui.dp(2), 0, ui.dp(2));
    root.addView(description, margins(-1, -2, 12));

    LinearLayout bar = new LinearLayout(this);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    heading = ui.text("最近选择", 15);
    ui.medium(heading);
    bar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
    progress = new ProgressBar(this);
    progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ui.accent));
    progress.setVisibility(View.GONE);
    bar.addView(progress, new LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)));
    clearHistory = ui.button("清空");
    clearHistory.setTextColor(ui.muted);
    clearHistory.setTextSize(12);
    clearHistory.setBackground(ui.ripple(ui.background, 12));
    clearHistory.setOnClickListener(
        v -> {
          config().edit().remove("place_history").apply();
          showHistory();
        });
    bar.addView(clearHistory, new LinearLayout.LayoutParams(ui.dp(60), ui.dp(44)));
    root.addView(bar, margins(-1, ui.dp(48), 8));
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    scroll.setClipToPadding(false);
    results = column();
    results.setPadding(ui.dp(18), 0, ui.dp(18), ui.dp(12));
    scroll.addView(results);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    TextView footer = ui.text("Photon 搜索  ·  © OpenStreetMap 贡献者\n仅提交搜索词，不附带设备当前位置", 11);
    footer.setTextColor(ui.muted);
    footer.setGravity(Gravity.CENTER);
    footer.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(12));
    footer.setMinHeight(ui.dp(48));
    footer.setOnClickListener(
        v ->
            ui.dialog()
                .setTitle("搜索与地图数据")
                .setMessage(
                    "免 Key 地点搜索由 Photon 提供，数据来自"
                        + " OpenStreetMap。只在点击搜索时发送搜索词；最近选择保存在本机，可随时清空。公共服务可能限流或暂时不可用。")
                .setNeutralButton(
                    "数据来源",
                    (d, w) ->
                        startActivity(
                            new Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://www.openstreetmap.org/copyright"))))
                .setPositiveButton("知道了", null)
                .show());
    root.addView(footer);
    showHistory();
    if (state != null) {
      input.setText(state.getString("query", ""));
      List<PlaceResult> restored = parseStored(state.getString("results", "[]"));
      if (!restored.isEmpty() && !input.getText().toString().isBlank()) {
        showPlaces(restored, "搜索结果");
        clearHistory.setVisibility(View.GONE);
      }
    }
    input.setOnEditorActionListener(
        (v, action, event) -> {
          if (action == EditorInfo.IME_ACTION_SEARCH
              || (event != null
                  && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                  && event.getAction() == KeyEvent.ACTION_UP)) {
            submit();
            return true;
          }
          return false;
        });
    input.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          public void onTextChanged(CharSequence s, int start, int before, int count) {
            client.cancel();
            setBusy(false);
            displayed = List.of();
            if (s.toString().isBlank()) showHistory();
            else {
              results.removeAllViews();
              heading.setText("搜索地点");
              clearHistory.setVisibility(View.GONE);
              description.setText("输入完成后，点击搜索或键盘上的搜索键");
            }
          }

          public void afterTextChanged(Editable value) {}
        });
  }

  private void submit() {
    String query = input.getText().toString().trim();
    if (query.length() < 2) {
      input.setError("请输入至少 2 个字符");
      return;
    }
    getSystemService(InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(), 0);
    input.clearFocus();
    results.removeAllViews();
    displayed = List.of();
    clearHistory.setVisibility(View.GONE);
    heading.setText("正在搜索");
    description.setText("正在查找「" + query + "」…");
    setBusy(true);
    client.search(
        query,
        config().getString("photon_url", PlaceSearchClient.DEFAULT_ENDPOINT),
        new PlaceSearchClient.Callback() {
          public void success(List<PlaceResult> places) {
            setBusy(false);
            showPlaces(places, "搜索结果");
            description.setText(
                places.isEmpty()
                    ? "没有找到地点，试试城市名 + 地点名称"
                    : "找到 " + places.size() + " 个地点 · 点击一项在地图上选中");
          }

          public void failure(String message) {
            setBusy(false);
            heading.setText("暂未取得结果");
            description.setText(message);
            empty("搜索暂不可用", "可以修改关键词后重试，或返回地图手动选点。");
          }
        });
  }

  private void setBusy(boolean value) {
    busy = value;
    progress.setVisibility(value ? View.VISIBLE : View.GONE);
    search.setEnabled(!value);
    search.setAlpha(value ? .45f : 1);
  }

  private void showHistory() {
    List<PlaceResult> history = parseStored(config().getString("place_history", "[]"));
    showPlaces(history, "最近选择");
    clearHistory.setVisibility(history.isEmpty() ? View.GONE : View.VISIBLE);
    description.setText("加上城市名，更容易找到目标");
  }

  private void showPlaces(List<PlaceResult> places, String label) {
    displayed = places;
    results.removeAllViews();
    heading.setText(label);
    if (places.isEmpty()) {
      empty("最近选择".equals(label) ? "想去哪里？" : "没有找到匹配地点", "搜索车站、景点、街道，也可以输入“纬度, 经度”。");
      return;
    }
    for (PlaceResult place : places) {
      LinearLayout row = new LinearLayout(this);
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setPadding(ui.dp(14), ui.dp(16), ui.dp(14), ui.dp(16));
      row.setBackground(ui.ripple(ui.surface, 20));
      row.setMinimumHeight(ui.dp(96));
      TextView icon = ui.text("◎", 24);
      icon.setTextColor(ui.accent);
      icon.setGravity(Gravity.CENTER);
      icon.setBackground(ui.shape(ui.tint, 14));
      LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(ui.dp(42), ui.dp(42));
      ip.rightMargin = ui.dp(12);
      row.addView(icon, ip);
      LinearLayout body = column();
      TextView name = ui.text(place.name(), 16);
      ui.medium(name);
      name.setMaxLines(2);
      name.setEllipsize(TextUtils.TruncateAt.END);
      body.addView(name);
      if (!place.address().isBlank()) {
        TextView address = ui.text(place.address(), 12);
        address.setTextColor(ui.muted);
        address.setMaxLines(2);
        address.setEllipsize(TextUtils.TruncateAt.END);
        address.setPadding(0, ui.dp(7), 0, 0);
        body.addView(address);
      }
      TextView point =
          ui.text(
              String.format(
                  Locale.ROOT, "%.5f, %.5f", place.point().latitude(), place.point().longitude()),
              11);
      point.setTextColor(ui.muted);
      point.setPadding(0, ui.dp(6), 0, 0);
      body.addView(point);
      row.addView(body, new LinearLayout.LayoutParams(0, -2, 1));
      TextView arrow = ui.text("›", 24);
      arrow.setTextColor(ui.muted);
      arrow.setPadding(ui.dp(10), 0, 0, 0);
      row.addView(arrow);
      row.setFocusable(true);
      row.setOnClickListener(v -> select(place));
      LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
      rp.bottomMargin = ui.dp(10);
      results.addView(row, rp);
    }
  }

  private void empty(String title, String subtitle) {
    LinearLayout card = column();
    card.setGravity(Gravity.CENTER);
    card.setPadding(ui.dp(24), ui.dp(42), ui.dp(24), ui.dp(42));
    TextView glyph = ui.text("◎", 40);
    glyph.setTextColor(ui.accent);
    card.addView(glyph);
    TextView t = ui.text(title, 18);
    ui.medium(t);
    t.setPadding(0, ui.dp(16), 0, ui.dp(10));
    card.addView(t);
    TextView s = ui.text(subtitle, 13);
    s.setTextColor(ui.muted);
    s.setGravity(Gravity.CENTER);
    card.addView(s);
    results.addView(card);
  }

  private void select(PlaceResult place) {
    List<PlaceResult> history =
        new ArrayList<>(parseStored(config().getString("place_history", "[]")));
    history.removeIf(p -> p.point().near(place.point()));
    history.add(0, place);
    if (history.size() > 6) history = history.subList(0, 6);
    config().edit().putString("place_history", encode(history)).apply();
    setResult(
        RESULT_OK,
        new Intent()
            .putExtra("lat", place.point().latitude())
            .putExtra("lon", place.point().longitude())
            .putExtra("name", place.name())
            .putExtra("address", place.address()));
    finish();
  }

  private List<PlaceResult> parseStored(String json) {
    List<PlaceResult> places = new ArrayList<>();
    try {
      JSONArray array = new JSONArray(json);
      for (int i = 0; i < Math.min(array.length(), 8); i++) {
        try {
          places.add(PlaceResult.fromJson(array.getJSONObject(i)));
        } catch (Exception ignored) {
        }
      }
    } catch (JSONException ignored) {
    }
    return places;
  }

  private String encode(List<PlaceResult> places) {
    JSONArray array = new JSONArray();
    for (PlaceResult p : places) {
      try {
        array.put(p.json());
      } catch (JSONException ignored) {
      }
    }
    return array.toString();
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    state.putString("query", input.getText().toString());
    state.putString("results", encode(displayed));
    super.onSaveInstanceState(state);
  }

  @Override
  protected void onPause() {
    client.cancel();
    if (busy) {
      setBusy(false);
      heading.setText("搜索已暂停");
      description.setText("点击搜索继续");
    }
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    client.close();
    super.onDestroy();
  }
}
