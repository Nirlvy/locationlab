package dev.nirlvy.locationlab.probe;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.location.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import dev.nirlvy.locationlab.access.AccessChecks;
import dev.nirlvy.locationlab.access.AccessDialog;
import dev.nirlvy.locationlab.core.Lease;
import dev.nirlvy.locationlab.core.ModuleState;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ProbeActivity extends Activity implements LocationListener {
  private static final String CONTROLLER = "dev.nirlvy.locationlab";
  private TextView output, permissions, session, readStatus, providerSummary;
  private final Map<String, Location> latest = new LinkedHashMap<>();
  private final Map<String, Integer> counts = new LinkedHashMap<>();
  private LocationManager manager;
  private AccessDialog accessDialog;
  private boolean reading, resumed, diagnosing;
  private int received;
  private long sampleReceived;
  private double sampleLat, sampleLon;
  private final StringBuilder log = new StringBuilder();
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private Bundle diagnosis;
  private String diagnosisError = "正在检查主 App 会话…";
  private final Runnable refresh =
      new Runnable() {
        public void run() {
          if (!resumed) return;
          renderChecks();
          if (reading && !AccessChecks.read(ProbeActivity.this).ready(false))
            stopReading("权限或系统定位已改变，读取已停止；处理后请重新开始");
          diagnose();
          handler.postDelayed(this, 1000);
        }
      };

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private TextView label(String value, int size) {
    TextView v = new TextView(this);
    v.setText(value);
    v.setTextSize(size);
    v.setTextColor(Color.rgb(32, 43, 42));
    v.setPadding(0, dp(5), 0, dp(5));
    return v;
  }

  private Button button(String label, Runnable action) {
    Button b = new Button(this);
    b.setText(label);
    b.setAllCaps(false);
    b.setOnClickListener(v -> action.run());
    return b;
  }

  @Override
  public void onCreate(Bundle b) {
    super.onCreate(b);
    manager = getSystemService(LocationManager.class);
    accessDialog =
        new AccessDialog(this, false, () -> false, this::diagnosticText, this::openController);
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(Color.rgb(247, 250, 248));
    root.setOnApplyWindowInsetsListener(
        (v, i) -> {
          var edges =
              i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
          v.setPadding(
              dp(18) + edges.left, dp(8) + edges.top, dp(18) + edges.right, dp(8) + edges.bottom);
          return i;
        });
    root.addView(label("定位接收端", 22));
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
    content.addView(label("isMock=false 不能单独证明替换成功，请同时核对模块状态与坐标。", 12));
    LinearLayout actions = new LinearLayout(this);
    actions.addView(button("读取定位", this::read), new LinearLayout.LayoutParams(0, -2, 1));
    actions.addView(
        button("停止读取", () -> stopReading("已停止读取")), new LinearLayout.LayoutParams(0, -2, 1));
    content.addView(actions);
    readStatus = label("尚未开始读取", 13);
    content.addView(readStatus);
    providerSummary = label("", 13);
    content.addView(providerSummary);
    output = label("点击读取后显示 GPS / Network / 系统 Fused 实时回调。\n\n包名：" + getPackageName(), 14);
    output.setTextIsSelectable(true);
    content.addView(output);
    setContentView(root);
    root.requestApplyInsets();
  }

  private void read() {
    if (!AccessChecks.read(this).ready(false)) {
      accessDialog.show();
      return;
    }
    stopReading("");
    received = 0;
    sampleReceived = 0;
    log.setLength(0);
    latest.clear();
    counts.clear();
    output.setText("等待实时定位回调…");
    try {
      List<String> subscribed = new ArrayList<>();
      for (String provider :
          List.of(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER)) {
        if (manager.getAllProviders().contains(provider) && manager.isProviderEnabled(provider)) {
          manager.requestLocationUpdates(provider, 1000, 0, this);
          subscribed.add(provider);
        }
      }
      reading = !subscribed.isEmpty();
      readStatus.setText(
          reading
              ? "正在读取 " + String.join(" / ", subscribed)
              : "没有已启用的系统定位提供者，请检查系统定位设置");
    } catch (SecurityException e) {
      stopReading("定位授权已改变，请在权限检查中重新允许精确位置");
    } catch (RuntimeException e) {
      stopReading("读取失败：" + e.getMessage());
    }
    renderChecks();
  }

  private void stopReading(String message) {
    reading = false;
    try {
      manager.removeUpdates(this);
    } catch (RuntimeException ignored) {
    }
    readStatus.setText(message);
  }

  private void renderChecks() {
    permissions.setText("接收端权限：" + AccessChecks.summary(AccessChecks.read(this), false));
    session.setText(diagnosticText());
    StringBuilder summary = new StringBuilder();
    for (var entry : latest.entrySet()) {
      Location fix = entry.getValue();
      double age = (SystemClock.elapsedRealtimeNanos() - fix.getElapsedRealtimeNanos()) / 1e9;
      summary.append(String.format(Locale.ROOT,
          "%s · %d 次 · %.6f, %.6f · mock=%s · 数据年龄 %.1fs\n",
          entry.getKey(), counts.get(entry.getKey()), fix.getLatitude(), fix.getLongitude(), fix.isMock(), age));
    }
    providerSummary.setText(summary.toString());
    accessDialog.refresh();
  }

  private void diagnose() {
    if (diagnosing) return;
    diagnosing = true;
    worker.execute(
        () -> {
          Bundle result = null;
          String error = "";
          try {
            result =
                getContentResolver()
                    .call(
                        Uri.parse("content://" + CONTROLLER + ".session"), "diagnose", null, null);
            if (result == null) error = "主 App 未返回会话诊断";
          } catch (SecurityException e) {
            error = "诊断访问被拒绝，请安装与定点配套且签名相同的接收端";
          } catch (IllegalArgumentException e) {
            error = "主 App 未安装或版本不支持诊断，请同时更新定点与接收端";
          } catch (RuntimeException e) {
            error = "暂时无法连接主 App，打开定点后重试";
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
    boolean active =
        diagnosis.getBoolean("session_active")
            && Lease.alive(true, diagnosis.getLong("beat"), now, 3500);
    boolean root = "root".equals(diagnosis.getString("mode"));
    if (!active) return "主 App 当前没有正在运行的定位会话";
    boolean systemConnected = Lease.alive(true, diagnosis.getLong("system_seen"), now, 4000);
    String state =
        root && systemConnected
            ? "系统全局模块已连接 · 替换 " + diagnosis.getLong("system_replacements") + " 次"
            : root
                ? AccessChecks.moduleText(
                    ModuleState.from(
                        true, diagnosis.getLong("hook_seen"), diagnosis.getLong("hook_used"), now))
                : "主 App 正在输出无 Root 模拟位置";
    String comparison;
    if (!reading
        || sampleReceived < diagnosis.getLong("started")
        || !Lease.alive(true, sampleReceived, now, 5000)) comparison = "等待本次会话的新定位回调";
    else {
      boolean matches =
          Math.abs(sampleLat - diagnosis.getDouble("lat")) < .00001
              && Math.abs(sampleLon - diagnosis.getDouble("lon")) < .00001;
      comparison = matches ? "最近接收坐标与目标一致（约 1 米容差）" : "最近接收坐标与目标不一致";
    }
    return String.format(
        Locale.ROOT,
        "%s\n目标 %.6f, %.6f\n%s",
        state,
        diagnosis.getDouble("lat"),
        diagnosis.getDouble("lon"),
        comparison);
  }

  private void openController() {
    try {
      Intent intent = getPackageManager().getLaunchIntentForPackage(CONTROLLER);
      if (intent == null) throw new IllegalStateException();
      startActivity(intent);
    } catch (RuntimeException e) {
      Toast.makeText(this, "请先安装或手动打开定点主 App", Toast.LENGTH_LONG).show();
    }
  }

  @Override
  public void onLocationChanged(Location l) {
    if (!reading) return;
    received++;
    latest.put(l.getProvider(), new Location(l));
    counts.merge(l.getProvider(), 1, Integer::sum);
    sampleLat = l.getLatitude();
    sampleLon = l.getLongitude();
    sampleReceived = SystemClock.elapsedRealtime();
    String row =
        String.format(
            Locale.ROOT,
            "#%d %s\n纬度 %.6f / 经度 %.6f\n精度 %.1fm / isMock=%s\n数据时间 %tT / 接收时间 %tT\n\n",
            received,
            l.getProvider(),
            sampleLat,
            sampleLon,
            l.getAccuracy(),
            l.isMock(),
            l.getTime(),
            System.currentTimeMillis());
    log.insert(0, row);
    if (log.length() > 5000) log.setLength(5000);
    output.setText(log.toString());
    renderChecks();
  }

  @Override
  protected void onResume() {
    super.onResume();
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
    if (reading) stopReading("已暂停；返回后点击读取定位继续");
    super.onStop();
  }

  @Override
  protected void onDestroy() {
    accessDialog.close();
    worker.shutdownNow();
    handler.removeCallbacksAndMessages(null);
    super.onDestroy();
  }

  @Override
  public void onRequestPermissionsResult(int c, String[] p, int[] r) {
    super.onRequestPermissionsResult(c, p, r);
    renderChecks();
    if (c == AccessChecks.LOCATION_REQUEST && !AccessChecks.read(this).precise())
      Toast.makeText(this, "精确位置尚未允许，请在检查页处理", Toast.LENGTH_LONG).show();
  }
}
