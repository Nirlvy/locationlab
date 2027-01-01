package dev.nirlvy.locationlab;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import dev.nirlvy.locationlab.access.AccessChecks;
import dev.nirlvy.locationlab.access.AccessDialog;
import dev.nirlvy.locationlab.access.DebugOptions;
import dev.nirlvy.locationlab.access.UiKit;
import dev.nirlvy.locationlab.core.*;
import dev.nirlvy.locationlab.probe.ProbeActivity;
import java.util.*;

public final class MainActivity extends Activity {
  private final Handler handler = new Handler(Looper.getMainLooper());
  private Coordinate candidate;
  private CoordinateSystem datum;
  private Coordinate namedPoint;
  private String placeName = "地图选点", placeAddress = "";
  private TextView placeTitle, placeDetail;
  private UiKit ui;
  private LocationMode mode = LocationMode.MOCK;
  private FrameLayout mapHost;
  private TextView coordinates, status, mapNotice, permissionSummary, targetSummary;
  private AccessDialog accessDialog;
  private Button start, stop, modeButton, currentLocation, favorite, libraryButton;
  private Button scopeSetting;
  private CheckBox isolateSetting, wifiIsolationSetting;
  private ModeDialog modeDialog;
  private PlaceLibrary library;
  private FavoriteDialog favoriteDialog;
  private List<PlaceResult> favorites = List.of();
  private CurrentLocationFinder currentFinder;
  private boolean pendingCurrentPermission, locateOnResume, saveAfterLocate;
  private boolean awaitingCleanup;
  private org.maplibre.android.maps.MapView libreView;
  private org.maplibre.android.maps.MapLibreMap libreMap;
  private boolean cameraMove = false, creating = true, resumed = false, cameraInitialized = false;
  private int background, foreground, muted, accent, onAccent;
  private final Runnable refresh =
      new Runnable() {
        public void run() {
          renderStatus();
          long wait = SessionStore.rootWaitMillis(MainActivity.this);
          handler.postDelayed(this, wait > 0 ? Math.min(1000, wait) : 1600);
        }
      };

  private SharedPreferences config() {
    return getSharedPreferences("config", MODE_PRIVATE);
  }

