package dev.nirlvy.locationlab;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.os.SystemClock;
import android.view.View;
import android.widget.*;
import dev.nirlvy.locationlab.access.UiKit;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.CoordinateSystem;
import dev.nirlvy.locationlab.core.DeliveryCheck;

/** Launch a normal map home screen so that verification exercises its own location button. */
final class CompatibilityDialog {
  // Fixed public map marker for repeatable tests; never save it as the user's map selection.
  static final Coordinate EXAMPLE = CoordinateSystem.GCJ02.parse("116.314179", "40.023595");
  static final String EXAMPLE_NAME = "北京体育大学西门";

  interface StartTest {
    void start(int seconds, Coordinate point, boolean useExample);
  }

  private final Activity activity;
  private final UiKit ui;

  CompatibilityDialog(Activity activity, UiKit ui) {
    this.activity = activity;
    this.ui = ui;
  }

  void show(
      SharedPreferences config,
      Coordinate selection,
      boolean root,
      StartTest start,
      Runnable stop,
      Runnable launchProbe) {
    ScrollView scroll = new ScrollView(activity);
    LinearLayout column = new LinearLayout(activity);
    column.setOrientation(LinearLayout.VERTICAL);
    column.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(4));
    scroll.addView(column);
    AlertDialog dialog =
        ui.dialog().setTitle("兼容性测试").setView(scroll).setPositiveButton("关闭", null).create();

    CheckBox hold = new CheckBox(activity);
    hold.setText("熄屏时保持定位更新");
    hold.setTextColor(ui.foreground);
    hold.setTextSize(15);
    hold.setMinHeight(ui.dp(44));
    hold.setChecked(config.getBoolean(ScreenOffGuard.OPTION, true));
    hold.setOnCheckedChangeListener(
        (v, enabled) -> config.edit().putBoolean(ScreenOffGuard.OPTION, enabled).apply());
    column.addView(hold);
    column.addView(note("仅在定位运行时生效，可能增加耗电。亮屏或停止时自动释放。"));
    if (root) column.addView(note("纯 Root 测试无需选择模拟位置应用。系统模块向已有定位请求提供测试位置，请在接收端核对实际回调。"));

    CheckBox example = new CheckBox(activity);
    example.setText(activity.getString(R.string.compatibility_example_point, EXAMPLE_NAME));
    example.setTextColor(ui.foreground);
    example.setTextSize(15);
    example.setMinHeight(ui.dp(44));
    column.addView(example);
    TextView explanation = note("仅本轮使用示例点，保留首页选点和收藏。");
    explanation.setVisibility(View.GONE);
    example.setOnCheckedChangeListener(
        (v, checked) -> explanation.setVisibility(checked ? View.VISIBLE : View.GONE));
    column.addView(explanation);
    LinearLayout tests = row(column);
    for (int minutes : new int[] {1, 3}) {
      Button button = action(tests, "测试 " + minutes + " 分钟");
      button.setBackground(ui.ripple(ui.tint, 14));
      button.setTextColor(ui.accent);
      button.setOnClickListener(
          v -> {
            if (SessionStore.running()) return;
            dialog.dismiss();
            boolean useExample = example.isChecked();
            start.start(minutes * 60, useExample ? EXAMPLE : selection, useExample);
          });
    }
    Button end = ui.button("停止测试");
    end.setOnClickListener(
        v -> {
          dialog.dismiss();
          stop.run();
        });
    column.addView(end, new LinearLayout.LayoutParams(-1, -2));

    TextView hint = note("");
    column.addView(hint);
    LinearLayout maps = row(column);
    addMap(maps, "高德", "com.autonavi.minimap");
    addMap(maps, "百度", "com.baidu.BaiduMap");
    addMap(maps, "腾讯", "com.tencent.map");
    column.addView(note("切后台或熄屏后，回到地图点「我的位置」，核对蓝点和附近地标。"));
    column.addView(note("QQ 聊天里打开「发送位置」预览，点地图右下角准星，等几秒再核对选中的地点。无需发送。"));

