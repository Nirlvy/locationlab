package dev.nirlvy.locationlab;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.*;
import android.content.*;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import dev.nirlvy.locationlab.core.*;
import java.util.List;
import java.util.function.Predicate;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

@RunWith(RobolectricTestRunner.class)
@Config(
    sdk = {28, 35},
    qualifiers = "zh-rCN-w360dp-h740dp")
public class SearchScreenTest {
  static final String PLACE =
      "https://wb.amap.com/?p=B000A87E1F,40.023595,116.314179,西门,信息路48号,110000";
  static final String SHORT = "https://surl.amap.com/2xt7NCXR1q110";

  private static View find(View v, Predicate<View> match) {
    if (match.test(v)) return v;
    if (v instanceof ViewGroup g)
      for (int i = 0; i < g.getChildCount(); i++) {
        View child = find(g.getChildAt(i), match);
        if (child != null) return child;
      }
    return null;
  }

  private static View label(Window window, String text) {
    View found =
        find(
            window.getDecorView(), v -> v instanceof TextView t && text.contentEquals(t.getText()));
    assertNotNull(text, found);
    return found;
  }

  private static EditText field(Window window) {
    var input = (EditText) find(window.getDecorView(), v -> v instanceof EditText);
    assertNotNull(input);
    return input;
  }

  private static void idle() {
    shadowOf(Looper.getMainLooper()).idle();
  }

  private static AlertDialog dialog() {
    idle();
    var d = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(d);
    assertTrue(d.isShowing());
    return d;
  }

  private static void choose(String name) {
    ListView list = dialog().getListView();
    for (int i = 0; i < list.getCount(); i++) {
      if (list.getItemAtPosition(i).toString().startsWith(name)) {
        assertTrue(list.performItemClick(list.getChildAt(i), i, list.getItemIdAtPosition(i)));
        idle();
        return;
      }
    }
    fail("Missing " + name);
  }

