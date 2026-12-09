package dev.nirlvy.locationlab.access;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;

/** Shared system-font, rounded-surface styling for the map and search screens. */
public final class UiKit {
  public final Context context;
  public final boolean dark;
  public final int background, surface, control, foreground, muted, accent, tint;

  public UiKit(Context context) {
    this.context = context;
    dark = (context.getResources().getConfiguration().uiMode & 0x30) == 0x20;
    background = Color.parseColor(dark ? "#101114" : "#F3F4F6");
    surface = Color.parseColor(dark ? "#1D1F24" : "#FFFFFF");
    control = Color.parseColor(dark ? "#2A2D34" : "#F0F2F5");
    foreground = Color.parseColor(dark ? "#F4F5F7" : "#17191D");
    muted = Color.parseColor(dark ? "#A9ADB7" : "#737984");
    accent = Color.parseColor(dark ? "#6DA2FF" : "#3478F6");
    tint = Color.parseColor(dark ? "#263752" : "#EAF1FF");
  }

  public int dp(float n) {
    return Math.round(n * context.getResources().getDisplayMetrics().density);
  }

  public TextView text(String label, int size) {
    TextView text = new TextView(context);
    text.setText(label);
    text.setTextSize(size);
    text.setTextColor(foreground);
    text.setIncludeFontPadding(false);
    return text;
  }

  public void medium(TextView text) {
    text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
  }

  public GradientDrawable shape(int color, int radius) {
    GradientDrawable shape = new GradientDrawable();
    shape.setColor(color);
    shape.setCornerRadius(dp(radius));
    return shape;
  }

  public Drawable ripple(int color, int radius) {
    return new RippleDrawable(
        ColorStateList.valueOf(dark ? 0x22FFFFFF : 0x15000000), shape(color, radius), null);
  }

  public Button button(String label) {
    Button button = new Button(context);
    button.setText(label);
    button.setAllCaps(false);
    button.setTextSize(14);
    medium(button);
    button.setTextColor(foreground);
    button.setMinWidth(0);
    button.setMinimumWidth(0);
    button.setMinHeight(dp(44));
    button.setMinimumHeight(dp(44));
    button.setPadding(dp(14), 0, dp(14), 0);
    button.setBackgroundTintList(null);
    button.setBackground(ripple(control, 16));
    button.setStateListAnimator(null);
    return button;
  }

  public void input(EditText field) {
    field.setTextSize(16);
    field.setTextColor(foreground);
    field.setHintTextColor(muted);
    field.setPadding(dp(16), dp(10), dp(16), dp(10));
    field.setBackgroundTintList(null);
    field.setBackground(shape(control, 16));
    field.setSingleLine(true);
  }

  public android.app.AlertDialog.Builder dialog() {
    return new android.app.AlertDialog.Builder(context) {
      @Override
      public android.app.AlertDialog show() {
        android.app.AlertDialog dialog = super.show();
        styleDialog(dialog);
        return dialog;
      }
    };
  }

  public void styleDialog(android.app.AlertDialog dialog) {
    Window window = dialog.getWindow();
    if (window != null) {
      window.setBackgroundDrawable(shape(surface, 28));
      int available = context.getResources().getDisplayMetrics().widthPixels - dp(32);
      window.setLayout(Math.min(available, dp(480)), ViewGroup.LayoutParams.WRAP_CONTENT);
    }
    TextView message = dialog.findViewById(android.R.id.message);
    if (message != null) {
      message.setTextColor(muted);
      message.setTextSize(14);
      message.setLineSpacing(dp(3), 1f);
    }
    for (int role : new int[] {-1, -2, -3}) {
      Button button = dialog.getButton(role);
      if (button == null || button.getVisibility() != View.VISIBLE) continue;
      button.setAllCaps(false);
      button.setTextSize(14);
      medium(button);
      button.setTextColor(role == -1 ? accent : foreground);
      button.setBackgroundTintList(null);
      button.setBackground(ripple(role == -1 ? tint : control, 16));
      button.setMinHeight(dp(44));
      button.setMinimumHeight(dp(44));
      button.setPadding(dp(18), 0, dp(18), 0);
      button.setStateListAnimator(null);
      if (button.getLayoutParams() instanceof ViewGroup.MarginLayoutParams margins) {
        margins.height = dp(44);
        margins.setMargins(dp(4), 0, dp(4), 0);
        button.setLayoutParams(margins);
      }
    }
  }

  public ImageButton icon(String kind, String description, Runnable action) {
    ImageButton button = new ImageButton(context);
    button.setImageDrawable(glyph(kind, foreground));
    button.setPadding(dp(12), dp(12), dp(12), dp(12));
    button.setBackground(ripple(surface, 16));
    button.setContentDescription(description);
    button.setOnClickListener(v -> action.run());
    return button;
  }

  public Drawable glyph(String kind, int color) {
    return new Drawable() {
      private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

      public void draw(Canvas canvas) {
        int save = canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.8f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        switch (kind) {
          case "search" -> {
            canvas.drawCircle(10.5f, 10.5f, 6.5f, p);
            canvas.drawLine(15.5f, 15.5f, 21, 21, p);
          }
          case "back" -> {
            canvas.drawLine(19, 12, 5, 12, p);
            canvas.drawLine(5, 12, 11, 6, p);
            canvas.drawLine(5, 12, 11, 18, p);
          }
          case "close" -> {
            canvas.drawLine(7, 7, 17, 17, p);
            canvas.drawLine(17, 7, 7, 17, p);
          }
          case "settings" -> {
            canvas.drawCircle(12, 12, 7, p);
            canvas.drawCircle(12, 12, 2.5f, p);
            for (int i = 0; i < 8; i++) {
              canvas.save();
              canvas.rotate(i * 45, 12, 12);
              canvas.drawLine(12, 2, 12, 5, p);
              canvas.restore();
            }
          }
          default -> {
            canvas.drawCircle(12, 12, 7, p);
            canvas.drawCircle(12, 12, 2.5f, p);
            canvas.drawLine(12, 1, 12, 5, p);
            canvas.drawLine(12, 19, 12, 23, p);
            canvas.drawLine(1, 12, 5, 12, p);
            canvas.drawLine(19, 12, 23, 12, p);
          }
        }
        canvas.restoreToCount(save);
      }

      public void setAlpha(int alpha) {
        p.setAlpha(alpha);
      }

      public void setColorFilter(ColorFilter filter) {
        p.setColorFilter(filter);
      }

      public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
      }
    };
  }

  public void window(Activity activity, View root, boolean keyboard) {
    activity.getWindow().setStatusBarColor(Color.TRANSPARENT);
    activity.getWindow().setNavigationBarColor(Color.TRANSPARENT);
    if (android.os.Build.VERSION.SDK_INT >= 29)
      activity.getWindow().setNavigationBarContrastEnforced(false);
    if (android.os.Build.VERSION.SDK_INT < 30) {
      activity.getWindow().getDecorView().setSystemUiVisibility(
          dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
      root.setOnApplyWindowInsetsListener((view, insets) -> {
        view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
            insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
        return insets;
      });
      root.requestApplyInsets();
      return;
    }
    activity
        .getWindow()
        .getInsetsController()
        .setSystemBarsAppearance(
            dark
                ? 0
                : WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
    root.setOnApplyWindowInsetsListener(
        (view, insets) -> {
          var bars =
              insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
          int bottom =
              keyboard
                  ? Math.max(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom)
                  : bars.bottom;
          view.setPadding(bars.left, bars.top, bars.right, bottom);
          return insets;
        });
    root.requestApplyInsets();
  }
}
