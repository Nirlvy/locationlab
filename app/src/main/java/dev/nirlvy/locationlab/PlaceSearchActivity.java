package dev.nirlvy.locationlab;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import dev.nirlvy.locationlab.PlaceSearchClient.Source;
import dev.nirlvy.locationlab.access.UiKit;
import dev.nirlvy.locationlab.core.CoordinateSystem;
import java.util.*;

/** Destination selection changes only the map candidate, never the active location session. */
public final class PlaceSearchActivity extends Activity {
  static final String OPEN_FAVORITES = "open_favorites";
  static final int FAVORITE_CURRENT = RESULT_FIRST_USER;
  private UiKit ui;
  private PlaceLibrary library;
  private FavoriteDialog favoriteDialog;
  static final String SHARED_TEXT = "shared_place_text";
  private final Map<Source, SearchKey> keys = new EnumMap<>(Source.class);
  private Button cityButton;
  private String city = "";
  private CoordinateSystem datum;
  private boolean favoritesOnly, showingResults;
  private TextView footer;
  private ScrollView scroll;
  private String resultWarning = "";
  private EditText input;
  private TextView heading, description;
  private LinearLayout results;
  private Button search, clearHistory;
  private ProgressBar progress;
  private PlaceSearchClient client;
  private boolean busy, searchPaused;
  private List<PlaceResult> displayed = List.of();
  private List<PlaceResult> savedFavorites = List.of();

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
    client = new PlaceSearchClient(this);
    library = new PlaceLibrary(config());
    savedFavorites = library.favorites();
    favoriteDialog =
        new FavoriteDialog(
            this,
            ui,
            library,
            () -> {
              savedFavorites = library.favorites();
              if (showingResults) showPlaces(displayed, heading.getText().toString(), false);
              else showLocal();
            });
    for (Source s : Source.values()) if (s.usesKey()) keys.put(s, new SearchKey(config(), s));
    city = state == null ? "" : state.getString("city", "");
    if (config().contains("search_source")) config().edit().remove("search_source").apply();
    datum = CoordinateSystem.selected(config().getString("coordinate_system", ""));
    favoritesOnly = getIntent().getBooleanExtra(OPEN_FAVORITES, false);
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
    TextView title = ui.text(favoritesOnly ? "收藏夹" : "多源搜索", 21);
    ui.medium(title);
    title.setPadding(ui.dp(12), 0, 0, 0);
    toolbar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    Button sourceButton = ui.button(favoritesOnly ? "＋ 收藏当前位置" : "管理密钥");
    sourceButton.setContentDescription(favoritesOnly ? "收藏当前位置" : "管理密钥");
    sourceButton.setTextColor(ui.accent);
    sourceButton.setTextSize(12);
    sourceButton.setPadding(ui.dp(10), 0, ui.dp(10), 0);
    sourceButton.setBackground(ui.ripple(ui.tint, 14));
    sourceButton.setOnClickListener(
        v -> {
          if (favoritesOnly) {
            setResult(FAVORITE_CURRENT);
            finish();
          } else new SearchKeyDialog(this, ui, keys, this::onKeysChanged).show();
        });
    toolbar.addView(sourceButton, new LinearLayout.LayoutParams(-2, ui.dp(44)));
    root.addView(toolbar, margins(-1, ui.dp(64), 4));