    Button probe = ui.button("打开接收端验证后台回调");
    probe.setOnClickListener(v -> launchProbe.run());
    column.addView(probe, new LinearLayout.LayoutParams(-1, -2));
    boolean hasProbe =
        activity.getPackageManager().getLaunchIntentForPackage(SessionStore.PROBE) != null;
    TextView heading = ui.text("", 15);
    ui.medium(heading);
    heading.setPadding(0, ui.dp(10), 0, ui.dp(6));
    column.addView(heading);
    TextView result = ui.text("", 13);
    result.setLineSpacing(ui.dp(4), 1);
    result.setTextIsSelectable(true);
    column.addView(result);
    TextView help = note("");
    column.addView(help);

    Runnable refresh =
        new Runnable() {
          @Override
          public void run() {
            if (!dialog.isShowing()) return;
            boolean running = SessionStore.running();
            DeliveryCheck trial = SessionStore.trial;
            long now = SystemClock.elapsedRealtime();
            hold.setEnabled(!running);
            example.setVisibility(running ? View.GONE : View.VISIBLE);
            explanation.setVisibility(!running && example.isChecked() ? View.VISIBLE : View.GONE);
            tests.setVisibility(running ? View.GONE : View.VISIBLE);
            end.setVisibility(trial == null ? View.GONE : View.VISIBLE);
            probe.setVisibility(trial != null && hasProbe ? View.VISIBLE : View.GONE);
            hint.setText(
                trial != null
                    ? (SessionStore.trialUsesExample ? EXAMPLE_NAME + " · " : "")
                        + "剩余 "
                        + trial.remainingSeconds(now)
                        + " 秒，结束后自动停止模拟。"
                    : running ? "正在持续模拟，停止后可启动限时测试或更改熄屏设置。" : "默认使用首页选点，计时结束自动停止模拟。灰色按钮表示未找到对应地图。");
            String report =
                trial == null
                    ? SessionStore.prefs(activity).getString(CompatibilityTrial.REPORT, "")
                    : CompatibilityTrial.describe(activity, trial, now);
            help.setText(
                report.startsWith("纯 Root")
                    ? "受理次数统计系统准备投递的回调。限时验证期间，接收端暂停应用内改写，独立核对收到的位置、时间和模拟标记。"
                    : "每秒回读各系统通道。带模拟标记、数据在 3.5 秒内且距离目标不超过 1 米，计为一致。地图最终显示的地点还需单独核对。");
            heading.setText(trial == null ? "上次测试" : "本次测试");
            result.setText(report);
            int visible = report.isEmpty() ? View.GONE : View.VISIBLE;
            heading.setVisibility(visible);
            result.setVisibility(visible);
            help.setVisibility(visible);
            // Leave time for accessibility clients to inspect the live result between updates.
            if (running) column.postDelayed(this, 1600);
          }
        };
    dialog.setOnDismissListener(d -> column.removeCallbacks(refresh));
    dialog.show();
    ui.styleDialog(dialog);
    refresh.run();
  }

  private void addMap(LinearLayout row, String label, String pkg) {
    Button button = action(row, label);
    button.setContentDescription("打开" + label + "地图");
    Intent open = activity.getPackageManager().getLaunchIntentForPackage(pkg);
    button.setEnabled(open != null);
    button.setAlpha(open == null ? .45f : 1f);
    if (open != null)
      button.setOnClickListener(
          v -> {
            try {
              activity.startActivity(open);
            } catch (ActivityNotFoundException | SecurityException unavailable) {
              Toast.makeText(activity, "无法打开" + label + "地图", Toast.LENGTH_SHORT).show();
            }
          });
  }

  private LinearLayout row(LinearLayout column) {
    LinearLayout row = new LinearLayout(activity);
    column.addView(row, new LinearLayout.LayoutParams(-1, -2));
    return row;
  }

  private Button action(LinearLayout row, String label) {
    Button button = ui.button(label);
    button.setPadding(ui.dp(6), 0, ui.dp(6), 0);
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
    if (row.getChildCount() > 0) params.leftMargin = ui.dp(8);
    row.addView(button, params);
    return button;
  }

  private TextView note(String value) {
    TextView note = ui.text(value, 13);
    note.setTextColor(ui.muted);
    note.setLineSpacing(ui.dp(3), 1);
    note.setPadding(0, ui.dp(6), 0, ui.dp(10));
    return note;
  }
}
