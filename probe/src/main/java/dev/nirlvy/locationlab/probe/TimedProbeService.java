package dev.nirlvy.locationlab.probe;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.os.*;
import dev.nirlvy.locationlab.access.AccessChecks;
import dev.nirlvy.locationlab.access.LocationSources;
import dev.nirlvy.locationlab.core.CallbackCheck;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.DeliveryCheck;
import dev.nirlvy.locationlab.core.LocationMode;
import java.io.FileDescriptor;
import java.io.PrintWriter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Opt-in, read-only companion to one timed simulation. Never keeps the phone awake. */
public final class TimedProbeService extends Service {
  private static final String STOP = "stop";
  private static volatile String live;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private ProbeStream stream;
  private CallbackCheck checks;
  private Coordinate target;
  private PowerManager power;
  private long deadline, applied;
  private boolean running, checking, rootTrial;
  private int marked;
  private final Runnable watch =
      new Runnable() {
        @Override
        public void run() {
          if (!running) return;
          long now = SystemClock.elapsedRealtime();
          if (now >= deadline) {
            finish("计时结束");
            return;
          }
          if (!AccessChecks.read(TimedProbeService.this).ready(false)) {
            finish("定位权限或系统定位已关闭");
            return;
          }
          if (!checking) {
            checking = true;
            worker.execute(
                () -> {
                  Bundle reply;
                  try {
                    reply = ProbeActivity.sessionInfo(TimedProbeService.this);
                  } catch (RuntimeException unreachable) {
                    reply = null;
                  }
                  Bundle result = reply;
                  long readAt = SystemClock.elapsedRealtime();
                  handler.post(() -> verify(result, readAt));
                });
          }
          handler.postDelayed(this, Math.min(1000, deadline - now));
        }
      };

  static boolean active() {
    return live != null;
  }

  static String report(Context context) {
    String latest = live;
    return latest != null
        ? latest
        : context.getSharedPreferences("probe", MODE_PRIVATE).getString("summary", "");
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int id) {
    if (intent == null || STOP.equals(intent.getAction())) {
      finish("已停止验证");
      return START_NOT_STICKY;
    }
    if (running) return START_NOT_STICKY;
    running = true;
    live = "正在核对限时会话…";
    try {
      long now = SystemClock.elapsedRealtime();
      rootTrial = intent.getBooleanExtra("root_trial", false);
      deadline = intent.getLongExtra("trial_deadline", 0);
      applied = intent.getLongExtra("applied", 0);
      checks = new CallbackCheck(now, applied, deadline);
      power = getSystemService(PowerManager.class);
      getSystemService(NotificationManager.class)
          .createNotificationChannel(
              new NotificationChannel("test", "限时后台验证", NotificationManager.IMPORTANCE_LOW));
      PendingIntent stop =
          PendingIntent.getService(
              this,
              1,
              new Intent(this, TimedProbeService.class).setAction(STOP),
              PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      PendingIntent open =
          PendingIntent.getActivity(
              this,
              2,
              new Intent(this, ProbeActivity.class),
              PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      Notification notification =
          new Notification.Builder(this, "test")
              .setSmallIcon(R.drawable.ic_location)
              .setContentTitle("定点接收端正在核对回调")
              .setContentText("跟随本次限时测试，结束后自动停止")
              .setContentIntent(open)
              .addAction(new Notification.Action.Builder(null, "停止验证", stop).build())
              .setOngoing(true)
              .build();
      if (Build.VERSION.SDK_INT >= 29)
        startForeground(2, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
      else startForeground(2, notification);
      watch.run();
    } catch (RuntimeException failure) {
      finish("启动失败，请检查定位授权和测试剩余时间（" + failure.getClass().getSimpleName() + "）");
    }
    return START_NOT_STICKY;
  }

  private void verify(Bundle info, long readAt) {
    if (!running) return;
    checking = false;
    long now = SystemClock.elapsedRealtime();
    if (now - readAt > 1000) {
      // A result queued before this process was frozen can no longer confirm the session.
      handler.removeCallbacks(watch);
      watch.run();
      return;
    }
    if (info == null
        || (rootTrial
            ? !info.getBoolean("root_trial")
                || LocationMode.from(info.getString("mode")) != LocationMode.ROOT
            : !LocationMode.hasMockOutput(info.getString("mode")))
        || !checks.confirm(
            now,
            info.getBoolean("session_active"),
            info.getLong("beat"),
            info.getLong("applied"),
            info.getLong("trial_deadline"))) {
      finish("定点会话已结束、中断或换点");
      return;
    }
    if (stream == null) {
      target = new Coordinate(info.getDouble("lat"), info.getDouble("lon"));
      stream = new ProbeStream(this, this::receive, this::subscriptionsChanged);
      stream.start();
    }
    if (running) live = summary();
  }

  private void subscriptionsChanged() {
    if (!running) return;
    for (String name : stream.channels) checks.expect(name);
    if (!stream.canReceive()) finish("没有可用的定位来源");
  }

  private void receive(String source, Location fix) {
    long now = SystemClock.elapsedRealtime();
    if (!running || now >= deadline) return;
    float[] distance = new float[1];
    Location.distanceBetween(
        target.latitude(), target.longitude(), fix.getLatitude(), fix.getLongitude(), distance);
    long recorded = fix.getElapsedRealtimeNanos() / 1_000_000;
    boolean mock = LocationSources.mock(fix);
    if (rootTrial && mock) marked++;
    checks.record(
        source,
        now,
        !power.isInteractive(),
        rootTrial
            ? DeliveryCheck.compareFix(now, applied, recorded, distance[0])
            : DeliveryCheck.classify(now, applied, recorded, mock, distance[0]));
  }

  private String summary() {
    if (checks == null || stream == null) return "";
    String details = checks.report(SystemClock.elapsedRealtime());
    if (rootTrial) details = "纯 Root · 收到带模拟标记的回调 " + marked + " 次\n" + details;
    if (!stream.unavailable.isEmpty()) details += "\n" + String.join(" · ", stream.unavailable);
    if (!stream.cleanupWarning.isEmpty()) details += "\n" + stream.cleanupWarning;
    return details;
  }

  private void cleanup(String reason) {
    if (!running) return;
    running = false;
    handler.removeCallbacks(watch);
    if (stream != null) stream.close();
    target = null;
    String report = summary();
    getSharedPreferences("probe", MODE_PRIVATE)
        .edit()
        .putString("summary", report.isEmpty() ? reason : reason + "\n" + report)
        .apply();
    live = null;
  }

  private void finish(String reason) {
    cleanup(reason);
    stopForeground(STOP_FOREGROUND_REMOVE);
    stopSelf();
  }

  @Override
  public void onDestroy() {
    cleanup("已停止验证");
    worker.shutdownNow();
    super.onDestroy();
  }

  @Override
  protected void dump(FileDescriptor fd, PrintWriter out, String[] args) {
    out.println(report(this));
  }

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }
}