  private int dp(float n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private TextView text(String value, int size) {
    return ui.text(value, size);
  }

  private GradientDrawable shape(int color, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radius));
    return d;
  }

  private Button button(String value) {
    return ui.button(value);
  }

  private LinearLayout column() {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  @Override
  public void onCreate(Bundle saved) {
    super.onCreate(saved);
    currentFinder = new CurrentLocationFinder(this);
    library = new PlaceLibrary(config());
    datum = CoordinateSystem.selected(config().getString("coordinate_system", ""));
    favorites = library.favorites();
    ui = new UiKit(this);
    favoriteDialog =
        new FavoriteDialog(
            this,
            ui,
            library,
            () -> {
              favorites = library.favorites();
              renderStatus();
            });
    background = ui.background;
    foreground = ui.foreground;
    muted = ui.muted;
    accent = ui.accent;
    onAccent = ui.dark ? Color.parseColor("#10213C") : Color.WHITE;
    candidate =
        new Coordinate(
            Double.longBitsToDouble(
                config().getLong("candidate_lat", Double.doubleToLongBits(31.237))),
            Double.longBitsToDouble(
                config().getLong("candidate_lon", Double.doubleToLongBits(121.487))));
    namedPoint = candidate;
    placeName = config().getString("candidate_name", "地图选点");
    placeAddress = config().getString("candidate_address", "");
    if (!SessionStore.running() && SessionStore.migrateSettings(this))
      toast("旧模式已移除，已切换为无 Root。点击开始定位后生效。");
    mode =
        LocationMode.preference(
            (SessionStore.running() ? SessionStore.prefs(this) : config()).getString("mode", ""));
    accessDialog =
        new AccessDialog(this, true, () -> mode.usesMock, this::moduleInfo, this::openTarget);
    buildHome();
    createMap(saved);
    creating = false;
    renderStatus();
    favoriteDialog.restoreDraft(datum);
    if (saved == null) handleSharedPlace(getIntent());
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    handleSharedPlace(intent);
  }

  private void handleSharedPlace(Intent intent) {
    if (Intent.ACTION_SEND.equals(intent.getAction())
        && "text/plain".equals(intent.getType())
        && (intent.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) {
      CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
      if (shared != null && shared.length() > 0 && shared.length() <= MapLinks.MAX_INPUT) {
        openSearch(false, shared.toString());
      } else toast("请分享单个地点的文字链接");
    }
  }

  private void buildHome() {
    LinearLayout root = column();
    root.setBackgroundColor(background);
    setContentView(root);
    ui.window(this, root, false);
    LinearLayout toolbar = new LinearLayout(this);
    toolbar.setGravity(Gravity.CENTER_VERTICAL);
    toolbar.setPadding(dp(22), dp(8), dp(18), dp(8));
    LinearLayout titles = column();
    TextView title = text("栖点", 29);
    ui.medium(title);
    titles.addView(title);
    TextView subtitle = text("地图定位 · 使用说明 ›", 11);
    subtitle.setTextColor(muted);
    subtitle.setPadding(0, dp(5), 0, 0);
    subtitle.setOnClickListener(v -> privacyInfo());
    titles.addView(subtitle);
    toolbar.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
    libraryButton = button("收藏夹");
    libraryButton.setTextColor(accent);
    libraryButton.setBackground(ui.ripple(ui.tint, 16));
    libraryButton.setOnClickListener(v -> openSearch(true));
    toolbar.addView(libraryButton, new LinearLayout.LayoutParams(-2, dp(44)));
    root.addView(toolbar, new LinearLayout.LayoutParams(-1, dp(76)));

    LinearLayout searchBox = new LinearLayout(this);
    searchBox.setGravity(Gravity.CENTER_VERTICAL);
    searchBox.setPadding(dp(16), 0, dp(16), 0);
    searchBox.setBackground(ui.ripple(ui.surface, 19));
    ImageView searchIcon = new ImageView(this);
    searchIcon.setImageDrawable(ui.glyph("search", muted));
    searchBox.addView(searchIcon, new LinearLayout.LayoutParams(dp(22), dp(22)));
    TextView hint = text("搜索目的地、地址", 15);
    hint.setTextColor(muted);
    hint.setPadding(dp(12), 0, 0, 0);
    searchBox.addView(hint, new LinearLayout.LayoutParams(0, -2, 1));
    TextView arrow = text("›", 24);
    arrow.setTextColor(muted);
    searchBox.addView(arrow);
    searchBox.setFocusable(true);
    searchBox.setContentDescription("搜索目的地");
    searchBox.setOnClickListener(v -> openSearch(false));
    LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(-1, dp(54));
    searchParams.setMargins(dp(16), dp(2), dp(16), 0);
    root.addView(searchBox, searchParams);
    permissionSummary = text("", 11);
    permissionSummary.setTextColor(muted);
    permissionSummary.setGravity(Gravity.CENTER_VERTICAL);
    permissionSummary.setPadding(dp(22), 0, dp(6), 0);
    permissionSummary.setMinHeight(dp(40));
    permissionSummary.setOnClickListener(v -> accessDialog.show());
    LinearLayout checks = new LinearLayout(this);
    checks.setGravity(Gravity.CENTER_VERTICAL);
    checks.setPadding(0, 0, dp(12), 0);
    checks.addView(permissionSummary, new LinearLayout.LayoutParams(0, -2, 1));
    Button settings = button("设置");
    settings.setTextColor(accent);
    settings.setTextSize(13);
    settings.setPadding(dp(14), 0, dp(14), 0);
    settings.setBackground(ui.ripple(Color.TRANSPARENT, 14));
    settings.setOnClickListener(v -> showSettings());
    checks.addView(settings);
    root.addView(checks);

    mapHost = new FrameLayout(this);
    mapHost.setBackground(shape(ui.surface, 28));
    mapHost.setClipToOutline(true);
    LinearLayout.LayoutParams mapParams = new LinearLayout.LayoutParams(-1, 0, 1);
    mapParams.setMargins(dp(12), 0, dp(12), 0);
    root.addView(mapHost, mapParams);

    ScrollView bottomScroll =
        new ScrollView(this) {
          @Override
          protected void onMeasure(int width, int height) {
            int cap = (int) (getResources().getDisplayMetrics().heightPixels * .45);
            super.onMeasure(
                width,
                MeasureSpec.makeMeasureSpec(
                    Math.min(cap, MeasureSpec.getSize(height)), MeasureSpec.AT_MOST));
          }
        };
    bottomScroll.setBackground(shape(ui.surface, 28));
    bottomScroll.setClipToOutline(true);
    bottomScroll.setVerticalScrollBarEnabled(false);
    LinearLayout.LayoutParams bottomParams = new LinearLayout.LayoutParams(-1, -2);
    bottomParams.setMargins(dp(12), dp(12), dp(12), dp(8));
    root.addView(bottomScroll, bottomParams);
    LinearLayout bottom = column();
    bottom.setPadding(dp(18), dp(10), dp(18), dp(16));
    bottomScroll.addView(bottom);
    LinearLayout row = new LinearLayout(this);
    row.setGravity(Gravity.CENTER_VERTICAL);
    TextView selected = text("已选位置", 12);
    selected.setTextColor(muted);
    row.addView(selected, new LinearLayout.LayoutParams(0, -2, 1));
    favorite = button("收藏");
    favorite.setTextSize(13);
    favorite.setTextColor(accent);
    favorite.setBackground(ui.ripple(ui.surface, 14));
    favorite.setPadding(dp(8), 0, dp(8), 0);
    favorite.setOnClickListener(v -> editFavorite());
    LinearLayout.LayoutParams favoriteParams = new LinearLayout.LayoutParams(-2, dp(44));
    favoriteParams.rightMargin = dp(4);
    row.addView(favorite, favoriteParams);
    modeButton = button("");
    modeButton.setTextSize(12);
    modeButton.setOnClickListener(v -> chooseMode());
    row.addView(modeButton, new LinearLayout.LayoutParams(-2, dp(44)));
    bottom.addView(row);
    placeTitle = text("地图选点", 21);
    ui.medium(placeTitle);
    placeTitle.setMaxLines(2);
    placeTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
    placeTitle.setPadding(0, dp(8), 0, dp(4));
    bottom.addView(placeTitle);
    placeDetail = text("", 12);
    placeDetail.setTextColor(muted);
    placeDetail.setMaxLines(2);
    placeDetail.setEllipsize(android.text.TextUtils.TruncateAt.END);
    bottom.addView(placeDetail);
    LinearLayout coordinateRow = new LinearLayout(this);
    coordinateRow.setGravity(Gravity.CENTER_VERTICAL);
    coordinates = text("", 12);
    coordinates.setTextColor(accent);
    coordinates.setGravity(Gravity.CENTER_VERTICAL);
    coordinates.setMinHeight(dp(44));
    coordinates.setFocusable(true);
    coordinates.setOnClickListener(v -> chooseCoordinates());
    coordinates.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    coordinateRow.addView(coordinates, new LinearLayout.LayoutParams(0, -2, 1));
    Button edit = button("编辑");
    edit.setTextColor(accent);
    edit.setTextSize(12);
    edit.setBackground(ui.ripple(ui.surface, 12));
    edit.setContentDescription("编辑坐标");
    edit.setOnClickListener(v -> editCoordinates());
    coordinateRow.addView(edit, new LinearLayout.LayoutParams(dp(56), dp(44)));
    bottom.addView(coordinateRow);
    targetSummary = text("", 11);
    targetSummary.setTextColor(accent);
    targetSummary.setGravity(Gravity.CENTER_VERTICAL);
    targetSummary.setMinHeight(dp(44));
    targetSummary.setOnClickListener(
        v -> {
          if (mode.usesMock && SessionStore.active(this)) PositionCheck.show(this, ui);
          else chooseMode();
        });
    bottom.addView(targetSummary);
    status = text("", 12);
    status.setTextColor(muted);
    status.setMinLines(1);
    status.setPadding(0, dp(4), 0, dp(12));
    bottom.addView(status);
    LinearLayout actions = new LinearLayout(this);
    start = button("开始定位");
    start.setBackground(ui.ripple(accent, 18));
    start.setTextColor(onAccent);
    start.setOnClickListener(v -> startLocation());
    actions.addView(start, new LinearLayout.LayoutParams(0, dp(52), 1));
    stop = button("停止");
    stop.setPadding(dp(6), 0, dp(6), 0);
    stop.setOnClickListener(v -> stopSession());
    LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(dp(82), dp(52));
    stopParams.leftMargin = dp(10);
    actions.addView(stop, stopParams);
    bottom.addView(actions);
  }

  private void openSearch(boolean showFavorites) {
    openSearch(showFavorites, null);
  }

  private void openSearch(boolean showFavorites, String shared) {
    cancelCurrentLocation();
    Intent intent =
        new Intent(this, PlaceSearchActivity.class)
            .putExtra(PlaceSearchActivity.OPEN_FAVORITES, showFavorites);
    if (shared != null) intent.putExtra(PlaceSearchActivity.SHARED_TEXT, shared);
    startActivityForResult(intent, 1001);
  }

  private void editFavorite() {
    if (currentFinder.isRunning()) {
      toast("正在获取当前位置，定位完成后再收藏");
      return;
    }
    favoriteDialog.show(datum, new PlaceResult(placeName, placeAddress, candidate));
  }

  private void stopSession() {
    awaitingCleanup = true;
    SessionStore.stop(this, "");
    GoogleMockController.get(this).cancelWrites();
    try {
      if (startService(LocationSessionService.stopIntent(this)) == null)
        throw new IllegalStateException();
    } catch (Exception e) {
      stopService(new Intent(this, LocationSessionService.class));
      SessionStore.prefs(this).edit().putString("error", "会话已停止；请重新打开应用检查模拟资源清理").apply();
    }
    handler.postDelayed(this::renderStatus, 200);
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request == DebugReport.EXPORT) {
      if (result == RESULT_OK && data != null && data.getData() != null)
        DebugReport.save(this, data.getData());
      return;
    }
    if (request == AccessChecks.MOCK_SETTINGS_REQUEST) {
      if (!AccessChecks.mockAllowed(this) && !isFinishing()) AccessChecks.mockHelp(this);
      return;
    }
    if (request != 1001) return;
    if (result == PlaceSearchActivity.FAVORITE_CURRENT) {
      saveAfterLocate = true;
      locateOnResume = true;
      return;
    }
    if (result != RESULT_OK || data == null) return;
    try {
      candidate =
          new Coordinate(
              data.getDoubleExtra("lat", Double.NaN), data.getDoubleExtra("lon", Double.NaN));
      namedPoint = candidate;
      placeName = data.getStringExtra("name");
      placeAddress = data.getStringExtra("address");
      if (placeName == null || placeName.isBlank()) placeName = "地图选点";
      if (placeAddress == null) placeAddress = "";
      cameraInitialized = false;
      moveCamera();
      renderStatus();
      toast(SessionStore.running() ? "已选中地点，点击更新定位后生效" : "已选中地点，点击开始定位即可使用");
    } catch (IllegalArgumentException e) {
      toast("搜索结果坐标无效，请重新选择");
    }
  }

  private void createMap(Bundle state) {
    mapNotice = text("正在加载地图…", 12);
    mapNotice.setTextColor(muted);
    mapNotice.setPadding(dp(12), dp(8), dp(12), dp(8));
    mapNotice.setBackground(shape(ui.surface, 14));
    showLibre(state);
    View pin =
        new View(this) {
          private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

          @Override
          protected void onDraw(Canvas c) {
            float x = getWidth() / 2f, y = getHeight() / 2f;
            paint.setColor(ui.surface);
            paint.setStyle(Paint.Style.FILL);
            c.drawCircle(x, y, dp(11), paint);
            paint.setColor(accent);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2.5f));
            c.drawCircle(x, y, dp(8), paint);
            c.drawLine(x - dp(16), y, x - dp(10), y, paint);
            c.drawLine(x + dp(10), y, x + dp(16), y, paint);
            c.drawLine(x, y - dp(16), x, y - dp(10), paint);
            c.drawLine(x, y + dp(10), x, y + dp(16), paint);
            paint.setStyle(Paint.Style.FILL);
            c.drawCircle(x, y, dp(2), paint);
          }
        };
    pin.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    FrameLayout.LayoutParams marker = new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER);
    mapHost.addView(pin, marker);
    FrameLayout.LayoutParams notice =
        new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
    notice.topMargin = dp(12);
    mapHost.addView(mapNotice, notice);
    currentLocation = button("◎ 当前位置");
    currentLocation.setTextColor(accent);
    currentLocation.setBackground(ui.ripple(ui.surface, 18));
    currentLocation.setElevation(dp(3));
    currentLocation.setContentDescription("获取当前位置并移动地图；获取过程中再次点击可取消");
    currentLocation.setOnClickListener(
        v -> {
          saveAfterLocate = false;
          locateCurrent();
        });
    FrameLayout.LayoutParams locateParams =
        new FrameLayout.LayoutParams(dp(120), dp(48), Gravity.BOTTOM | Gravity.END);
    locateParams.rightMargin = dp(12);
    locateParams.bottomMargin = dp(28);
    mapHost.addView(currentLocation, locateParams);
  }

  private void showLibre(Bundle saved) {
    org.maplibre.android.MapLibre.getInstance(this);
    libreView = new org.maplibre.android.maps.MapView(this);
    mapHost.addView(libreView, new FrameLayout.LayoutParams(-1, -1));
    libreView.onCreate(saved);
    libreView.addOnDidFailLoadingMapListener(
        error -> {
          mapNotice.setText("地图未载入，可重试或直接输入坐标");
          mapNotice.setVisibility(View.VISIBLE);
          mapNotice.setOnClickListener(v -> loadLibreStyle());
        });
    libreView.getMapAsync(
        map -> {
          libreMap = map;
          map.getUiSettings().setAttributionEnabled(true);
          loadLibreStyle();
          map.addOnCameraMoveStartedListener(
              reason -> {
                if (reason
                    == org.maplibre.android.maps.MapLibreMap.OnCameraMoveStartedListener
                        .REASON_API_GESTURE) cancelCurrentLocation();
              });
          map.addOnCameraIdleListener(
              () -> {
                if (!cameraMove && map.getCameraPosition().target != null) {
                  var p = map.getCameraPosition().target;
                  candidate = Coordinate.fromMap(p.getLatitude(), p.getLongitude());
                  renderStatus();
                }
                cameraMove = false;
              });
          map.addOnMapClickListener(
              p -> {
                cancelCurrentLocation();
                candidate = Coordinate.fromMap(p.getLatitude(), p.getLongitude());
                moveCamera();
                renderStatus();
                return true;
              });
          moveCamera();
        });
  }

  private void loadLibreStyle() {
    if (libreMap != null) {
      mapNotice.setText("正在加载地图…");
      libreMap.setStyle(
          "https://tiles.openfreemap.org/styles/" + (ui.dark ? "dark" : "bright"),
          s -> mapNotice.setVisibility(View.GONE));
    }
  }

  private void moveCamera() {
    cameraMove = true;
    if (libreMap != null) {
      double zoom = libreMap.getCameraPosition().zoom;
      libreMap.moveCamera(
          org.maplibre.android.camera.CameraUpdateFactory.newLatLngZoom(
              new org.maplibre.android.geometry.LatLng(candidate.latitude(), candidate.longitude()),
              cameraInitialized ? zoom : 15));
    }
    if (libreMap != null) cameraInitialized = true;
  }

  private void locateCurrent() {
    if (currentFinder.isRunning()) {
      cancelCurrentLocation();
      toast("已取消获取当前位置");
      return;
    }
    var p = SessionStore.prefs(this);
    if ((SessionStore.running() && LocationMode.preference(p.getString("mode", "")).usesMock)
        || SessionStore.needsCleanup(this)) {
      toast("请先停止模拟并完成清理，再获取当前位置");
      return;
    }
    var permissions = AccessChecks.read(this);
    if (!permissions.precise()) {
      pendingCurrentPermission =
          !AccessChecks.needsSettings(this, android.Manifest.permission.ACCESS_FINE_LOCATION);
      if (!pendingCurrentPermission) toast("请允许精确位置，返回后再点当前位置");
      AccessChecks.requestLocation(this);
      return;
    }
    if (!permissions.locationEnabled()) {
      ui.dialog()
          .setTitle("打开系统定位")
          .setMessage("打开系统定位后，返回地图点击当前位置。")
          .setPositiveButton(
              "定位设置",
              (d, w) ->
                  AccessChecks.open(this, new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)))
          .setNegativeButton("取消", null)
          .show();
      return;
    }
    currentLocation.setText("获取中…");
    currentLocation.setContentDescription("取消获取当前位置");
    currentFinder.start(
        new CurrentLocationFinder.Callback() {
          @Override
          public void onLocation(Coordinate point, float accuracy) {
            resetCurrentButton();
            if (saveAfterLocate) {
              saveAfterLocate = false;
              // Saving a bookmark must not move the map, request tiles for this fix, or
              // overwrite the previous selection if the user cancels the name dialog.
              favoriteDialog.show(datum, new PlaceResult("当前位置", "", point));
              return;
            }
            candidate = point;
            namedPoint = point;
            placeName = "当前位置";
            placeAddress = "";
            // Show a useful street-level view even if the previous camera showed the whole world.
            cameraInitialized = false;
            moveCamera();
            renderStatus();
            toast(String.format(Locale.ROOT, "已定位到当前位置 · 精度约 %.0f 米", accuracy));
          }

          @Override
          public void onFailure(String message) {
            resetCurrentButton();
            saveAfterLocate = false;
            toast(message);
          }
        });
  }

  private void cancelCurrentLocation() {
    if (currentFinder != null) currentFinder.cancel();
    if (currentLocation != null) resetCurrentButton();
  }

  private void resetCurrentButton() {
    currentLocation.setText("◎ 当前位置");
    currentLocation.setContentDescription("获取当前位置并移动地图，获取过程中再次点击可取消");
  }

  private String format(Coordinate p) {
    return datum.format(p);
  }

  private void renderStatus() {
    if (creating) return;
    var access = AccessChecks.read(this);
    boolean ready = access.ready(mode.usesMock);
    permissionSummary.setText(
        ready
            ? "权限已就绪  ·  检查权限与运行状态  ›"
            : "需要设置  ·  " + AccessChecks.summary(access, mode.usesMock) + "  ›");
    permissionSummary.setTextColor(ready ? muted : accent);
    accessDialog.refresh();
    if (modeDialog != null) modeDialog.refresh();
    var p = SessionStore.prefs(this);
    var connection = SessionStore.currentConnection();
    boolean systemConnected = connection.state() == RootAvailability.State.SYSTEM;
    boolean active = SessionStore.active(this);
    var scope = active ? SessionStore.audience : RootTestScope.selected(this);
    boolean limited = mode.usesModule && scope.restricted();
    boolean moduleMissing = !connection.allows(mode) || (limited && !systemConnected);
    targetSummary.setVisibility(
        active && mode.usesMock || mode.usesModule ? View.VISIBLE : View.GONE);
    targetSummary.setText(
        active && mode.usesMock
            ? "核对模拟位置  ›"
            : limited
                ? "仅测试 " + scope.pkg() + "  ›"
                : moduleMissing
                    ? "查看兼容状态或切换模式  ›"
                    : systemConnected ? "系统框架已连接 · 未限定应用  ›" : "仅应用模块已连接 · 查看作用范围  ›");
    boolean stalled = !active && SessionStore.running();
    var google = GoogleMockController.get(this);
    boolean googlePending = google.needsCleanup();
    boolean systemPending = !p.getStringSet("owned", Set.of()).isEmpty();
    long rootWait = SessionStore.rootWaitMillis(this);
    if (scopeSetting != null) scopeSetting.setEnabled(!SessionStore.running() && rootWait == 0);
    if (isolateSetting != null) isolateSetting.setEnabled(!SessionStore.running());
    if (wifiIsolationSetting != null) wifiIsolationSetting.setEnabled(!SessionStore.running());
    boolean pending = !active && !stalled && (systemPending || googlePending || rootWait > 0);
    boolean cleaning =
        pending
            && !systemPending
            && (google.cleanupInProgress() || (rootWait > 0 && !googlePending));
    if (pending) awaitingCleanup = true;
    else if (awaitingCleanup && !stalled) {
      if (!active && p.getString("error", "").isBlank())
        toast(mode.usesMock ? "已停止，模拟通道已清理" : "已停止定位会话");
      awaitingCleanup = false;
    }
    targetSummary.setEnabled(!pending);
    boolean dirty = active && !candidate.near(SessionStore.point(this));
    if (!candidate.near(namedPoint)) {
      placeName = "地图选点";
      placeAddress = "";
      namedPoint = candidate;
    }
    PlaceResult saved = PlaceLibrary.at(favorites, candidate);
    libraryButton.setText(favorites.isEmpty() ? "收藏夹" : "收藏夹 · " + favorites.size());
    favorite.setText(saved == null ? "☆ 收藏" : "★ 已收藏");
    favorite.setContentDescription(saved == null ? "收藏已选位置" : "编辑或移除收藏");
    placeTitle.setText(saved == null ? placeName : saved.name());
    placeDetail.setText(placeAddress);
    placeDetail.setVisibility(placeAddress.isBlank() ? View.GONE : View.VISIBLE);
    saveCandidate();
    String position = format(candidate) + "  " + datum.label + " ▾";
    coordinates.setText(position);
    coordinates.setContentDescription("切换坐标系，当前为" + datum.label + "，经度、纬度 " + format(candidate));
    modeButton.setText(
        moduleMissing
            ? "Root 不可用 ▾"
            : switch (mode) {
              case ROOT -> "仅 Root 模块 ▾";
              case MOCK -> "无 Root 模式 ▾";
            });
    modeButton.setEnabled(!active && !stalled && !pending);
    modeButton.setAlpha(modeButton.isEnabled() ? 1f : .65f);
    if (rootWait > 0) start.setText(getString(R.string.root_wait_seconds, (rootWait + 999) / 1000));
    else if (pending) start.setText("等待清理");
    else if (stalled) start.setText("等待恢复");
    else if (!active) start.setText("开始定位");
    else start.setText(dirty ? "更新定位" : mode == LocationMode.ROOT ? "会话已开启" : "定位已开启");
    start.setEnabled(!moduleMissing && !stalled && !pending && (!active || dirty));
    start.setAlpha(start.isEnabled() ? 1f : .6f);
    stop.setText(cleaning ? "清理中" : "停止");
    stop.setTextColor(pending && !cleaning ? accent : foreground);
    stop.setContentDescription(pending && !cleaning ? "停止并重试清理" : stop.getText());
    stop.setEnabled(active || stalled || (pending && !cleaning));
    stop.setAlpha(stop.isEnabled() ? 1f : .45f);
    String message;
    if (stalled) message = "定位更新中断，请检查后台运行权限，或点停止后重试";
    else if (active && moduleMissing)
      message =
          connection.state().ready() ? "限定测试需要系统模块" : SessionStore.moduleIssue(connection.state());
    else if (active && dirty) {
      message = "新位置待应用 · 运行中：" + format(SessionStore.point(this));
      if (mode.usesModule)
        message +=
            "\n"
                + (connection.periodic() && !DebugOptions.enabled(this)
                    ? SessionStore.rootReceipt()
                    : SessionStore.rootProgress(p, connection));
    } else if (active && mode == LocationMode.ROOT) {
      message =
          connection.periodic() && !DebugOptions.enabled(this)
              ? SessionStore.rootReceipt()
              : SessionStore.rootStatus(p, connection, false);
    } else if (active) {
      String warning = p.getString("provider_warning", "");
      message = "正在模拟位置" + (warning.isBlank() ? " · 可随时停止" : "\n" + warning);
      if (p.getBoolean("provider_retryable", false)) message += "\n可在「核对模拟位置」中重试";
      if (SessionStore.longestGap() > 3500) message += "\n检测到定位停更，请检查后台耗电设置";
    } else if (systemPending || googlePending) {
      if (systemPending) {
        message = p.getString("error", "");
        if (message.isBlank()) message = "模拟通道待清理，请保留模拟位置授权并点停止";
        if (googlePending) message += "\n" + google.status();
      } else message = google.status();
    } else if (rootWait > 0) {
      message = "已停止，等待上次 Root 会话到期";
    } else if (moduleMissing && !connection.state().ready()) {
      message = SessionStore.moduleIssue(connection.state()) + "。可切换到无 Root 模式";
    } else if (limited && !systemConnected) {
      message = "限定测试范围需要连接系统模块。可在设置中查看 Root 测试范围。";
    } else if (mode == LocationMode.ROOT && p.getString("error", "").isBlank()) {
      message = connection.periodic() ? "定时接口已连接，启动后核对受理状态" : "依赖定位源更新 · 无需模拟位置授权";
    } else
      message = p.getString("error", "").isBlank() ? "拖动地图或搜索地点，准备好后开始" : p.getString("error", "");
    if (active && mode.usesMock) {
      String warning = google.runningWarning();
      if (!warning.isEmpty()) message += "\n" + warning;
    }
    status.setText(message);
  }

  private void chooseMode() {
    if (!SessionStore.running() && SessionStore.needsCleanup(this)) {
      renderStatus();
      return;
    }
    if (modeDialog != null) modeDialog.dismiss();
    modeDialog =
        new ModeDialog(
            this,
            ui,
            mode,
            selection -> {
              if (selection != mode) SessionStore.prefs(this).edit().remove("error").apply();
              mode = selection;
              config().edit().putString("mode", mode.id).apply();
              renderStatus();
            });
  }

  private void chooseCoordinates() {
    cancelCurrentLocation();
    ui.dialog()
        .setTitle("显示与输入坐标系")
        .setSingleChoiceItems(
            new String[] {"GCJ-02 · 高德、腾讯（默认）", "WGS84 · GPS 原始坐标", "BD-09 · 百度地图经纬度"},
            datum.ordinal(),
            (dialog, index) -> {
              datum = CoordinateSystem.values()[index];
              config().edit().putString("coordinate_system", datum.name()).apply();
              renderStatus();
              dialog.dismiss();
            })
        .setNegativeButton("取消", null)
        .show();
  }

  private void editCoordinates() {
    cancelCurrentLocation();
    LinearLayout panel = column();
    panel.setPadding(dp(20), dp(8), dp(20), 0);
    EditText lat = new EditText(this), lon = new EditText(this);
    lat.setHint("纬度（-90 ～ 90）");
    lon.setHint("经度（-180 ～ 180）");
    for (EditText e : new EditText[] {lon, lat}) {
      TextView fieldLabel = ui.text(e == lat ? "纬度" : "经度", 12);
      fieldLabel.setTextColor(ui.muted);
      fieldLabel.setPadding(0, 0, 0, dp(6));
      panel.addView(fieldLabel);
      e.setInputType(
          InputType.TYPE_CLASS_NUMBER
              | InputType.TYPE_NUMBER_FLAG_DECIMAL
              | InputType.TYPE_NUMBER_FLAG_SIGNED);
      ui.input(e);
      LinearLayout.LayoutParams field = new LinearLayout.LayoutParams(-1, ui.dp(52));
      field.bottomMargin = ui.dp(12);
      panel.addView(e, field);
    }
    Coordinate original = candidate;
    Coordinate shown = datum.display(original);
    String originalLat = String.format(Locale.ROOT, "%.6f", shown.latitude());
    String originalLon = String.format(Locale.ROOT, "%.6f", shown.longitude());
    lon.setText(originalLon);
    lat.setText(originalLat);
    TextView note =
        ui.text(
            switch (datum) {
              case GCJ02 -> "高德、腾讯地图常用坐标。系统输出时近似转换为 WGS84。";
              case BD09 -> "百度地图经纬度（BD09LL）。系统输出时近似转换为 WGS84。";
              case WGS84 -> "按 GPS 原始坐标选点，不做偏移。";
            },
            12);
    note.setTextColor(muted);
    panel.addView(note);
    AlertDialog dialog =
        ui.dialog()
            .setTitle("编辑坐标 · " + datum.label)
            .setView(panel)
            .setPositiveButton("选中", null)
            .setNegativeButton("取消", null)
            .create();
    dialog.setOnShowListener(
        v ->
            dialog
                .getButton(-1)
                .setOnClickListener(
                    w -> {
                      try {
                        String x = lon.getText().toString().trim(),
                            y = lat.getText().toString().trim();
                        // Reconfirming a rounded display value must not move a precise saved point.
                        candidate =
                            x.equals(originalLon) && y.equals(originalLat)
                                ? original
                                : datum.parse(x, y);
                        moveCamera();
                        renderStatus();
                        dialog.dismiss();
                      } catch (IllegalArgumentException e) {
                        lon.setError("请核对经度（±180）和纬度（±90）");
                      }
                    }));
    dialog.show();
    ui.styleDialog(dialog);
  }

  private void startLocation() {
    cancelCurrentLocation();
    if (!SessionStore.running() && SessionStore.needsCleanup(this)) {
      renderStatus();
      return;
    }
    if (!SessionStore.currentConnection().allows(mode)) {
      chooseMode();
      return;
    }
    if (AccessChecks.resolveMissingForStart(this, mode.usesMock)) return;
    try {
      startForegroundService(LocationSessionService.applyIntent(this, candidate, mode));
      handler.postDelayed(this::renderStatus, 300);
    } catch (Exception e) {
      toast("无法启动：" + e.getMessage());
    }
  }

  @Override
  public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(request, permissions, results);
    AccessChecks.recordResult(this, permissions, results);
    renderStatus();
    if (request == AccessChecks.LOCATION_REQUEST && pendingCurrentPermission) {
      pendingCurrentPermission = false;
      if (AccessChecks.read(this).precise()) {
        locateOnResume = true;
        if (resumed) {
          locateOnResume = false;
          locateCurrent();
        }
      }
    }
    if (request == AccessChecks.LOCATION_REQUEST && !AccessChecks.read(this).precise())
      toast("精确位置尚未允许，可在权限检查中继续处理");
  }

  private String clientInfo() {
    if (!SessionStore.active(this)) return "开始定位后，打开目标应用，再回这里查看模块报告。";
    var clients = SessionStore.clients.snapshot();
    if (clients.isEmpty()) return "本次尚未收到应用模块报告。";
    long now = SystemClock.elapsedRealtime();
    StringBuilder detail = new StringBuilder("本次收到模块报告的应用");
    for (var client : clients) {
      detail.append("\n").append(client.pkg()).append(" · ").append(client.version());
      detail.append(
          switch (client.state(now)) {
            case USED -> " · 已报告取位";
            case CONNECTED -> " · 已连接";
            default -> " · 最近无报告";
          });
      if (!BuildConfig.VERSION_NAME.equals(client.version())) detail.append("（版本不同，请重开应用）");
    }
    return detail.toString();
  }

  private String moduleInfo() {
    var p = SessionStore.prefs(this);
    var isolationConfig = SessionStore.running() ? p : config();
    String isolation =
        "\n隔离配置（高德 / 钉钉）· 基站与 NMEA："
            + (isolationConfig.getBoolean("source_isolation", false) ? "开启" : "关闭")
            + " · Wi-Fi 扫描："
            + (isolationConfig.getBoolean("wifi_isolation", false) ? "开启" : "关闭");
    if (mode.usesMock) {
      boolean active = SessionStore.active(this);
      String channels = String.join(" / ", new TreeSet<>(p.getStringSet("owned", Set.of())));
      String warning = p.getString("provider_warning", "");
      long gap = SessionStore.longestGap();
      return (active ? "系统模拟 · " + channels : "系统模拟未运行")
          + (active && !warning.isBlank() ? "\n" + warning : "")
          + "\n"
          + GoogleMockController.get(this).status()
          + (active && !SessionStore.screenStatus.isEmpty() ? "\n" + SessionStore.screenStatus : "")
          + (active && gap > 0 ? String.format(Locale.ROOT, "\n本次最长更新间隔 %.1f 秒", gap / 1000.0) : "")
          + (active && gap > 3500 ? "\n更新出现中断，请查看栖点的后台运行权限。" : "")
          + isolation;
    }
    var connection = SessionStore.currentConnection();
    boolean connected = connection.state() == RootAvailability.State.SYSTEM;
    String framework =
        "仅 Root 模块 · "
            + (connection.periodic()
                ? "每秒向有效请求提供测试位置，系统按请求条件决定是否投递。"
                : "未接入定时更新。连接模块后将主动请求系统定位，等待可用数据。")
            + "\n系统模块："
            + (connected
                ? BuildConfig.VERSION_NAME + " · 接入 " + connection.routes() + "/3 类接口"
                : connection.state() == RootAvailability.State.APP
                    ? "仅应用模块在线"
                    : SessionStore.moduleIssue(connection.state()))
            + "\n"
            + clientInfo()
            + isolation;
    if (!SessionStore.active(this)) return framework;
    return framework
        + (SessionStore.rootUpdates == null
            ? ""
            : "\n" + SessionStore.rootStatus(p, connection, true))
        + "\n"
        + SessionStore.screenStatus
        + "\n本次系统原有位置处理："
        + p.getLong("system_replacements", 0)
        + (p.getString("system_error", "").isBlank()
            ? ""
            : "\n系统适配异常：" + p.getString("system_error", ""))
        + "\n本次回调替换："
        + p.getLong("hook_callbacks", 0)
        + " · 位置对象更新："
        + p.getLong("hook_objects", 0)
        + "\n高德 SDK 回调 / 缓存适配："
        + p.getLong("sdk_rewrites", 0)
        + " 次 · 接入 "
        + p.getInt("sdk_routes", 0)
        + " 个接口"
        + (p.getString("sdk_coord_type", "").isBlank()
            ? ""
            : "\n最近 SDK 坐标系：" + p.getString("sdk_coord_type", ""))
        + (p.getString("sdk_error", "").isBlank()
            ? ""
            : "\nSDK 适配异常：" + p.getString("sdk_error", ""))
        + "\n已连接的隔离客户端："
        + (p.getStringSet("hook_isolated_clients", Set.of()).isEmpty()
            ? "未连接"
            : String.join(" · ", p.getStringSet("hook_isolated_clients", Set.of())))
        + " · 已接入接口 "
        + p.getInt("hook_source_routes", 0)
        + "\n网络定位来源限制："
        + p.getLong("hook_radio_reads", 0)
        + " · 原始 GNSS 回调限制："
        + p.getLong("hook_raw_events", 0);
  }

  private void showSettings() {
    ScrollView scroll = new ScrollView(this);
    LinearLayout content = column();
    content.setPadding(dp(20), dp(6), dp(20), dp(4));
    scroll.addView(content);
    AlertDialog dialog =
        ui.dialog().setTitle("设置").setView(scroll).setPositiveButton("完成", null).create();

    CheckBox hold = setting(content, "熄屏时保持定位更新", config().getBoolean(ScreenOffGuard.OPTION, true));
    hold.setEnabled(!SessionStore.running());
    hold.setOnCheckedChangeListener(
        (v, value) -> config().edit().putBoolean(ScreenOffGuard.OPTION, value).apply());
    content.addView(settingNote("仅在定位运行时生效，可能增加耗电。停止定位后可更改。"));
    isolateSetting =
        setting(content, "基站与 NMEA 隔离（高德 / 钉钉）", config().getBoolean("source_isolation", false));
    isolateSetting.setEnabled(!SessionStore.running());
    isolateSetting.setOnCheckedChangeListener(
        (v, value) -> config().edit().putBoolean("source_isolation", value).apply());
    content.addView(
        settingNote("勾选目标应用并在 LSPosed 启用后生效：会话期间置空基站与 NMEA，不改 Wi-Fi 扫描与当前连接。停止后可更改。"));
    wifiIsolationSetting =
        setting(content, "Wi-Fi 扫描隔离（高德 / 钉钉）", config().getBoolean("wifi_isolation", false));
    wifiIsolationSetting.setEnabled(!SessionStore.running());
    wifiIsolationSetting.setOnCheckedChangeListener(
        (v, value) -> config().edit().putBoolean("wifi_isolation", value).apply());
    content.addView(
        settingNote("默认关闭。开启后会置空 Wi-Fi 扫描结果并隐藏已连接 BSSID/SSID，可能与依赖 Wi-Fi 扫描或连接 Wi-Fi 的场景冲突。停止后可更改。"));
    Button scope = button("Root 测试范围");
    scopeSetting = scope;
    dialog.setOnDismissListener(
        d -> {
          if (scopeSetting == scope) {
            scopeSetting = null;
            isolateSetting = null;
            wifiIsolationSetting = null;
          }
        });
    scope.setEnabled(!SessionStore.running() && SessionStore.rootWaitMillis(this) == 0);
    content.addView(scope);
    TextView summary = settingNote(scopeSummary());
    content.addView(summary);
    scope.setOnClickListener(v -> chooseScope(summary));
    CheckBox debug = setting(content, "Debug", DebugOptions.enabled(this));
    content.addView(settingNote("开启后可查看定位回调、运行日志和诊断统计。关闭会清除诊断记录，不影响定位。"));
    LinearLayout tools = column();
    content.addView(tools);
    tools.setVisibility(debug.isChecked() ? View.VISIBLE : View.GONE);
    debug.setOnCheckedChangeListener(
        (v, enabled) -> {
          SessionProvider.setDebug(this, enabled);
          tools.setVisibility(enabled ? View.VISIBLE : View.GONE);
          hold.setEnabled(!SessionStore.running());
          renderStatus();
        });
    Button probe = button("内置诊断与运行日志");
    probe.setOnClickListener(
        v -> {
          dialog.dismiss();
          openTarget();
        });
    tools.addView(probe);
    Button export = button("导出诊断统计");
    export.setOnClickListener(v -> DebugReport.request(this));
    tools.addView(export);
    tools.addView(settingNote("导出只含版本、模式和运行统计，不含坐标、应用列表或密钥。"));
    content.addView(settingNote("栖点 " + BuildConfig.VERSION_NAME));
    dialog.show();
    ui.styleDialog(dialog);
  }

  private String scopeSummary() {
    var scope = RootTestScope.selected(this);
    return (scope.restricted() ? "仅 " + scope.pkg() + "。需连接系统模块。" : "当前未限定测试应用。")
        + "可限制为一个主动参与测试的调试应用。仅影响 Root 模式，停止定位后可更改。";
  }

  private void chooseScope(TextView summary) {
    if (SessionStore.running() || SessionStore.rootWaitMillis(this) > 0) {
      toast("请等待定位会话结束后再更改测试范围");
      return;
    }
    List<RootTestScope> options;
    try {
      options = RootTestScope.participants(this, null);
    } catch (RuntimeException error) {
      toast("无法读取测试应用，请检查系统应用可见性");
      return;
    }
    options.add(0, RootTestScope.ALL);
    String[] labels = new String[options.size()];
    labels[0] = "原有范围 · 不额外限制接收应用";
    for (int i = 1; i < options.size(); ++i) labels[i] = options.get(i).pkg();
    var current = RootTestScope.selected(this);
    ui.dialog()
        .setTitle(options.size() == 1 ? "未发现声明参与测试的调试应用" : "Root 测试范围")
        .setSingleChoiceItems(labels, options.indexOf(current), null)
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "确定",
            (d, which) -> {
              int checked = ((AlertDialog) d).getListView().getCheckedItemPosition();
              if (checked < 0) return;
              try {
                options.get(checked).save(this);
                summary.setText(scopeSummary());
                renderStatus();
              } catch (IllegalStateException unavailable) {
                toast(unavailable.getMessage());
              }
            })
        .show();
  }

  private CheckBox setting(LinearLayout parent, String label, boolean value) {
    CheckBox box = new CheckBox(this);
    box.setText(label);
    box.setTextColor(foreground);
    box.setTextSize(16);
    box.setChecked(value);
    box.setMinHeight(dp(48));
    parent.addView(box);
    return box;
  }

  private TextView settingNote(String message) {
    TextView note = text(message, 13);
    note.setTextColor(muted);
    note.setPadding(dp(6), 0, dp(6), dp(12));
    note.setLineSpacing(dp(3), 1);
    return note;
  }

  private void openTarget() {
    if (DebugOptions.enabled(this)) startActivity(new Intent(this, ProbeActivity.class));
  }

  private void privacyInfo() {
    ui.dialog()
        .setTitle("使用说明与数据来源")
        .setMessage(
            "默认显示和输入国内常用的 GCJ-02，经度在前，纬度在后。点坐标行可切换百度 BD-09 或 WGS84。切换不会移动地图或修改正在输出的位置。中国大陆以外请使用"
                + " WGS84。坐标转换存在误差。\n\n"
                + "无 Root 模式需要选择栖点为模拟位置应用。找不到入口时，可在权限检查页查看 ADB"
                + " 方法。Android 测试提供者产生的原始位置由平台标记为模拟位置，部分应用可能不采用。可在「设置」调整熄屏更新，开启 Debug 后可查看定位回调。\n\n"
                + "免 Key 地图由 OpenFreeMap 提供，数据来自 OpenStreetMap /"
                + " OpenMapTiles；加载地图会向服务方请求当前浏览区域。\n\n"
                + "多源搜索查询系统、Photon、城镇地名和已配置密钥的高德、百度、腾讯地图。密钥在本机加密保存。点搜索后才提交关键词和指定城市，不附加手机定位。\n\n"
                + "分享地点到栖点只预填内容。点击解析高德短链会向高德请求地点信息。\n\n"
                + "收藏和最近选择均保存在本机。收藏夹可直接获取当前位置，清空最近选择会保留收藏。\n\n"
                + "仅 Root 模块向有效请求定时提供测试位置。系统不支持时会主动请求定位，可能增加耗电。系统定位需要在 LSPosed / Vector"
                + " 勾选系统框架并重启。系统受理情况与接收端读数需分别核对。\n\n"
                + "本应用不上传模拟坐标日志。普通应用不能直接读取会话坐标。未限定范围时，仅同签名且主动参与的授权调试应用可直接读取。限定范围后仅由系统模块提供测试位置。停止后会话接口不再返回坐标。")
        .setNeutralButton(
            "地图数据来源",
            (d, w) -> {
              try {
                startActivity(
                    new Intent(
                        Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://www.openstreetmap.org/copyright")));
              } catch (ActivityNotFoundException | SecurityException unavailable) {
                toast("未找到可用浏览器");
              }
            })
        .setPositiveButton("关闭", null)
        .show();
  }

  private void toast(String message) {
    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
  }

  private void saveCandidate() {
    var preferences = config();
    long lat = Double.doubleToLongBits(candidate.latitude()),
        lon = Double.doubleToLongBits(candidate.longitude());
    if (preferences.getLong("candidate_lat", 0) == lat
        && preferences.getLong("candidate_lon", 0) == lon
        && placeName.equals(preferences.getString("candidate_name", ""))
        && placeAddress.equals(preferences.getString("candidate_address", ""))) return;
    preferences
        .edit()
        .putLong("candidate_lat", lat)
        .putLong("candidate_lon", lon)
        .putString("candidate_name", placeName)
        .putString("candidate_address", placeAddress)
        .apply();
  }

  @Override
  protected void onStart() {
    super.onStart();
    if (libreView != null) libreView.onStart();
  }

  @Override
  protected void onResume() {
    super.onResume();
    AccessChecks.refreshGrants(this);
    resumed = true;
    favorites = library.favorites();
    if (libreView != null) libreView.onResume();
    handler.post(refresh);
    if (locateOnResume) {
      locateOnResume = false;
      locateCurrent();
    }
  }

  @Override
  protected void onPause() {
    resumed = false;
    cancelCurrentLocation();
    handler.removeCallbacks(refresh);
    saveCandidate();
    if (libreView != null) libreView.onPause();
    super.onPause();
  }

  @Override
  protected void onStop() {
    if (libreView != null) libreView.onStop();
    super.onStop();
  }

  @Override
  public Object onRetainNonConfigurationInstance() {
    return favoriteDialog.retainDraft();
  }

  @Override
  protected void onDestroy() {
    cancelCurrentLocation();
    handler.removeCallbacksAndMessages(null);
    favoriteDialog.close();
    if (accessDialog != null) accessDialog.close();
    if (modeDialog != null) modeDialog.dismiss();
    if (libreView != null) libreView.onDestroy();
    super.onDestroy();
  }

  @Override
  public void onLowMemory() {
    super.onLowMemory();
    if (libreView != null) libreView.onLowMemory();
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    if (libreView != null) libreView.onSaveInstanceState(state);
  }
}
