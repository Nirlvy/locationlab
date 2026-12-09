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
import dev.nirlvy.locationlab.access.UiKit;
import dev.nirlvy.locationlab.core.*;
import java.util.*;

public final class MainActivity extends Activity {
  private final Handler handler = new Handler(Looper.getMainLooper());
  private Coordinate candidate;
  private Coordinate namedPoint;
  private String placeName = "地图选点", placeAddress = "";
  private TextView placeTitle, placeDetail;
  private UiKit ui;
  private String mode = "mock";
  private FrameLayout mapHost;
  private TextView coordinates, status, mapNotice, permissionSummary, targetSummary;
  private AccessDialog accessDialog;
  private Button start, stop, modeButton, currentLocation;
  private CurrentLocationFinder currentFinder;
  private boolean pendingCurrentPermission, locateOnResume;
  private org.maplibre.android.maps.MapView libreView;
  private org.maplibre.android.maps.MapLibreMap libreMap;
  private boolean cameraMove = false, creating = true, resumed = false, cameraInitialized = false;
  private int background, foreground, muted, accent, onAccent;
  private final Runnable refresh =
      new Runnable() {
        public void run() {
          renderStatus();
          handler.postDelayed(this, 800);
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
    ui = new UiKit(this);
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
    mode =
        SessionStore.active(this)
            ? SessionStore.prefs(this).getString("mode", "root")
            : config().getString("mode", "mock");
    accessDialog =
        new AccessDialog(this, true, () -> "mock".equals(mode), this::moduleInfo, this::openTarget);
    buildHome();
    createMap(saved);
    creating = false;
    renderStatus();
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
    TextView title = text("定点", 29);
    ui.medium(title);
    titles.addView(title);
    TextView subtitle = text("地图定位 · 使用说明 ›", 11);
    subtitle.setTextColor(muted);
    subtitle.setPadding(0, dp(5), 0, 0);
    subtitle.setOnClickListener(v -> privacyInfo());
    titles.addView(subtitle);
    toolbar.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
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
    searchBox.setOnClickListener(
        v -> {
          cancelCurrentLocation();
          startActivityForResult(new Intent(this, PlaceSearchActivity.class), 1001);
        });
    LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(-1, dp(54));
    searchParams.setMargins(dp(16), dp(2), dp(16), 0);
    root.addView(searchBox, searchParams);
    permissionSummary = text("", 11);
    permissionSummary.setTextColor(muted);
    permissionSummary.setGravity(Gravity.CENTER_VERTICAL);
    permissionSummary.setPadding(dp(22), 0, dp(22), 0);
    permissionSummary.setMinHeight(dp(40));
    permissionSummary.setOnClickListener(v -> accessDialog.show());
    root.addView(permissionSummary);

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
    coordinates.setTextColor(muted);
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
    targetSummary.setMinHeight(dp(32));
    targetSummary.setOnClickListener(v -> accessDialog.show());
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
    stop.setOnClickListener(v -> stopSession());
    LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(dp(82), dp(52));
    stopParams.leftMargin = dp(10);
    actions.addView(stop, stopParams);
    bottom.addView(actions);
  }

  private void stopSession() {
    SessionStore.stop(this, "");
    try {
      startService(
          new Intent(this, LocationSessionService.class).setAction(LocationSessionService.STOP));
    } catch (Exception e) {
      stopService(new Intent(this, LocationSessionService.class));
      SessionStore.prefs(this).edit().putString("error", "会话已停止；请重新打开应用检查模拟资源清理").apply();
    }
    handler.postDelayed(this::renderStatus, 200);
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != 1001 || result != RESULT_OK || data == null) return;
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
      toast(SessionStore.active(this) ? "已选中地点，点击更新定位后生效" : "已选中地点，点击开始定位即可使用");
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
    currentLocation = button("◎ 定位");
    currentLocation.setTextColor(accent);
    currentLocation.setBackground(ui.ripple(ui.surface, 18));
    currentLocation.setElevation(dp(3));
    currentLocation.setContentDescription("获取当前位置并移动地图；获取过程中再次点击可取消");
    currentLocation.setOnClickListener(v -> locateCurrent());
    FrameLayout.LayoutParams locateParams =
        new FrameLayout.LayoutParams(dp(100), dp(48), Gravity.BOTTOM | Gravity.END);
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
      mapNotice.setText("正在加载免 Key 地图…");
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
    if ((SessionStore.active(this) && "mock".equals(p.getString("mode", "root")))
        || !p.getStringSet("owned", Set.of()).isEmpty()) {
      toast("请先停止无 Root 模拟并完成清理，再获取当前位置");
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
    currentLocation.setText("获取中 · 取消");
    currentFinder.start(
        new CurrentLocationFinder.Callback() {
          @Override
          public void onLocation(Coordinate point, float accuracy) {
            currentLocation.setText("◎ 定位");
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
            currentLocation.setText("◎ 定位");
            toast(message);
          }
        });
  }

  private void cancelCurrentLocation() {
    if (currentFinder != null) currentFinder.cancel();
    if (currentLocation != null) currentLocation.setText("◎ 定位");
  }

  private String format(Coordinate p) {
    return String.format(Locale.ROOT, "%.6f, %.6f", p.latitude(), p.longitude());
  }

  private void renderStatus() {
    if (creating) return;
    boolean ready = AccessChecks.read(this).ready("mock".equals(mode));
    permissionSummary.setText(
        ready
            ? "权限已就绪  ·  检查权限与运行状态  ›"
            : "需要设置  ·  "
                + AccessChecks.summary(AccessChecks.read(this), "mock".equals(mode))
                + "  ›");
    permissionSummary.setTextColor(ready ? muted : accent);
    accessDialog.refresh();
    targetSummary.setVisibility("root".equals(mode) ? View.VISIBLE : View.GONE);
    boolean systemConnected =
        Lease.alive(
                true,
                SessionStore.prefs(this).getLong("system_seen", 0),
                SystemClock.elapsedRealtime(),
                4000)
            && SessionStore.prefs(this).getInt("system_routes", 0) >= 3;
    targetSummary.setText(systemConnected ? "全局应用  ·  已连接  ›" : "系统模块未连接  ·  查看作用范围  ›");
    boolean active = SessionStore.active(this);
    var p = SessionStore.prefs(this);
    boolean dirty = active && !candidate.near(SessionStore.point(this));
    if (!candidate.near(namedPoint)) {
      placeName = "地图选点";
      placeAddress = "";
      namedPoint = candidate;
    }
    placeTitle.setText(placeName);
    placeDetail.setText(placeAddress);
    placeDetail.setVisibility(placeAddress.isBlank() ? View.GONE : View.VISIBLE);
    saveCandidate();
    coordinates.setText(format(candidate) + "  WGS84");
    modeButton.setText("root".equals(mode) ? "Root 模式 ▾" : "无 Root 模式 ▾");
    modeButton.setEnabled(!active);
    modeButton.setAlpha(active ? .65f : 1f);
    start.setText(active ? (dirty ? "更新定位" : "定位已开启") : "开始定位");
    start.setEnabled(!active || dirty);
    start.setAlpha(start.isEnabled() ? 1f : .6f);
    stop.setEnabled(active || !p.getStringSet("owned", Set.of()).isEmpty());
    stop.setAlpha(stop.isEnabled() ? 1f : .45f);
    String message;
    if (active && dirty) message = "新位置待应用 · 运行中：" + format(SessionStore.point(this));
    else if (active && "root".equals(mode)) {
      long now = SystemClock.elapsedRealtime(),
          used = p.getLong("hook_used", 0),
          seen = p.getLong("hook_seen", 0);
      message =
          systemConnected
              ? "定位运行中 · 已应用当前选点"
              : Lease.alive(true, p.getLong("hook_callback_seen", 0), now, 4000)
                  ? "已替换位置回调 · 请在目标应用核对位置"
                  : Lease.alive(true, used, now, 4000)
                      ? "目标已读取替换坐标 · 仅限模块作用范围"
                      : Lease.alive(true, seen, now, 4000)
                          ? "模块已连接，等待目标获取位置"
                          : "等待模块连接：请启用模块并重新打开测试应用";
    } else if (active)
      message =
          "模拟输出："
              + String.join(" / ", new TreeSet<>(p.getStringSet("owned", Set.of())))
              + " · 2 次/秒";
    else if (!p.getStringSet("owned", Set.of()).isEmpty()) message = "上次模拟可能尚未清理，请保留模拟位置授权并点停止。";
    else
      message = p.getString("error", "").isBlank() ? "拖动地图或搜索地点，准备好后开始" : p.getString("error", "");
    status.setText(message);
  }

  private void chooseMode() {
    ui.dialog()
        .setTitle("定位模式")
        .setSingleChoiceItems(
            new String[] {"Root：LSPosed / Vector 模块", "无 Root：系统模拟位置"},
            "root".equals(mode) ? 0 : 1,
            (d, i) -> {
              mode = i == 0 ? "root" : "mock";
              config().edit().putString("mode", mode).apply();
              renderStatus();
              d.dismiss();
            })
        .setNegativeButton("取消", null)
        .show();
  }

  private void editCoordinates() {
    cancelCurrentLocation();
    LinearLayout panel = column();
    panel.setPadding(dp(20), dp(8), dp(20), 0);
    EditText lat = new EditText(this), lon = new EditText(this);
    lat.setHint("纬度（WGS84）");
    lon.setHint("经度（WGS84）");
    for (EditText e : new EditText[] {lat, lon}) {
      TextView fieldLabel = ui.text(e == lat ? "纬度（WGS84）" : "经度（WGS84）", 12);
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
    lat.setText(String.format(Locale.ROOT, "%.6f", candidate.latitude()));
    lon.setText(String.format(Locale.ROOT, "%.6f", candidate.longitude()));
    AlertDialog dialog =
        ui.dialog()
            .setTitle("编辑 GPS 坐标")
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
                        candidate =
                            new Coordinate(
                                Double.parseDouble(lat.getText().toString()),
                                Double.parseDouble(lon.getText().toString()));
                        moveCamera();
                        renderStatus();
                        dialog.dismiss();
                      } catch (IllegalArgumentException e) {
                        lat.setError("请输入有效的纬度与经度");
                      }
                    }));
    dialog.show();
    ui.styleDialog(dialog);
  }

  private void startLocation() {
    cancelCurrentLocation();
    if (AccessChecks.resolveMissingForStart(this, "mock".equals(mode))) return;
    try {
      startForegroundService(
          new Intent(this, LocationSessionService.class)
              .setAction(LocationSessionService.APPLY)
              .putExtra("lat", candidate.latitude())
              .putExtra("lon", candidate.longitude())
              .putExtra("mode", mode)
              .putExtra("source_isolation", config().getBoolean("source_isolation", true)));
      handler.postDelayed(this::renderStatus, 300);
    } catch (Exception e) {
      toast("无法启动：" + e.getMessage());
    }
  }

  @Override
  public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(request, permissions, results);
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

  private String moduleInfo() {
    if ("mock".equals(mode))
      return "无 Root 模式 · 兼容定位参数已内置\n"
          + getSharedPreferences("flp_experiment", MODE_PRIVATE)
              .getString("status", "Google 融合定位将在开始后启用");
    var p = SessionStore.prefs(this);
    boolean connected =
        Lease.alive(true, p.getLong("system_seen", 0), SystemClock.elapsedRealtime(), 4000);
    return "范围：全局应用（本用户的普通应用）\n系统模块："
        + (connected
            ? p.getString("system_version", "未知")
                + " · 接入 "
                + p.getInt("system_routes", 0)
                + "/3 类接口"
            : "未连接；在框架勾选“系统框架”并重启手机")
        + "\n系统坐标替换："
        + p.getLong("system_replacements", 0)
        + (p.getString("system_error", "").isBlank()
            ? ""
            : "\n系统适配异常：" + p.getString("system_error", ""))
        + "\n应用增强：本次连接 "
        + p.getStringSet("hook_clients", Set.of()).size()
        + " 个应用\n"
        + AccessChecks.moduleText(
            ModuleState.from(
                SessionStore.active(this),
                p.getLong("hook_seen", 0),
                p.getLong("hook_used", 0),
                SystemClock.elapsedRealtime()))
        + "\n运行中模块："
        + p.getString("hook_version", "未连接")
        + "\n本次回调替换："
        + p.getLong("hook_callbacks", 0)
        + " · 位置对象更新："
        + p.getLong("hook_objects", 0)
        + "\n高德 SDK 回调 / 缓存适配："
        + p.getLong("sdk_rewrites", 0)
        + " 次 · 接入 "
        + p.getInt("sdk_routes", 0)
        + " 个接口"
        + (p.getLong("sdk_delivered_at", 0) == 0
            ? ""
            : "\n最近 SDK 交付："
                + p.getString("sdk_last_package", "")
                + "\n"
                + String.format(
                    Locale.ROOT,
                    "%.6f, %.6f %s",
                    Double.longBitsToDouble(p.getLong("sdk_lat", 0)),
                    Double.longBitsToDouble(p.getLong("sdk_lon", 0)),
                    p.getString("sdk_coord_type", "")))
        + (p.getString("sdk_error", "").isBlank()
            ? ""
            : "\nSDK 适配异常：" + p.getString("sdk_error", ""))
        + "\n高德地图防回跳："
        + (p.getBoolean("source_isolation", false) ? "已开启" : "未开启")
        + " · 已接入接口 "
        + p.getInt("hook_source_routes", 0)
        + "\n网络定位来源限制："
        + p.getLong("hook_radio_reads", 0)
        + " · 原始 GNSS 回调限制："
        + p.getLong("hook_raw_events", 0);
  }

  private void openTarget() {
    String target = SessionStore.PROBE;
    try {
      Intent launch = getPackageManager().getLaunchIntentForPackage(target);
      if (launch == null)
        launch =
            new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(target);
      startActivity(launch);
    } catch (RuntimeException e) {
      toast("无法打开目标，请确认已安装，并手动打开 " + target);
    }
  }

  private void privacyInfo() {
    ui.dialog()
        .setTitle("使用说明与数据来源")
        .setMessage(
            "无 Root：在开发者选项中选择定点为模拟位置应用，先开始定位，再打开测试 App 取位。系统会保留模拟标记，部分 App 可能不采用。停止后移除测试提供者。\n\n"
                + "免 Key 地图由 OpenFreeMap 提供，数据来自 OpenStreetMap /"
                + " OpenMapTiles；加载地图会向服务方请求当前浏览区域。\n\n"
                + "地点搜索由 Photon 提供，数据来自 OpenStreetMap。点击搜索时只发送搜索词，不附带设备当前位置。最近选择仅保存在本机，可在搜索页清空。\n\n"
                + "本应用不上传模拟坐标日志；Root 运行期间，同一用户的普通应用可读取所选测试坐标。停止后外部读取不返回历史坐标，且不会自动恢复运行。")
        .setNeutralButton(
            "地图数据来源",
            (d, w) ->
                startActivity(
                    new Intent(
                        Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://www.openstreetmap.org/copyright"))))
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
    resumed = true;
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
  protected void onDestroy() {
    cancelCurrentLocation();
    handler.removeCallbacksAndMessages(null);
    if (accessDialog != null) accessDialog.close();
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