    LinearLayout box = new LinearLayout(this);
    box.setGravity(Gravity.CENTER_VERTICAL);
    box.setBackground(ui.shape(ui.surface, 18));
    input = new EditText(this);
    input.setSingleLine(true);
    input.setTextSize(15);
    input.setTextColor(ui.foreground);
    input.setHintTextColor(ui.muted);
    input.setHint(favoritesOnly ? "筛选收藏名称或地址" : "地点、地址、坐标或地图链接");
    input.setBackground(null);
    input.setPadding(ui.dp(16), 0, 0, 0);
    input.setSelectAllOnFocus(false);
    input.setInputType(InputType.TYPE_CLASS_TEXT);
    input.setImeOptions(favoritesOnly ? EditorInfo.IME_ACTION_DONE : EditorInfo.IME_ACTION_SEARCH);
    input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(MapLinks.MAX_INPUT)});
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
    if (favoritesOnly) search.setVisibility(View.GONE);
    root.addView(box, margins(-1, ui.dp(56), 6));
    // On short windows fixed controls can consume the entire result viewport. Keep the
    // search field pinned and let the controls and results share one scrolling area.
    boolean compact = getResources().getConfiguration().screenHeightDp < 480;
    LinearLayout content = compact ? column() : root;
    if (!favoritesOnly) {
      LinearLayout actions = new LinearLayout(this);
      actions.setGravity(Gravity.CENTER_VERTICAL);
      cityButton = action(actions, "", this::chooseCity);
      updateCity();
      action(actions, "粘贴导入", this::paste);
      content.addView(actions, margins(-1, ui.dp(44), 10));
    }
    description = ui.text("可以先选城市，再搜地点", 12);
    description.setTextColor(ui.muted);
    description.setPadding(0, ui.dp(2), 0, ui.dp(2));
    content.addView(description, margins(-1, -2, 12));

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
          library.clearRecent();
          showLocal();
        });
    bar.addView(clearHistory, new LinearLayout.LayoutParams(ui.dp(60), ui.dp(44)));
    content.addView(bar, margins(-1, ui.dp(48), 8));
    scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    scroll.setClipToPadding(false);
    results = column();
    results.setPadding(ui.dp(18), 0, ui.dp(18), ui.dp(12));
    if (compact) content.addView(results);
    scroll.addView(compact ? content : results);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    footer = ui.text("", 11);
    footer.setTextColor(ui.muted);
    footer.setGravity(Gravity.CENTER);
    footer.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(12));
    footer.setMinHeight(ui.dp(48));
    if (!favoritesOnly) footer.setOnClickListener(v -> searchInfo());
    content.addView(footer);
    updateSource();
    if (state != null) input.setText(state.getString("query", ""));
    else if (!favoritesOnly && getIntent().hasExtra(SHARED_TEXT)) {
      fill(getIntent().getStringExtra(SHARED_TEXT));
    }
    updateSubmitLabel();
    if (!favoritesOnly && state != null && state.getBoolean("searchPaused")) {
      displayed = PlaceLibrary.decode(state.getString("results", "[]"));
      showingResults = !displayed.isEmpty();
      if (showingResults) appendRows(displayed, false);
      showPaused();
    } else if (!favoritesOnly && state != null && state.getBoolean("showingResults")) {
      showMatches(
          PlaceLibrary.decode(state.getString("results", "[]")),
          state.getString("warning", ""),
          true);
    } else showLocal();
    favoriteDialog.restoreDraft(datum);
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
            updateSubmitLabel();
            showLocal();
          }

          public void afterTextChanged(Editable value) {}
        });
  }

  private Button action(LinearLayout parent, String text, Runnable listener) {
    Button button = ui.button(text);
    button.setTextSize(13);
    button.setSingleLine(true);
    button.setEllipsize(TextUtils.TruncateAt.END);
    button.setPadding(ui.dp(5), 0, ui.dp(5), 0);
    button.setBackground(ui.ripple(ui.surface, 14));
    button.setOnClickListener(v -> listener.run());
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
    if (parent.getChildCount() > 0) lp.leftMargin = ui.dp(8);
    parent.addView(button, lp);
    return button;
  }

  private void updateSubmitLabel() {
    String text = input.getText().toString().trim();
    search.setText(text.contains("://") || text.regionMatches(true, 0, "geo:", 0, 4) ? "解析" : "搜索");
  }

  private void updateCity() {
    String displayCity = city.isEmpty() ? getString(R.string.search_all_cities) : city;
    cityButton.setText(getString(R.string.search_dropdown, displayCity));
    cityButton.setContentDescription(getString(R.string.search_current_city, displayCity));
    cityButton.setTextColor(city.isEmpty() ? ui.foreground : ui.accent);
  }

  private void setCity(String value) {
    city = value;
    client.cancel();
    setBusy(false);
    updateCity();
    showLocal();
  }

  private void chooseCity() {
    LinearLayout panel = column();
    panel.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0);
    TextView note = ui.text("输入城市后，只需搜地点名。城市只在本页生效，系统地址服务可能返回其他城市的地点。", 13);
    note.setPadding(0, 0, 0, ui.dp(12));
    note.setTextColor(ui.muted);
    panel.addView(note);
    EditText field = new EditText(this);
    ui.input(field);
    field.setHint("城市，例如上海、成都");
    field.setText(city);
    field.setSelectAllOnFocus(true);
    panel.addView(field, new LinearLayout.LayoutParams(-1, ui.dp(52)));
    AlertDialog dialog =
        ui.dialog()
            .setTitle("选择城市")
            .setView(panel)
            .setPositiveButton("确定", null)
            .setNeutralButton("全国", (d, w) -> setCity(""))
            .setNegativeButton("取消", null)
            .create();
    dialog.setOnShowListener(
        ignored ->
            dialog
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      try {
                        setCity(PlaceTerms.cityName(field.getText().toString()));
                        dialog.dismiss();
                      } catch (IllegalArgumentException invalid) {
                        field.setError(invalid.getMessage());
                      }
                    }));
    dialog.show();
    ui.styleDialog(dialog);
  }

  private void fill(String text) {
    if (text == null || text.isBlank()) {
      Toast.makeText(this, "没有可导入的文字", Toast.LENGTH_SHORT).show();
      return;
    }
    try {
      String value = MapLinks.extract(text.trim());
      input.setText(value);
      input.setSelection(input.length());
    } catch (IllegalArgumentException invalid) {
      Toast.makeText(this, invalid.getMessage(), Toast.LENGTH_LONG).show();
    }
  }

  private void paste() {
    try {
      ClipData clip = getSystemService(android.content.ClipboardManager.class).getPrimaryClip();
      CharSequence value =
          clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
      fill(value == null ? null : value.toString());
    } catch (SecurityException unavailable) {
      Toast.makeText(this, "无法读取剪贴板，请长按输入框手动粘贴", Toast.LENGTH_LONG).show();
    }
  }

  private void updateSource() {
    footer.setText(
        favoritesOnly
            ? "收藏保存在本机 · 点击地点选中，点击编辑可改名或移除"
            : "系统、Photon（© OpenStreetMap）、Open-Meteo / GeoNames"
                + (keys.values().stream().anyMatch(SearchKey::configured) ? " 和已配置的地图" : "")
                + "\n"
                + datum.label
                + " · 经度在前 · 点击查看格式与数据来源");
  }

  private void searchInfo() {
    ui.dialog()
        .setTitle("搜索与坐标")
        .setMessage(
            "当前坐标系为 "
                + datum.label
                + "。经度在前，纬度在后，用逗号或空格分隔。点首页坐标行可切换坐标系。\n\n"
                + "可在坐标前加「高德」「腾讯」「百度」或「WGS84」，例如「百度 116.410369,39.921337」。支持高德和百度标注、geo:"
                + " 链接及高德单地点分享。复制高德地点链接后，点「粘贴导入」再点「解析」。也可从系统分享菜单选定点。\n\n"
                + "输入时只匹配本机收藏。点搜索后，关键词和指定城市将发给系统、Photon、城镇地名服务和已配置密钥的地图，不附加手机定位。识别到城市时可能拆词补搜。\n\n"
                + "坐标和带坐标的标注在本机解析。高德短链会向高德查询链接指向的地点。请核对后再选用。\n\n"
                + "城镇地名使用 Open-Meteo / GeoNames（CC BY 4.0，免费接口限非商业用途）。右上角可管理高德、百度和腾讯的密钥。")
        .setNeutralButton(
            "地图署名",
            (d, w) -> {
              try {
                startActivity(
                    new Intent(
                        Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/copyright")));
              } catch (ActivityNotFoundException | SecurityException e) {
                Toast.makeText(this, "未找到可用浏览器", Toast.LENGTH_SHORT).show();
              }
            })
        .setPositiveButton("关闭", null)
        .show();
  }

  private void onKeysChanged() {
    client.cancel();
    setBusy(false);
    updateSource();
    showLocal();
  }

  private void submit() {
    if (busy) return;
    String query = input.getText().toString().trim();
    getSystemService(InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(), 0);
    input.clearFocus();
    if (favoritesOnly) return;
    if (query.length() < 2) {
      input.setError("请输入至少 2 个字符");
      return;
    }
    scroll.scrollTo(0, 0);
    results.removeAllViews();
    displayed = List.of();
    showingResults = false;
    searchPaused = false;
    resultWarning = "";
    clearHistory.setVisibility(View.GONE);
    heading.setText("正在搜索");
    description.setText("正在查找地点…");
    setBusy(true);
    client.search(
        query,
        city,
        datum,
        config().getString("photon_url", PlaceSearchClient.DEFAULT_ENDPOINT),
        keys,
        this::showMatches);
  }

  private void showMatches(List<PlaceResult> places, String warning, boolean complete) {
    setBusy(!complete);
    showingResults = true;
    resultWarning = warning;
    clearHistory.setVisibility(View.GONE);
    int count = displayed.size();
    if (count > 0 && places.size() >= count && places.subList(0, count).equals(displayed)) {
      // Additional providers append in delivery order. Keep the visible rows and touch targets.
      displayed = places;
      if (places.size() > count) appendRows(places.subList(count, places.size()), false);
    } else showPlaces(places, "搜索结果", false);
    String note =
        places.isEmpty()
            ? (warning.isEmpty() ? "试试先选城市，再搜地点名称" : warning)
            : "找到 "
                + places.size()
                + " 个地点"
                + (complete ? "" : " · 还在搜索")
                + (warning.isEmpty() ? "" : " · " + warning);
    description.setText(note);
  }

  private void setBusy(boolean value) {
    busy = value;
    progress.setVisibility(value ? View.VISIBLE : View.GONE);
    search.setEnabled(!value);
    search.setAlpha(value ? .45f : 1);
  }

  private void showLocal() {
    showingResults = false;
    searchPaused = false;
    resultWarning = "";
    scroll.scrollTo(0, 0);
    String query = input.getText().toString().trim();
    if (favoritesOnly || !query.isEmpty()) {
      List<PlaceResult> saved = PlaceLibrary.matching(savedFavorites, query);
      showPlaces(saved, favoritesOnly ? "我的收藏" : "匹配的收藏", true);
      clearHistory.setVisibility(View.GONE);
      description.setText(
          favoritesOnly
              ? "共 " + saved.size() + " 个地点 · 保存在本机"
              : query.toLowerCase(Locale.ROOT).contains("surl.amap.com/")
                  ? "点解析向高德查询分享地点，核对后再选用"
                  : query.contains("://") ? "点解析读取地图标注，不会自动更改选点" : "输入时只查收藏，点搜索后查询多个来源");
    } else {
      List<PlaceResult> recent = library.recent();
      showPlaces(recent, "最近选择", false);
      clearHistory.setVisibility(recent.isEmpty() ? View.GONE : View.VISIBLE);
      description.setText("可搜完整地址，也可以先选城市再搜地点名");
    }
  }

  private void showPlaces(List<PlaceResult> places, String label, boolean savedOnly) {
    displayed = places;
    results.removeAllViews();
    heading.setText(label);
    if (places.isEmpty()) {
      if (favoritesOnly) {
        if (input.getText().toString().isBlank()) empty("还没有收藏", "点右上角收藏当前位置，或在地图上选好位置后点收藏。");
        else empty("没有匹配的收藏", "试试其他名称或地址。");
      } else if (showingResults) {
        empty(resultWarning.isEmpty() ? "没有找到匹配地点" : "暂未取得地点", "检查城市和名称，也可以复制高德地点链接，点「粘贴导入」和「解析」。");
      } else if (!savedOnly) {
        empty("想去哪里？", "可搜索地点、输入经纬度，或从高德地图分享地点到定点。");
      }
      return;
    }
    appendRows(places, savedOnly);
  }

  private void appendRows(List<PlaceResult> places, boolean savedOnly) {
    List<PlaceResult> saved = savedOnly ? List.of() : savedFavorites;
    for (PlaceResult place : places) {
      LinearLayout row = new LinearLayout(this);
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setPadding(ui.dp(14), ui.dp(16), ui.dp(14), ui.dp(16));
      row.setBackground(ui.ripple(ui.surface, 20));
      row.setMinimumHeight(ui.dp(96));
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
      String origin = place.source().isEmpty() ? "" : place.source() + " · ";
      TextView point = ui.text(origin + datum.format(place.point()) + "  " + datum.label, 11);
      point.setTextColor(ui.muted);
      point.setPadding(0, ui.dp(6), 0, 0);
      body.addView(point);
      row.addView(body, new LinearLayout.LayoutParams(0, -2, 1));
      boolean pinned = savedOnly || PlaceLibrary.at(saved, place.point()) != null;
      Button edit = ui.button(savedOnly ? "编辑" : pinned ? "★" : "☆");
      edit.setTextColor(ui.accent);
      edit.setTextSize(savedOnly ? 13 : 23);
      edit.setPadding(0, 0, 0, 0);
      edit.setBackground(ui.ripple(ui.tint, 14));
      edit.setContentDescription((pinned ? "编辑收藏 " : "收藏 ") + place.name());
      edit.setOnClickListener(v -> favoriteDialog.show(datum, place));
      row.addView(edit, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(46)));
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
    library.remember(place);
    setResult(
        RESULT_OK,
        new Intent()
            .putExtra("lat", place.point().latitude())
            .putExtra("lon", place.point().longitude())
            .putExtra("name", place.name())
            .putExtra("address", place.address()));
    finish();
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    state.putString("query", input.getText().toString());
    state.putString("city", city);
    state.putBoolean("searchPaused", busy || searchPaused);
    state.putBoolean("showingResults", showingResults);
    if (showingResults) {
      state.putString("warning", resultWarning);
      state.putString("results", PlaceLibrary.encode(displayed));
    }
    super.onSaveInstanceState(state);
  }

  private void showPaused() {
    searchPaused = true;
    setBusy(false);
    clearHistory.setVisibility(View.GONE);
    heading.setText("搜索已暂停");
    description.setText(getString(R.string.search_resume, search.getText()));
  }

  @Override
  protected void onResume() {
    super.onResume();
    savedFavorites = library.favorites();
  }

  @Override
  protected void onPause() {
    client.cancel();
    if (busy) showPaused();
    super.onPause();
  }

  @Override
  public Object onRetainNonConfigurationInstance() {
    return favoriteDialog.retainDraft();
  }

  @Override
  protected void onDestroy() {
    favoriteDialog.close();
    client.close();
    super.onDestroy();
  }
}
