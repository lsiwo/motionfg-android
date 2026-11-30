package dev.lsiwo.motionfg;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Build;
import android.view.Display;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.os.PowerManager;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Experimental Root Edition dashboard. Root changes are opt-in and narrowly scoped. */
public final class RootDiagnosticsActivity extends Activity {
    private static final String ROOT_PREFS = "root_settings";
    private static final String ROOT_GRANTED = "root_access_granted";
    private static final String RENDER_PRIORITY = "root_render_priority";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private TextView status;
    private Button refresh;
    private Button priority;
    private Button sampleStock, sampleRoot, compareSamples;
    private boolean rootGranted;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xFF080D12);
        getWindow().setNavigationBarColor(0xFF080D12);
        rootGranted = getSharedPreferences(ROOT_PREFS, MODE_PRIVATE).getBoolean(ROOT_GRANTED, false);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(18), dp(20), dp(20));
        page.setBackgroundColor(0xFF080D12);

        TextView title = new TextView(this);
        title.setText("MOTION FG ROOT");
        title.setTextColor(0xFF8CF5D2);
        title.setTextSize(12);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLetterSpacing(0.12f);
        page.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("EXPERIMENTAL 0.1.1  •  MAGISK");
        subtitle.setTextColor(0xFFB5C6C1);
        subtitle.setTextSize(11);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
        subParams.topMargin = dp(6);
        subParams.bottomMargin = dp(16);
        page.addView(subtitle, subParams);

        TextView safety = new TextView(this);
        safety.setText("Root diagnostics are read-only. Optional render priority changes only MotionFG's own GPU worker to nice -4 during capture and restores its previous value when capture stops. No game process, CPU/GPU clock, governor, thermal limit, SELinux setting, or kernel parameter is modified.");
        safety.setTextColor(0xFFE7D7A7);
        safety.setTextSize(12);
        safety.setPadding(dp(12), dp(12), dp(12), dp(12));
        safety.setBackgroundColor(0xFF20252B);
        page.addView(safety);

        refresh = new Button(this);
        refresh.setText("REQUEST ROOT / REFRESH");
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(-1, -2);
        buttonParams.topMargin = dp(14);
        page.addView(refresh, buttonParams);

        priority = new Button(this);
        LinearLayout.LayoutParams priorityParams = new LinearLayout.LayoutParams(-1, -2);
        priorityParams.topMargin = dp(8);
        page.addView(priority, priorityParams);
        updatePriorityButton();

        TextView priorityNote = new TextView(this);
        priorityNote.setText("The priority hint is applied on the next capture session. It affects only the app's MotionFG GPU thread; if that thread is unavailable or Magisk denies the command, capture continues normally.");
        priorityNote.setTextColor(0xFFB5C6C1);
        priorityNote.setTextSize(11);
        priorityNote.setPadding(0, dp(8), 0, dp(6));
        page.addView(priorityNote);

        status = new TextView(this);
        status.setTextColor(0xFFE6F0EC);
        status.setTextSize(12);
        status.setTypeface(Typeface.MONOSPACE);
        status.setText("Tap refresh to request Magisk superuser access and collect device telemetry.");
        status.setTextIsSelectable(true);
        status.setPadding(0, dp(18), 0, dp(24));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(status);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        scrollParams.topMargin = dp(6);
        page.addView(scroll, scrollParams);

        Button back = new Button(this);
        back.setText("BACK");
        back.setOnClickListener(v -> finish());
        page.addView(back);

        setContentView(page);
        refresh.setOnClickListener(v -> refreshDiagnostics());
        priority.setOnClickListener(v -> togglePriority());

        LinearLayout samples = new LinearLayout(this);
        samples.setOrientation(LinearLayout.HORIZONTAL);
        sampleStock = new Button(this);
        sampleStock.setText("SAVE A / STOCK");
        sampleRoot = new Button(this);
        sampleRoot.setText("SAVE B / ROOT");
        samples.addView(sampleStock, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams secondSample = new LinearLayout.LayoutParams(0, -2, 1f);
        secondSample.leftMargin = dp(6);
        samples.addView(sampleRoot, secondSample);
        LinearLayout.LayoutParams sampleParams = new LinearLayout.LayoutParams(-1, -2);
        sampleParams.topMargin = dp(6);
        page.addView(samples, sampleParams);

        compareSamples = new Button(this);
        compareSamples.setText("COMPARE A / B");
        page.addView(compareSamples, new LinearLayout.LayoutParams(-1, -2));
        sampleStock.setOnClickListener(v -> saveSample(false));
        sampleRoot.setOnClickListener(v -> saveSample(true));
        compareSamples.setOnClickListener(v -> showComparison());
        refreshDiagnostics();
    }

    private void updatePriorityButton() {
        boolean enabled = getSharedPreferences(ROOT_PREFS, MODE_PRIVATE)
                .getBoolean(RENDER_PRIORITY, false);
        priority.setEnabled(rootGranted);
        priority.setText("MOTIONFG GPU THREAD PRIORITY: " + (enabled ? "ON" : "OFF"));
    }

    private void togglePriority() {
        if (!rootGranted) return;
        android.content.SharedPreferences prefs = getSharedPreferences(ROOT_PREFS, MODE_PRIVATE);
        boolean next = !prefs.getBoolean(RENDER_PRIORITY, false);
        prefs.edit().putBoolean(RENDER_PRIORITY, next).apply();
        updatePriorityButton();
        status.setText("Render-thread priority hint " + (next ? "enabled" : "disabled")
                + ". " + (next ? "It will be applied to the MotionFG GPU worker in the next capture session." :
                "The next capture will use the default scheduler priority."));
    }

    private void saveSample(boolean rootProfile) {
        if (!CaptureService.running) {
            status.setText("No active capture session. Start a game capture, then reopen Root Lab to save an FPS sample.");
            return;
        }
        boolean configured = getSharedPreferences(ROOT_PREFS, MODE_PRIVATE)
                .getBoolean(RENDER_PRIORITY, false);
        android.content.SharedPreferences activeRoot = getSharedPreferences("root_session", MODE_PRIVATE);
        boolean applied = activeRoot.getBoolean("applied", false)
                && activeRoot.getInt("pid", -1) == android.os.Process.myPid();
        if (configured != rootProfile || applied != rootProfile) {
            status.setText(rootProfile
                    ? "The Root profile is not active in this capture. Enable it and start a new capture session."
                    : "This capture is using the Root priority hint. Disable it and start a new capture session for the stock sample.");
            return;
        }
        long age = System.currentTimeMillis() - CaptureService.latestRatesAt;
        if (CaptureService.latestRatesAt <= 0L || age < 0L || age > 3000L) {
            status.setText("FPS telemetry is not fresh yet. Keep the game running for a few seconds and try again.");
            return;
        }
        String prefix = rootProfile ? "root" : "stock";
        float refreshRate = currentDisplayRate();
        int thermal = currentThermalStatus();
        android.content.SharedPreferences samples = getSharedPreferences("root_benchmark", MODE_PRIVATE);
        samples.edit()
                .putInt(prefix + "_game_fps", CaptureService.latestGameFps)
                .putInt(prefix + "_output_fps", CaptureService.latestOutputFps)
                .putFloat(prefix + "_display_hz", refreshRate)
                .putInt(prefix + "_thermal", thermal)
                .putLong(prefix + "_timestamp", System.currentTimeMillis())
                .apply();
        status.setText("Saved " + (rootProfile ? "B / ROOT" : "A / STOCK")
                + "\nSource FPS: " + CaptureService.latestGameFps
                + "\nOutput FPS: " + CaptureService.latestOutputFps
                + "\nDisplay: " + formatRate(refreshRate) + " Hz"
                + "\nThermal status: " + thermalLabel(thermal)
                + "\n\nFor a fair comparison, use the same game scene, resolution, refresh rate and similar starting temperature.");
    }

    private void showComparison() {
        android.content.SharedPreferences samples = getSharedPreferences("root_benchmark", MODE_PRIVATE);
        long stockTime = samples.getLong("stock_timestamp", 0L);
        long rootTime = samples.getLong("root_timestamp", 0L);
        if (stockTime == 0L || rootTime == 0L) {
            status.setText("Both samples are required. Save A / STOCK with the priority hint disabled, then save B / ROOT with it enabled during a separate capture.");
            return;
        }
        int stockGame = samples.getInt("stock_game_fps", 0);
        int rootGame = samples.getInt("root_game_fps", 0);
        int stockOutput = samples.getInt("stock_output_fps", 0);
        int rootOutput = samples.getInt("root_output_fps", 0);
        float stockDisplay = samples.getFloat("stock_display_hz", 0f);
        float rootDisplay = samples.getFloat("root_display_hz", 0f);
        int inputDelta = rootGame - stockGame;
        int outputDelta = rootOutput - stockOutput;
        boolean matched = Math.abs(inputDelta) <= 2 && Math.abs(rootDisplay - stockDisplay) <= 0.5f;
        status.setText("A / STOCK  " + new java.util.Date(stockTime) + "\n"
                + "Source FPS: " + stockGame + "   Output FPS: " + stockOutput
                + "   Display: " + formatRate(stockDisplay) + " Hz\n"
                + "Thermal: " + thermalLabel(samples.getInt("stock_thermal", -1))
                + "\n\nB / ROOT  " + new java.util.Date(rootTime) + "\n"
                + "Source FPS: " + rootGame + "   Output FPS: " + rootOutput
                + "   Display: " + formatRate(rootDisplay) + " Hz\n"
                + "Thermal: " + thermalLabel(samples.getInt("root_thermal", -1))
                + "\n\nDELTA\nSource: " + signed(inputDelta) + " FPS"
                + "\nOutput: " + signed(outputDelta) + " FPS"
                + "\n\n" + (matched
                        ? "Input rate and display refresh are reasonably matched. This is still a manual A/B sample, not a controlled benchmark."
                        : "NOT MATCHED: source FPS or display refresh differs. Repeat both samples in the same scene before drawing conclusions."));
    }

    private float currentDisplayRate() {
        try {
            return getSystemService(WindowManager.class).getDefaultDisplay().getRefreshRate();
        } catch (Exception ignored) { return 0f; }
    }

    private int currentThermalStatus() {
        if (Build.VERSION.SDK_INT < 29) return -1;
        try { return getSystemService(PowerManager.class).getCurrentThermalStatus(); }
        catch (Exception ignored) { return -1; }
    }

    private static String thermalLabel(int value) {
        String[] labels = {"NONE", "LIGHT", "MODERATE", "SEVERE", "CRITICAL", "EMERGENCY", "SHUTDOWN"};
        return value >= 0 && value < labels.length ? labels[value] : "unavailable (" + value + ")";
    }

    private static String formatRate(float value) {
        return String.format(java.util.Locale.US, "%.1f", value);
    }

    private static String signed(int value) {
        return value > 0 ? "+" + value : String.valueOf(value);
    }

    private void refreshDiagnostics() {
        refresh.setEnabled(false);
        status.setText("Waiting for Magisk… approve the superuser request if it appears.\n\nCollecting read-only telemetry.");
        worker.execute(() -> {
            String root = RootAccess.collect(android.os.Process.myPid());
            boolean granted = root.startsWith("ROOT GRANTED");
            getSharedPreferences(ROOT_PREFS, MODE_PRIVATE).edit()
                    .putBoolean(ROOT_GRANTED, granted)
                    .apply();
            String report = root + "\n\n=== ANDROID RUNTIME ===\n"
                    + "SDK: " + Build.VERSION.SDK_INT + "\n"
                    + "Build: " + Build.DISPLAY + "\n"
                    + "Display refresh: " + displayRate() + " Hz\n"
                    + "Thermal status: " + thermalStatus();
            runOnUiThread(() -> {
                rootGranted = granted;
                updatePriorityButton();
                status.setText(report);
                refresh.setEnabled(true);
            });
        });
    }

    private String displayRate() {
        try {
            Display display = getSystemService(WindowManager.class).getDefaultDisplay();
            return String.format(java.util.Locale.US, "%.1f", display.getRefreshRate());
        } catch (Exception ignored) { return "unavailable"; }
    }

    private String thermalStatus() {
        if (Build.VERSION.SDK_INT < 29) return "API unavailable";
        try {
            int value = getSystemService(PowerManager.class).getCurrentThermalStatus();
            String[] labels = {"NONE", "LIGHT", "MODERATE", "SEVERE", "CRITICAL", "EMERGENCY", "SHUTDOWN"};
            return value >= 0 && value < labels.length ? labels[value] : String.valueOf(value);
        } catch (Exception ignored) { return "unavailable"; }
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
