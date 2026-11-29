package dev.lsiwo.motionfg;

import android.content.Context;

import android.app.Activity;
import android.os.Bundle;
import android.os.PerformanceHintManager;
import android.view.Display;
import android.view.View;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Switch;

public final class DemoActivity extends Activity {
    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLocale.wrap(base));
    }


    private MotionEngine engine;
    private TextView meter, color;
    private int factor, targetFps;
    private boolean adaptive;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        RenderSettings settings = RenderSettings.read(getSharedPreferences("settings", MODE_PRIVATE));
        factor = settings.factor;
        targetFps = settings.targetFps;
        adaptive = settings.adaptive;
        getWindow().setDecorFitsSystemWindows(false);
        WindowInsetsController bars = getWindow().getInsetsController();
        if (bars != null) {
            bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            bars.hide(WindowInsets.Type.systemBars());
        }
        if (settings.hdr == RenderSettings.HDR10) {
            getWindow().setColorMode(android.content.pm.ActivityInfo.COLOR_MODE_HDR);
        }
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Ui.DARK);
        SurfaceView surface = new SurfaceView(this);
        frame.addView(surface, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout top = new LinearLayout(this);
        int pad = Ui.dp(this, 12);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(pad, pad, pad, 0);
        top.addView(Ui.button(this, AppText.get(R.string.back), false, this::finish));
        meter = Ui.text(this, "— / — FPS", 17, Ui.INK, true);
        meter.setGravity(Gravity.CENTER);
        top.addView(meter, new LinearLayout.LayoutParams(0, -2, 1));
        color = Ui.text(this, "", 13, Ui.LIME, true);
        top.addView(color);
        frame.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        LinearLayout controls = Ui.vertical(this);
        controls.setPadding(pad, 0, pad, pad);
        final LinearLayout[] multipliersRef = new LinearLayout[1];
        final TextView[] targetChoiceRef = new TextView[1];
        Switch adaptiveSwitch = Ui.switcher(this, AppText.get(R.string.adaptive_generation), adaptive, enabled -> {
            adaptive = enabled;
            if (multipliersRef[0] != null) multipliersRef[0].setVisibility(adaptive ? View.GONE : View.VISIBLE);
            if (targetChoiceRef[0] != null) targetChoiceRef[0].setVisibility(adaptive ? View.VISIBLE : View.GONE);
            if (engine != null) engine.setDemoOutputMode(adaptive, targetFps);
        });
        Ui.add(controls, Ui.switchRow(this, AppText.get(R.string.adaptive_generation),
                AppText.get(R.string.adaptive_generation_hint), adaptiveSwitch), 3);
        TextView targetChoice = Ui.options(this, AppText.get(R.string.output_fps_target),
                Ui.outputRateLabels(), Ui.OUTPUT_RATES, targetFps, value -> {
                    targetFps = value;
                    engine.setDemoOutputMode(adaptive, targetFps);
                });
        targetChoiceRef[0] = targetChoice;
        targetChoice.setVisibility(adaptive ? View.VISIBLE : View.GONE);
        Ui.add(controls, targetChoice, 3);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout multipliers = Ui.pills(this, Ui.factorLabels(), Ui.FACTOR_VALUES, factor, value -> {
            factor = value;
            engine.setDemoSettings(factor);
        });
        multipliersRef[0] = multipliers;
        row.addView(multipliers, new LinearLayout.LayoutParams(0, -2, 1));
        Ui.add(controls, row, 0);
        multipliers.setVisibility(adaptive ? View.GONE : View.VISIBLE);
        frame.addView(controls, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        engine = new MotionEngine(getAssets(), settings, true, ColorSignal.displayHdr10(getDisplay()),
                new MotionEngine.Listener() {
            @Override public void failed(String why) { runOnUiThread(() -> meter.setText(why)); }
            @Override public void rates(int game, int output) {
                runOnUiThread(() -> meter.setText(RenderSettings.meter(game, output)));
            }
            @Override public void colorMode(int mode) { runOnUiThread(() -> color.setText(ColorSignal.outputLabel(mode))); }
        }, getSystemService(PerformanceHintManager.class),
                getSystemService(android.app.ActivityManager.class) != null
                        ? getSystemService(android.app.ActivityManager.class).getMemoryClass() : 128,
                getSystemService(android.app.ActivityManager.class) != null
                        && getSystemService(android.app.ActivityManager.class).isLowRamDevice());
        android.graphics.Rect bounds = getWindowManager().getMaximumWindowMetrics().getBounds();
        engine.setSourceSize(bounds.width(), bounds.height(), null);
        surface.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder holder) {
                Display d = surface.getDisplay();
                engine.setOutput(holder.getSurface(), d == null ? 60f : d.getRefreshRate(), rateLimit(d));
            }
            @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
                Display d = surface.getDisplay();
                engine.resizeOutput(holder.getSurface(), w, h, d == null ? 0 : d.getRefreshRate());
            }
            @Override public void surfaceDestroyed(SurfaceHolder holder) { engine.detachOutput(); }
        });
        setContentView(frame);
    }

    static float rateLimit(Display display) {
        if (display == null) return 60f;
        float rate = display.getRefreshRate();
        for (Display.Mode mode : display.getSupportedModes()) rate = Math.max(rate, mode.getRefreshRate());
        return rate;
    }

    @Override protected void onDestroy() {
        if (engine != null) engine.close();
        super.onDestroy();
    }
}
