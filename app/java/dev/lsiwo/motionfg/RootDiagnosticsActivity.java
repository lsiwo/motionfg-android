package dev.lsiwo.motionfg;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Build;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.view.Display;
import android.view.WindowManager;
import android.os.PowerManager;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Experimental Root Edition dashboard. All privileged probes are read-only. */
public final class RootDiagnosticsActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private TextView status;
    private Button refresh;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xFF080D12);
        getWindow().setNavigationBarColor(0xFF080D12);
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
        safety.setText("Read-only system diagnostics. This build does not change CPU/GPU clocks, governors, thermal limits, SELinux, or kernel parameters.");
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
        scrollParams.topMargin = dp(10);
        page.addView(scroll, scrollParams);

        Button back = new Button(this);
        back.setText("BACK");
        back.setOnClickListener(v -> finish());
        page.addView(back);

        setContentView(page);
        refresh.setOnClickListener(v -> refreshDiagnostics());
        refreshDiagnostics();
    }

    private void refreshDiagnostics() {
        refresh.setEnabled(false);
        status.setText("Waiting for Magisk… approve the superuser request if it appears.\n\nCollecting read-only telemetry.");
        worker.execute(() -> {
            String root = RootAccess.collect();
            String report = root + "\n\n=== ANDROID RUNTIME ===\n"
                    + "SDK: " + Build.VERSION.SDK_INT + "\n"
                    + "Build: " + Build.DISPLAY + "\n"
                    + "Display refresh: " + displayRate() + " Hz\n"
                    + "Thermal status: " + thermalStatus();
            runOnUiThread(() -> {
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