  @Test
  public void existingHomeAcceptsRepeatedSharesButIgnoresLauncherAndUnrelatedContent()
      throws Exception {
    // Only the attached activity is needed to dispatch intents. MapLibre is native on the phone.
    try (var ctrl = Robolectric.buildActivity(MainActivity.class)) {
      var activity = ctrl.get();
      var target = shadowOf(activity);
      assertEquals(
          android.content.pm.ActivityInfo.LAUNCH_SINGLE_TOP,
          activity.getPackageManager().getActivityInfo(activity.getComponentName(), 0).launchMode);
      ctrl.newIntent(new Intent(Intent.ACTION_MAIN));
      ctrl.newIntent(new Intent(Intent.ACTION_SEND).setType("image/png"));
      ctrl.newIntent(
          new Intent(Intent.ACTION_SEND)
              .setType("text/plain")
              .addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
              .putExtra(Intent.EXTRA_TEXT, PLACE));
      assertNull(target.getNextStartedActivity());
      for (String text : java.util.List.of(PLACE, "上海市普陀区环球港")) {
        ctrl.newIntent(
            new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text));
        var intent = target.getNextStartedActivity();
        assertNotNull(intent);
        assertEquals(PlaceSearchActivity.class.getName(), intent.getComponent().getClassName());
        assertEquals(text, intent.getStringExtra(PlaceSearchActivity.SHARED_TEXT));
        assertFalse(intent.getBooleanExtra(PlaceSearchActivity.OPEN_FAVORITES, true));
        assertNull(target.getNextStartedActivity());
      }
      ctrl.newIntent(
          new Intent(Intent.ACTION_SEND)
              .setType("text/plain")
              .putExtra(Intent.EXTRA_TEXT, "a".repeat(MapLinks.MAX_INPUT + 1)));
      assertNull(target.getNextStartedActivity());
      assertNull(target.getNextStartedService());
    }
  }

  @Test
  public void shareNeedsExplicitParsingAndSelection() {
    var intent = new Intent().putExtra(PlaceSearchActivity.SHARED_TEXT, "高德地图：" + PLACE + " 查看详情");
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class, intent).setup()) {
      var activity = ctrl.get();
      var window = activity.getWindow();
      assertEquals(PLACE, field(window).getText().toString());
      label(window, "匹配的收藏");
      assertNull(shadowOf(activity).getResultIntent());
      label(window, "解析").performClick();
      label(window, "找到 1 个地点");
      assertNotNull(
          find(
              window.getDecorView(),
              v ->
                  v instanceof TextView t
                      && t.getText().toString().contains("116.314179, 40.023595")));
      assertNull(shadowOf(activity).getResultIntent());
      ((View) label(window, "西门").getParent().getParent()).performClick();
      var result = shadowOf(activity).getResultIntent();
      assertEquals(Activity.RESULT_OK, shadowOf(activity).getResultCode());
      assertEquals("西门", result.getStringExtra("name"));
      assertEquals("信息路48号", result.getStringExtra("address"));
      assertEquals(
          "116.314179, 40.023595",
          CoordinateSystem.GCJ02.format(
              new Coordinate(result.getDoubleExtra("lat", 0), result.getDoubleExtra("lon", 0))));
    }
  }

  @Test
  public void clipboardIsOnlyImportedByButtonAndRejectedLinksStayLocal() {
    var clip = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager.class);
    clip.setPrimaryClip(ClipData.newPlainText("高德", "高德地图 " + SHORT + "，点击查看"));
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var window = ctrl.get().getWindow();
      assertEquals("", field(window).getText().toString());
      label(window, "粘贴导入").performClick();
      assertEquals(SHORT, field(window).getText().toString());
      label(window, "点解析向高德查询分享地点，核对后再选用");
      assertNull(
          find(
              window.getDecorView(),
              v -> v instanceof TextView t && "外部地图搜".contentEquals(t.getText())));
      assertNull(shadowOf(ctrl.get()).getNextStartedActivity());
      field(window).setText("https://j.map.baidu.com/test");
      label(window, "解析").performClick();
      label(window, "百度短链通常只有地点编号，请粘贴百度经纬度或标注链接");
      field(window).setText("环球港");
      label(window, "搜索");
      label(window, "匹配的收藏");
    }
  }

  @Test
  public void singleSearchKeepsCityThroughRecreationAndKeyEditingCanBeCancelled() {
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var regions = ctrl.get().getResources().getStringArray(R.array.search_regions);
      assertEquals(337, regions.length);
      var places = PlaceTerms.regions(java.util.Arrays.asList(regions));
      assertEquals("环球港", PlaceTerms.of("上海市普陀区环球港", "", places).keyword());
      assertEquals("深圳湾科技生态园", PlaceTerms.of("广东省深圳市南山区深圳湾科技生态园", "", places).keyword());
      var window = ctrl.get().getWindow();
      label(window, "多源搜索");
      label(window, "管理密钥").performClick();
      assertEquals(3, dialog().getListView().getCount());
      choose("腾讯地点");
      var key = dialog();
      var input = field(key.getWindow());
      assertFalse(input.isSaveEnabled());
      input.setText("bad");
      key.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      assertNotNull(input.getError());
      key.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
      idle();
      label(window, "多源搜索");
      label(window, "全国 ▾").performClick();
      var city = dialog();
      field(city.getWindow()).setText("上海市");
      city.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      idle();
      label(window, "上海 ▾");
      field(window).setText("环球港");
      ctrl.recreate();
      window = ctrl.get().getWindow();
      label(window, "多源搜索");
      label(window, "上海 ▾");
      assertEquals("环球港", field(window).getText().toString());
    }
  }

  @Test
  public void upgradingFromASingleSourceCannotRedirectSearchOrEraseStoredKeys() {
    var prefs =
        RuntimeEnvironment.getApplication().getSharedPreferences("config", Context.MODE_PRIVATE);
    prefs
        .edit()
        .putString("search_source", "AMAP")
        .putString("amap_web_secret", "existing")
        .putString("tencent_web_secret", "other")
        .commit();
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var w = ctrl.get().getWindow();
      label(w, "多源搜索");
      assertFalse(prefs.contains("search_source"));
      for (String obsolete : java.util.List.of("高德 POI ▾", "免 Key 搜索 ▾", "多源搜索 ▾", "外部地图搜", "搜索来源"))
        assertNull(
            find(
                w.getDecorView(),
                v -> v instanceof TextView t && obsolete.contentEquals(t.getText())));
      label(w, "管理密钥").performClick();
      choose("高德 POI");
      var key = dialog();
      assertEquals("", field(key.getWindow()).getText().toString());
      key.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
      idle();
      assertFalse(prefs.contains("amap_web_secret"));
      assertEquals("other", prefs.getString("tencent_web_secret", ""));
      label(w, "多源搜索");
      assertNull(shadowOf(ctrl.get()).getNextStartedActivity());
    }
  }

  @Test
  public void importedPointCanBeSavedBeforeSelection() {
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var window = ctrl.get().getWindow();
      field(window).setText(PLACE);
      label(window, "解析").performClick();
      label(window, "☆").performClick();
      var save = dialog();
      field(save.getWindow()).setText("学校西门");
      save.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      idle();
      label(window, "★");
      ctrl.recreate();
      window = ctrl.get().getWindow();
      label(window, "★");
      field(window).setText("学校");
      label(window, "学校西门");
      assertNull(shadowOf(ctrl.get()).getResultIntent());
    }
  }

  private static void awaitPlace(Window window, String name) throws InterruptedException {
    long end = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
    while (System.nanoTime() < end) {
      shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
      if (find(
              window.getDecorView(),
              v ->
                  v instanceof TextView t
                      && !(v instanceof EditText)
                      && name.contentEquals(t.getText()))
          != null) return;
      if (find(
                  window.getDecorView(),
                  v -> v instanceof TextView t && "搜索结果".contentEquals(t.getText()))
              != null
          && find(
                  window.getDecorView(),
                  v -> v instanceof ProgressBar && v.getVisibility() == View.VISIBLE)
              == null) break;
      Thread.sleep(100);
    }
    var details = new StringBuilder();
    find(
        window.getDecorView(),
        v -> {
          if (v instanceof TextView t) details.append(t.getText()).append(" / ");
          return false;
        });
    fail("Missing " + name + " in " + details);
  }

  // Optional network check uses public landmarks only, with no configured keys or location.
  @Test
  @Config(sdk = 35)
  public void livePublicSearchAndImport() throws Exception {
    Assume.assumeTrue(Boolean.getBoolean("publicSearchSample"));
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var window = ctrl.get().getWindow();
      label(window, "多源搜索");
      field(window).setText("上海市普陀区环球港");
      label(window, "搜索").performClick();
      awaitPlace(window, "环球港购物中心");
      assertNull(shadowOf(ctrl.get()).getNextStartedActivity());
      label(window, "全国 ▾").performClick();
      var city = dialog();
      field(city.getWindow()).setText("嘉兴");
      city.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      idle();
      field(window).setText("乌镇");
      label(window, "搜索").performClick();
      awaitPlace(window, "乌镇");
      var first = label(window, "浙江 · 嘉兴市");
      awaitPlace(window, "乌镇镇");
      assertSame(first, label(window, "浙江 · 嘉兴市"));
      field(window).setText(SHORT);
      label(window, "解析").performClick();
      awaitPlace(window, "北京体育大学(西门)");
      assertNull(shadowOf(ctrl.get()).getResultIntent());
    }
  }

  @Test
  public void retiringCompatibilityKeepsThePointAndDoesNotStartASession() {
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var activity = ctrl.get();
      var config = activity.getSharedPreferences("config", Context.MODE_PRIVATE);
      config
          .edit()
          .putString("mode", "root_compat")
          .putLong("candidate_lat", 12345L)
          .putString("favorites", "kept")
          .apply();
      var previous = SessionStore.prefs(activity);
      previous
          .edit()
          .putString("mode", "root_compat")
          .putString("last_delivery_check", "old report")
          .apply();
      assertTrue(SessionStore.migrateSettings(activity));
      assertFalse(SessionStore.migrateSettings(activity));
      assertEquals("mock", config.getString("mode", ""));
      assertEquals(12345L, config.getLong("candidate_lat", 0));
      assertEquals("kept", config.getString("favorites", ""));
      assertFalse(previous.contains("last_delivery_check"));
      assertFalse(previous.contains("mode"));
      assertFalse(SessionStore.running());
      config.edit().putString("mode", "root").apply();
      assertFalse(SessionStore.migrateSettings(activity));
      assertEquals("root", config.getString("mode", ""));
    }
  }

  @Test
  public void okhttpCallTimeoutInternalCancelStillCompletesActiveBatchWhileUserCancelDropsIt() {
    var client = new PlaceSearchClient(RuntimeEnvironment.getApplication());
    var events = new java.util.ArrayList<String>();
    var batch =
        new PlaceSearchClient.Batch(
            java.util.EnumSet.of(PlaceSearchClient.Source.PHOTON),
            (places, warning, complete) -> events.add(complete + ":" + warning));
    org.robolectric.util.ReflectionHelpers.setField(client, "active", batch);
    okhttp3.Call canceledCall =
        okhttp3.OkHttpClient.class.isAssignableFrom(okhttp3.OkHttpClient.class)
            ? new okhttp3.OkHttpClient()
                .newCall(
                    new okhttp3.Request.Builder().url("https://example.invalid/").build())
            : null;
    canceledCall.cancel();
    assertTrue(canceledCall.isCanceled());
    var cb =
        client.callbackFor(
            batch,
            PlaceSearchClient.Source.PHOTON,
            "Photon",
            false,
            (places, error) ->
                org.robolectric.util.ReflectionHelpers.callInstanceMethod(
                    client,
                    "deliver",
                    org.robolectric.util.ReflectionHelpers.ClassParameter.from(
                        PlaceSearchClient.Batch.class, batch),
                    org.robolectric.util.ReflectionHelpers.ClassParameter.from(
                        PlaceSearchClient.Source.class, PlaceSearchClient.Source.PHOTON),
                    org.robolectric.util.ReflectionHelpers.ClassParameter.from(
                        java.util.List.class, places),
                    org.robolectric.util.ReflectionHelpers.ClassParameter.from(
                        String.class, error)));
    cb.onFailure(canceledCall, new java.io.IOException("timeout"));
    shadowOf(android.os.Looper.getMainLooper()).idle();
    assertEquals(1, events.size());
    assertTrue(events.get(0), events.get(0).startsWith("true:"));
    assertTrue(events.get(0), events.get(0).contains("超时"));

    // User cancellation invalidates active batch before late failure returns.
    events.clear();
    var second =
        new PlaceSearchClient.Batch(
            java.util.EnumSet.of(PlaceSearchClient.Source.PHOTON),
            (places, warning, complete) -> events.add(complete + ":" + warning));
    org.robolectric.util.ReflectionHelpers.setField(client, "active", second);
    var secondCb =
        client.callbackFor(
            second,
            PlaceSearchClient.Source.PHOTON,
            "Photon",
            false,
            (places, error) -> events.add("delivered"));
    client.cancel();
    secondCb.onFailure(canceledCall, new java.io.IOException("Canceled"));
    shadowOf(android.os.Looper.getMainLooper()).idle();
    assertTrue(events.isEmpty());
  }

  @Test
  public void legacyFusedUsesSystemSwitchOnlyForAnExistingSource() {
    var manager =
        RuntimeEnvironment.getApplication()
            .getSystemService(android.location.LocationManager.class);
    var shadow = shadowOf(manager);
    shadow.setLocationEnabled(true);
    shadow.setProviderEnabled("fused", false);
    assertFalse(manager.isProviderEnabled("fused"));
    assertEquals(
        android.os.Build.VERSION.SDK_INT < 31,
        dev.nirlvy.locationlab.access.LocationSources.canRequest(manager, "fused"));
    shadow.setLocationEnabled(false);
    assertFalse(dev.nirlvy.locationlab.access.LocationSources.canRequest(manager, "fused"));
  }

  @Test
  public void rootChoicesRequireFreshModuleEvenWithSavedSelection() {
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var activity = ctrl.get();
      var selected = new java.util.ArrayList<LocationMode>();
      var panel =
          new ModeDialog(
              activity,
              new dev.nirlvy.locationlab.access.UiKit(activity),
              LocationMode.ROOT,
              selected::add);
      var window = dialog().getWindow();
      var pure = (RadioButton) label(window, "仅 Root 模块 · 无需模拟位置授权");
      assertNull(
          find(
              window.getDecorView(),
              v -> v instanceof TextView t && t.getText().toString().contains("Root 兼容")));
      assertFalse(pure.isEnabled());
      assertFalse(pure.isChecked());
      var mock = label(window, "无 Root · 系统模拟");
      assertTrue(mock.isEnabled());
      long now = android.os.SystemClock.elapsedRealtime();
      SessionStore.modules.system(now, BuildConfig.VERSION_NAME, 1, false);
      panel.refresh();
      assertTrue(pure.isEnabled());
      SessionStore.modules.system(now, BuildConfig.VERSION_NAME, 0, false);
      pure.performClick();
      assertTrue(selected.isEmpty());
      mock.performClick();
      assertEquals(java.util.List.of(LocationMode.MOCK), selected);
    }
  }

  @Test
  public void debugOptInRestrictsDiagnosticsAndClearsReportsButPreservesSession() {
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var context = ctrl.get();
      var prefs = SessionStore.prefs(context);
      assertFalse(dev.nirlvy.locationlab.access.DebugOptions.enabled(context));
      assertEquals("", DebugReport.summary(context));
      SessionProvider.setDebug(context, true);
      prefs
          .edit()
          .putString("sdk_last_package", "private.app")
          .putLong("sdk_lat", 123456789L)
          .putString("mode", "mock")
          .putLong("lat", 987654321L)
          .putLong("hook_callbacks", 7)
          .apply();
      String report = DebugReport.summary(context);
      assertTrue(report.contains("应用回调 7"));
      assertFalse(report.contains("private.app"));
      assertFalse(report.contains("987654321"));
      assertFalse(report.contains("123456789"));
      SessionProvider.setDebug(context, false);
      assertFalse(prefs.contains("sdk_last_package"));
      assertFalse(prefs.contains("hook_callbacks"));
      assertEquals(987654321L, prefs.getLong("lat", 0));
      assertEquals("", DebugReport.summary(context));
    }
  }

  @Test
  @Config(qualifiers = "zh-rCN-w640dp-h320dp-land")
  public void smallLandscapeWindowCanScrollToTheResultAndItsSaveButton() {
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var activity = ctrl.get();
      var window = activity.getWindow();
      field(window).setText(PLACE);
      label(window, "解析").performClick();
      var ui = new dev.nirlvy.locationlab.access.UiKit(activity);
      var page = ((ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
      page.setPadding(0, ui.dp(24), 0, 0);
      int width = ui.dp(640), height = ui.dp(320);
      page.measure(
          View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
          View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
      page.layout(0, 0, width, height);
      var star = label(window, "☆");
      var viewport = (ScrollView) find(page, v -> v instanceof ScrollView);
      assertTrue(
          "visible height " + viewport.getHeight(), viewport.getHeight() >= star.getHeight());
      var rect = new android.graphics.Rect(0, 0, star.getWidth(), star.getHeight());
      star.requestRectangleOnScreen(rect, true);
      var visible = new android.graphics.Rect();
      assertTrue(star.getGlobalVisibleRect(visible));
      assertEquals(star.getHeight(), visible.height());
    }
  }

  @Test
  public void geoShareShowsDecodedNameBeforeExplicitSelection() {
    var intent =
        new Intent()
            .putExtra(PlaceSearchActivity.SHARED_TEXT, "geo:0,0?q=31.25%2C121.5(A%26B+%2B+C)");
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class, intent).setup()) {
      var window = ctrl.get().getWindow();
      label(window, "解析").performClick();
      label(window, "A&B + C");
      assertNull(shadowOf(ctrl.get()).getResultIntent());
      field(window).setText("geo:0,0?q=31,121&q=32,122");
      label(window, "解析").performClick();
      label(window, "请粘贴含有效经纬度的 geo 链接");
      assertNull(shadowOf(ctrl.get()).getResultIntent());
      assertNull(shadowOf(ctrl.get()).getNextStartedService());
    }
  }

  @Test
  public void recreationKeepsInterruptedSearchAndDoesNotMarkPartialRowsComplete() {
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var activity = ctrl.get();
      field(activity.getWindow()).setText("公园");
      // Deliver a single source's first batch without making a real network request.
      ReflectionHelpers.callInstanceMethod(
          activity,
          "showMatches",
          ClassParameter.from(
              List.class, List.of(new PlaceResult("滨江公园", "东门", new Coordinate(31, 121)))),
          ClassParameter.from(String.class, ""),
          ClassParameter.from(boolean.class, false));
      label(activity.getWindow(), "找到 1 个地点 · 还在搜索");
      ctrl.recreate();
      var window = ctrl.get().getWindow();
      label(window, "搜索已暂停");
      label(window, "滨江公园");
      assertTrue(label(window, "搜索").isEnabled());
      assertNull(shadowOf(ctrl.get()).getResultIntent());
      label(window, "☆").performClick();
      dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      idle();
      label(window, "★");
      label(window, "搜索已暂停");
      field(window).setText("滨江");
      label(window, "匹配的收藏");
      ctrl.recreate();
      label(ctrl.get().getWindow(), "匹配的收藏");
    }
  }

  @Test
  public void rotationRestoresTheUnconfirmedFavoriteWithoutSavingOrSelectingIt() {
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class).setup()) {
      var window = ctrl.get().getWindow();
      var prefs = ctrl.get().getSharedPreferences("config", Context.MODE_PRIVATE);
      var library = new PlaceLibrary(prefs);
      field(window).setText(PLACE);
      label(window, "解析").performClick();
      label(window, "☆").performClick();
      var oldEditor = dialog();
      var draft = field(oldEditor.getWindow());
      draft.setText("周末散步起点");
      draft.setSelection(2);
      ctrl.recreate();
      idle();
      var restored = dialog();
      assertNotSame(oldEditor, restored);
      assertFalse(oldEditor.isShowing());
      assertEquals("周末散步起点", field(restored.getWindow()).getText().toString());
      assertEquals(2, field(restored.getWindow()).getSelectionStart());
      assertTrue(library.favorites().isEmpty());
      assertTrue(library.recent().isEmpty());
      assertNull(shadowOf(ctrl.get()).getResultIntent());
      restored.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
      idle();
      ctrl.recreate();
      assertFalse(ShadowAlertDialog.getLatestAlertDialog().isShowing());
      label(ctrl.get().getWindow(), "☆");
      assertTrue(library.favorites().isEmpty());
    }
  }

  @Test
  public void changingAndRemovingAFavoriteNeverChangesRecentChoices() {
    var prefs =
        RuntimeEnvironment.getApplication().getSharedPreferences("config", Context.MODE_PRIVATE);
    var library = new PlaceLibrary(prefs);
    var poi = new PlaceResult("公园", "东门", new Coordinate(31.123456789, 121.987654321));
    library.remember(poi);
    library.saveFavorite(poi);
    var intent = new Intent().putExtra(PlaceSearchActivity.OPEN_FAVORITES, true);
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class, intent).setup()) {
      var window = ctrl.get().getWindow();
      field(window).setText("东门");
      label(window, "编辑").performClick();
      var edit = dialog();
      field(edit.getWindow()).setText("散步起点");
      ctrl.recreate();
      assertEquals(List.of(poi), library.favorites());
      dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      idle();
      ctrl.recreate();
      window = ctrl.get().getWindow();
      label(window, "散步起点");
      assertEquals(poi.point(), library.favorites().get(0).point());
      label(window, "编辑").performClick();
      dialog().getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
      var confirm = dialog();
      ctrl.recreate();
      idle();
      assertFalse(confirm.isShowing());
      assertEquals(1, library.favorites().size());
      window = ctrl.get().getWindow();
      label(window, "编辑").performClick();
      dialog().getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
      dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      idle();
      label(window, "没有匹配的收藏");
      assertTrue(library.favorites().isEmpty());
      assertEquals(List.of(poi), library.recent());
      assertNull(shadowOf(ctrl.get()).getResultIntent());
    }
  }

  @Test
  public void favoritesDoNotShowOnlineSearchControls() {
    var intent = new Intent().putExtra(PlaceSearchActivity.OPEN_FAVORITES, true);
    try (var ctrl = Robolectric.buildActivity(PlaceSearchActivity.class, intent).setup()) {
      var activity = ctrl.get();
      var window = activity.getWindow();
      assertNull(
          find(
              window.getDecorView(),
              v -> v instanceof TextView t && "外部地图搜".contentEquals(t.getText())));
      label(window, "＋ 收藏当前位置").performClick();
      assertEquals(PlaceSearchActivity.FAVORITE_CURRENT, shadowOf(activity).getResultCode());
    }
  }
}
