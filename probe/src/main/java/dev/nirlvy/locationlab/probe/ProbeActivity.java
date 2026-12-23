package dev.nirlvy.locationlab.probe;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.location.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import dev.nirlvy.locationlab.access.AccessChecks;
import dev.nirlvy.locationlab.access.AccessDialog;
import dev.nirlvy.locationlab.access.DebugOptions;
import dev.nirlvy.locationlab.access.LocationSources;
import dev.nirlvy.locationlab.access.UiKit;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.CoordinateSystem;
import dev.nirlvy.locationlab.core.Lease;
import dev.nirlvy.locationlab.core.LocationMode;
import dev.nirlvy.locationlab.core.ModuleState;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ProbeActivity extends Activity {
  private TextView output, permissions, session, readStatus, providerSummary;
  private final Map<String, Location> latest = new LinkedHashMap<>();
  private final Map<String, Integer> counts = new LinkedHashMap<>();
  private Button timed, manual, stopManual;
  private TextView trialReport;
  private ProbeStream stream;
  private AccessDialog accessDialog;
  private boolean reading, resumed, diagnosing;
  private int received, rendered;
  private UiKit ui;
  private final Set<String> channels = new LinkedHashSet<>();
  private final StringBuilder log = new StringBuilder();
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private Bundle diagnosis;
  private String diagnosisError = "正在检查定点会话…";
  private final Runnable refresh =
      new Runnable() {
        public void run() {
          if (!resumed) return;
          if (!DebugOptions.enabled(ProbeActivity.this)) {
            finish();
            return;
          }
          if (reading && !AccessChecks.read(ProbeActivity.this).ready(false))
            stopReading("权限或系统定位已改变，读取已停止；处理后请重新开始");
          if (diagnosing) renderChecks();
          else diagnose();
          handler.postDelayed(this, 1600);
        }
      };

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private TextView label(String value, int size) {
    TextView v = ui.text(value, size);
    v.setPadding(0, dp(5), 0, dp(5));
    return v;
  }

  private Button button(String label, Runnable action) {
    Button b = ui.button(label);
    b.setOnClickListener(v -> action.run());
    return b;
  }

  @Override
  public void onCreate(Bundle b) {
    super.onCreate(b);
    if (!DebugOptions.enabled(this)) {
      finish();
      return;
    }
    ui = new UiKit(this);
    accessDialog =
        new AccessDialog(this, false, () -> false, this::diagnosticText, this::openController);
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    FrameLayout window = new FrameLayout(this);
    window.setBackgroundColor(ui.background);
    window.addView(root, new FrameLayout.LayoutParams(-1, -1));
    root.setPadding(dp(18), dp(8), dp(18), dp(8));
    root.addView(label("内置定位诊断", 22));
    ScrollView scroll = new ScrollView(this);
    LinearLayout content = new LinearLayout(this);
    content.setOrientation(LinearLayout.VERTICAL);
    scroll.addView(content);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    permissions = label("", 14);
    content.addView(permissions);
    content.addView(button("权限与运行检查", () -> accessDialog.show()));
    session = label("", 13);
    content.addView(session);
    TextView tip = label("mock 为系统标记。passive 仅旁听其他来源的更新。", 12);
    tip.setTextColor(ui.muted);
    content.addView(tip);
    LinearLayout actions = new LinearLayout(this);
    Button read = button("读取定位", this::read);
    manual = read;
    read.setBackground(ui.ripple(ui.accent, 16));
    read.setTextColor(ui.dark ? ui.background : android.graphics.Color.WHITE);
    var readParams = new LinearLayout.LayoutParams(0, dp(48), 1);
    readParams.rightMargin = dp(8);
    actions.addView(read, readParams);
    stopManual = button("停止读取", () -> stopReading("已停止读取"));
    actions.addView(stopManual, new LinearLayout.LayoutParams(0, -2, 1));
    content.addView(actions);
    timed = button("限时后台验证", this::toggleTrial);
    timed.setVisibility(View.GONE);
    content.addView(timed);
    trialReport = label("", 12);
    trialReport.setTextIsSelectable(true);
    trialReport.setVisibility(View.GONE);
    content.addView(trialReport);
    readStatus = label("尚未开始读取", 13);
    content.addView(readStatus);
    providerSummary = label("", 13);
    content.addView(providerSummary);
    output = label("点击读取后检查 GPS、网络、系统融合、被动定位和 Google 融合定位。\n\n包名：" + getPackageName(), 13);
    output.setTextIsSelectable(true);
    content.addView(output);
    setContentView(window);
    ui.window(this, window, false);
  }

  private boolean trialAvailable(long now) {
    return sessionLive(now)
        && LocationMode.hasMockOutput(diagnosis.getString("mode"))
        && diagnosis.getLong("trial_deadline") > now;
  }

  private void toggleTrial() {
    Intent service = new Intent(this, TimedProbeService.class);
    if (TimedProbeService.active()) {
      stopService(service);
      return;
    }
    if (!trialAvailable(SystemClock.elapsedRealtime())) return;
    if (!AccessChecks.read(this).ready(false)) {
      accessDialog.show();
      return;
    }
    if (reading) stopReading("已切换到后台验证");
    try {
      startForegroundService(
          service
              .putExtra("trial_deadline", diagnosis.getLong("trial_deadline"))
              .putExtra("applied", diagnosis.getLong("applied")));
    } catch (RuntimeException failure) {
      Toast.makeText(this, "无法启动验证，请检查定位权限和测试剩余时间", Toast.LENGTH_LONG).show();
    }
  }

  private boolean pureRoot() {
    return diagnosis != null
        && diagnosis.getBoolean("session_active")
        && LocationMode.from(diagnosis.getString("mode")) == LocationMode.ROOT;
  }

  private void read() {
    if (TimedProbeService.active()
        || !DebugOptions.enabled(this)
        || pureRoot()
        || diagnosis == null) return;
    if (!AccessChecks.read(this).ready(false)) {
      accessDialog.show();
      return;
    }
    stopReading("");
    received = rendered = 0;
    channels.clear();
    log.setLength(0);
    latest.clear();
    counts.clear();
    output.setText("等待实时定位回调…");
    reading = true;
    stream =
        new ProbeStream(
            this,
            this::receive,
            () -> {
              reading = stream.canReceive();
              channels.clear();
              channels.addAll(stream.channels);
              readStatus.setText(stream.status());
            });
    stream.start();
    renderChecks();
  }

  private void stopReading(String message) {
    reading = false;
    renderLog();
    if (stream != null) {
      stream.close();
      if (!stream.cleanupWarning.isEmpty()) message = stream.cleanupWarning;
      stream = null;
    }
    readStatus.setText(message);
  }

  private boolean sessionLive(long now) {
    return diagnosis != null
        && diagnosis.getBoolean("session_active")
        && Lease.alive(true, diagnosis.getLong("beat"), now, 3500);
  }

  private CoordinateSystem displaySystem() {
    return CoordinateSystem.selected(
        diagnosis == null ? "" : diagnosis.getString("coordinate_system"));
  }

  private String comparison(Location fix, long now) {
    if (!reading || !sessionLive(now)) return "";
    long applied = diagnosis.getLong("applied", diagnosis.getLong("started"));
    long time = fix.getElapsedRealtimeNanos() / 1000000;
    if (time < applied || !Lease.alive(true, time, now, 5000)) return "等待新数据";
    float[] distance = new float[1];
    Location.distanceBetween(
        diagnosis.getDouble("lat"),
        diagnosis.getDouble("lon"),
        fix.getLatitude(),
        fix.getLongitude(),
        distance);
    return distance[0] <= 1 ? "坐标一致" : "坐标不一致";
  }

  private void renderChecks() {
    permissions.setText(
        getString(R.string.read_permissions, AccessChecks.summary(AccessChecks.read(this), false)));
    session.setText(diagnosticText());
    StringBuilder summary = new StringBuilder();
    long now = SystemClock.elapsedRealtime();
    boolean background = TimedProbeService.active();
    boolean available = trialAvailable(now);
    timed.setVisibility(background || available ? View.VISIBLE : View.GONE);
    timed.setText(background ? "停止后台验证" : "限时后台验证");
    if (reading && pureRoot()) stopReading("纯 Root 请在其他应用核对");
    manual.setEnabled(!background && diagnosis != null && !pureRoot());
    stopManual.setEnabled(!background);
    readStatus.setVisibility(background ? View.GONE : View.VISIBLE);
    providerSummary.setVisibility(background ? View.GONE : View.VISIBLE);
    output.setVisibility(background ? View.GONE : View.VISIBLE);
    String report = TimedProbeService.report(this);
    boolean showReport = !report.isEmpty() && !reading;
    trialReport.setVisibility(showReport ? View.VISIBLE : View.GONE);
    if (showReport)
      trialReport.setText(
          getString(R.string.verification_summary, background ? "验证中" : "上次验证", report));
    for (String name : channels) {
      Location fix = latest.get(name);
      if (fix == null) {
        summary.append(name).append(" · 等待回调\n");
        continue;
      }
      double age = (SystemClock.elapsedRealtimeNanos() - fix.getElapsedRealtimeNanos()) / 1e9;
      summary.append(
          String.format(
              Locale.ROOT,
              "%s · %d 次 · %.1f 秒前%s\n%s · mock=%s\n",
              name,
              counts.get(name),
              age,
              reading && sessionLive(now) ? " · " + comparison(fix, now) : "",
              displaySystem().format(new Coordinate(fix.getLatitude(), fix.getLongitude())),
              LocationSources.mock(fix)));
    }
    providerSummary.setText(summary.toString());
    renderLog();
    accessDialog.refresh();
  }

  private void renderLog() {
    if (rendered == received) return;
    rendered = received;
    output.setText(log.toString());
  }

  static Bundle sessionInfo(Context context) {
    return context
        .getContentResolver()
        .call(
            Uri.parse("content://" + context.getPackageName() + ".session"),
            "diagnose",
            null,
            null);
  }

  private void diagnose() {
    if (diagnosing) return;
    diagnosing = true;
    worker.execute(
        () -> {
          Bundle result = null;
          String error = "";
          try {
            result = sessionInfo(this);
            if (result == null) error = "定点未返回会话诊断";
          } catch (SecurityException e) {
            error = "请在设置中开启 Debug";
          } catch (IllegalArgumentException e) {
            error = "无法读取定点会话，请重新打开诊断";
          } catch (RuntimeException e) {
            error = "暂时无法读取会话，请稍后重试";
          }
          Bundle value = result;
          String failure = error;
          handler.post(
              () -> {
                diagnosing = false;
                if (!resumed || isDestroyed()) return;
                diagnosis = value;
                diagnosisError = failure;
                renderChecks();
              });
        });
  }

  private String diagnosticText() {
    if (diagnosis == null) return diagnosisError;
    long now = SystemClock.elapsedRealtime();
    boolean active = sessionLive(now);
    LocationMode mode = LocationMode.from(diagnosis.getString("mode"));
    if (!active)
      return diagnosis.getBoolean("session_active") || diagnosis.getBoolean("session_stalled")
          ? "主程序更新已中断，请检查后台运行权限"
          : "定点当前没有正在运行的定位会话";
    boolean systemConnected = Lease.alive(true, diagnosis.getLong("system_seen"), now, 4000);
    if (mode == null) return "无法识别定位模式";
    boolean root = mode == LocationMode.ROOT;
    String state =
        root && systemConnected
            ? "系统模块已连接 · "
                + diagnosis.getInt("system_routes")
                + "/3 类接口 · 原有位置 "
                + diagnosis.getLong("system_replacements")
                + " 次"
                + (diagnosis.getBoolean("system_periodic")
                    ? " · 定时受理 " + diagnosis.getLong("periodic_count") + " 次"
                    : "")
            : root
                ? AccessChecks.moduleText(
                    ModuleState.from(
                        true, diagnosis.getLong("hook_seen"), diagnosis.getLong("hook_used"), now))
                : mode == LocationMode.ROOT_COMPAT ? "Root 兼容 · 正在输出系统模拟位置" : "定点正在输出无 Root 模拟位置";
    if (root) return state + "\n纯 Root 模式会排除定点自身，请用其他应用核对定位。";
    if (!root && !diagnosis.getString("provider_warning", "").isBlank())
      state += "\n" + diagnosis.getString("provider_warning");
    if (diagnosis.getLong("longest_gap") > 3500) state += "\n更新曾中断，请检查定点的后台运行权限";
    Coordinate point = new Coordinate(diagnosis.getDouble("lat"), diagnosis.getDouble("lon"));
    CoordinateSystem display = displaySystem();
    return state
        + "\n目标 "
        + display.label
        + " · "
        + display.format(point)
        + "\n按原始坐标核对，误差 ≤ 1 米为一致";
  }

  private void openController() {
    finish();
  }

  private void receive(String channel, Location l) {
    if (!reading) return;
    if (!Double.isFinite(l.getLatitude())
        || !Double.isFinite(l.getLongitude())
        || Math.abs(l.getLatitude()) > 90
        || Math.abs(l.getLongitude()) > 180) return;
    received++;
    latest.put(channel, new Location(l));
    counts.merge(channel, 1, Integer::sum);
    String row =
        String.format(
            Locale.ROOT,
            "#%d %s · 原始 WGS84\n经度 %.6f / 纬度 %.6f\n精度 %.1fm / isMock=%s\n数据时间 %tT / 接收时间 %tT\n\n",
            received,
            channel,
            l.getLongitude(),
            l.getLatitude(),
            l.getAccuracy(),
            LocationSources.mock(l),
            l.getTime(),
            System.currentTimeMillis());
    log.insert(0, row);
    if (log.length() > 5000) log.setLength(5000);
    // Count every delivery. Refresh the UI on the diagnostic timer instead of
    // reformatting all channels and querying permissions on every callback.
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (!DebugOptions.enabled(this)) {
      finish();
      return;
    }
    AccessChecks.refreshGrants(this);
    resumed = true;
    handler.post(refresh);
  }

  @Override
  protected void onPause() {
    resumed = false;
    handler.removeCallbacks(refresh);
    super.onPause();
  }

  @Override
  protected void onStop() {
    if (reading) stopReading("已暂停，返回后点击读取定位继续");
    super.onStop();
  }

  @Override
  protected void onDestroy() {
    if (reading) stopReading("");
    if (accessDialog != null) accessDialog.close();
    worker.shutdownNow();
    handler.removeCallbacksAndMessages(null);
    super.onDestroy();
  }

  @Override
  public void onRequestPermissionsResult(int c, String[] p, int[] r) {
    super.onRequestPermissionsResult(c, p, r);
    AccessChecks.recordResult(this, p, r);
    renderChecks();
    if (c == AccessChecks.LOCATION_REQUEST && !AccessChecks.read(this).precise())
      Toast.makeText(this, "精确位置尚未允许，请在检查页处理", Toast.LENGTH_LONG).show();
  }
}
