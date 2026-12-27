package dev.nirlvy.locationlab.qa;

import android.Manifest;
import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.huawei.hms.location.FusedLocationProviderClient;
import com.huawei.hms.location.LocationCallback;
import com.huawei.hms.location.LocationRequest;
import com.huawei.hms.location.LocationResult;
import com.huawei.hms.location.LocationServices;
import java.util.List;

/** Foreground-only reader for a separate, authorized HMS debug app. Android 9 or newer. */
public final class HmsLocationCheckActivity extends Activity {
  private static final long DURATION_MS = 15_000;
  private final Handler main = new Handler(Looper.getMainLooper());
  private EditText longitude, latitude;
  private TextView output;
  private Button start, stop;
  private Reading current;

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0) {
      finish();
      return;
    }
    ScrollView scroll = new ScrollView(this);
    LinearLayout panel = new LinearLayout(this);
    panel.setOrientation(LinearLayout.VERTICAL);
    int padding = Math.round(20 * getResources().getDisplayMetrics().density);
    panel.setPadding(padding, padding, padding, padding);
    scroll.addView(panel);
    TextView title = new TextView(this);
    title.setText("HMS 前台定位对照\n仅在点击开始后读取位置。请输入与返回值同坐标系的公开测试点。");
    panel.addView(title);
    longitude = field(panel, "参考经度");
    latitude = field(panel, "参考纬度");
    start = new Button(this);
    start.setText("开始读取 15 秒");
    start.setOnClickListener(v -> begin());
    panel.addView(start);
    stop = new Button(this);
    stop.setText("停止读取");
    stop.setEnabled(false);
    stop.setOnClickListener(v -> current.end("手动停止"));
    panel.addView(stop);
    output = new TextView(this);
    panel.addView(output);
    setContentView(scroll);
  }

  private EditText field(LinearLayout panel, String hint) {
    EditText view = new EditText(this);
    view.setHint(hint);
    view.setInputType(
        InputType.TYPE_CLASS_NUMBER
            | InputType.TYPE_NUMBER_FLAG_DECIMAL
            | InputType.TYPE_NUMBER_FLAG_SIGNED);
    view.setSaveEnabled(false);
    view.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    panel.addView(view);
    return view;
  }

  private void begin() {
    LocationManager system = getSystemService(LocationManager.class);
    if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        || system == null
        || !system.isLocationEnabled()) {
      output.setText("请先开启系统定位，并允许该调试应用使用精确位置。");
      return;
    }
    double lon, lat;
    try {
      lon = Double.parseDouble(longitude.getText().toString());
      lat = Double.parseDouble(latitude.getText().toString());
      if (!valid(lat, lon)) throw new NumberFormatException();
    } catch (NumberFormatException e) {
      output.setText("请核对参考点的经度和纬度。");
      return;
    }
    try {
      current =
          new Reading(
              LocationServices.getFusedLocationProviderClient(getApplicationContext()), lat, lon);
    } catch (RuntimeException e) {
      output.setText("无法初始化 HMS，请核对调试项目配置和设备支持情况。");
      return;
    }
    current.request();
  }

  private static boolean valid(double lat, double lon) {
    return Math.abs(lat) <= 90 && Math.abs(lon) <= 180;
  }

  @Override
  protected void onStop() {
    if (current != null) current.end("离开页面");
    super.onStop();
  }

  private final class Reading extends LocationCallback {
    final FusedLocationProviderClient client;
    final double lat, lon;
    final long started = SystemClock.elapsedRealtimeNanos();
    final Runnable timeout = () -> end("观察结束");
    long lastSeen, firstHitMs = -1;
    int samples, fresh, matches, marked, removal;
    boolean ended, cacheDone, subscriptionFailed;
    String cache = "尚无结果", state = "正在请求更新", closing = "";

    Reading(FusedLocationProviderClient client, double lat, double lon) {
      this.client = client;
      this.lat = lat;
      this.lon = lon;
    }

    void request() {
      render();
      main.postDelayed(timeout, DURATION_MS);
      try {
        client
            .getLastLocation()
            .addOnCompleteListener(
                getMainExecutor(),
                task -> {
                  if (expired()) return;
                  cached(task.isSuccessful() ? inspect(task.getResult(), false) : "读取失败");
                });
      } catch (RuntimeException e) {
        cached("读取失败");
      }
      try {
        LocationRequest request =
            LocationRequest.create()
                .setPriority(LocationRequest.PRIORITY_HIGH_ACCURACY)
                .setInterval(1000)
                .setExpirationDuration(DURATION_MS);
        client
            .requestLocationUpdates(request, this, Looper.getMainLooper())
            .addOnCompleteListener(
                getMainExecutor(),
                task -> {
                  if (ended) {
                    // The first removal may have reached the SDK before registration completed.
                    if (task.isSuccessful()) unsubscribe();
                  } else if (!task.isSuccessful()) {
                    onSubscriptionFailure();
                  } else {
                    state = "已订阅";
                    render();
                  }
                });
      } catch (RuntimeException e) {
        onSubscriptionFailure();
      }
    }

    void cached(String result) {
      cache = result;
      cacheDone = true;
      if (subscriptionFailed) end("订阅失败");
      else render();
    }

    void onSubscriptionFailure() {
      subscriptionFailed = true;
      if (cacheDone) end("订阅失败");
      else {
        state = "订阅失败，等待缓存";
        render();
      }
    }

    @Override
    public void onLocationResult(LocationResult result) {
      if (expired() || result == null) return;
      List<Location> batch = result.getLocations();
      if (batch == null) return;
      for (Location fix : batch) inspect(fix, true);
      render();
    }

    boolean expired() {
      if (SystemClock.elapsedRealtimeNanos() - started > DURATION_MS * 1_000_000L) end("观察结束");
      return ended;
    }

    @SuppressWarnings("deprecation")
    String inspect(Location fix, boolean stream) {
      if (fix == null) return "空";
      if (stream) samples++;
      long now = SystemClock.elapsedRealtimeNanos();
      long t = fix.getElapsedRealtimeNanos();
      if (t <= 0 || t > now || !valid(fix.getLatitude(), fix.getLongitude())) return "无效";
      float[] meters = new float[1];
      Location.distanceBetween(lat, lon, fix.getLatitude(), fix.getLongitude(), meters);
      boolean near = meters[0] <= 1;
      boolean recent = now - t <= 3_500_000_000L;
      if (!stream) {
        return (t < started ? "测试前" : "本轮")
            + (recent ? " · 3.5 秒内" : " · 已过期")
            + (near ? " · 1 米内" : " · 超过 1 米");
      }
      if (recent && t >= started && t > lastSeen) {
        lastSeen = t;
        fresh++;
        if (Build.VERSION.SDK_INT >= 31 ? fix.isMock() : fix.isFromMockProvider()) marked++;
        if (near) {
          matches++;
          if (firstHitMs < 0) firstHitMs = (now - started + 999_999) / 1_000_000;
        }
      }
      return "";
    }

    void end(String reason) {
      if (ended) return;
      ended = true;
      main.removeCallbacks(timeout);
      state = subscriptionFailed ? "订阅失败" : reason;
      unsubscribe();
    }

    void unsubscribe() {
      int attempt = ++removal;
      closing = " · 正在取消订阅";
      render();
      try {
        client
            .removeLocationUpdates(this)
            .addOnCompleteListener(
                getMainExecutor(),
                task -> {
                  if (attempt == removal) removed(task.isSuccessful());
                });
      } catch (RuntimeException e) {
        removed(false);
      }
    }

    void removed(boolean confirmed) {
      closing = confirmed ? " · 已取消订阅" : " · HMS 未确认取消，请求设置了 15 秒有效期";
      render();
    }

    void render() {
      if (current != this || isDestroyed()) return;
      start.setEnabled(ended);
      stop.setEnabled(!ended);
      longitude.setEnabled(ended);
      latitude.setEnabled(ended);
      output.setText(
          state
              + closing
              + "\n最近缓存　"
              + cache
              + "\n连续样本　"
              + samples
              + " 条，其中本轮新读数 "
              + fresh
              + " 条"
              + "\n新读数中　1 米内 "
              + matches
              + " 条，带模拟标记 "
              + marked
              + " 条"
              + "\n首次命中　"
              + (firstHitMs < 0 ? "尚未命中" : firstHitMs + " 毫秒"));
    }
  }
}
