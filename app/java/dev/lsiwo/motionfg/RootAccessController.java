package dev.lsiwo.motionfg;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Launcher-scoped access selection; root checks never run in the rendering thread. */
final class RootAccessController {
    private final Activity activity;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Future<?> pending;
    private AlertDialog dialog;
    private RootAccessProbe.Result result;
    private int generation;
    private boolean closed;

    RootAccessController(Activity activity) { this.activity = activity; }

    void show() {
        if (closed || activity.isFinishing() || activity.isDestroyed() || dialog != null) return;
        dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.access_mode)
                .setMessage(message())
                .setPositiveButton(R.string.access_connect, null)
                .setNeutralButton(R.string.access_standard, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnDismissListener(d -> {
            cancelPending();
            dialog = null;
        });
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> connect());
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            cancelPending();
            result = null;
            refresh();
        });
    }

    private void connect() {
        if (closed || pending != null || dialog == null) return;
        result = null;
        final int token = ++generation;
        dialog.setMessage(activity.getString(R.string.access_checking));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        pending = worker.submit(() -> {
            RootAccessProbe.Result checked = RootAccessProbe.run();
            main.post(() -> {
                if (closed || generation != token || dialog == null) return;
                pending = null;
                result = checked;
                refresh();
            });
        });
    }

    private void refresh() {
        if (dialog == null) return;
        dialog.setMessage(message());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
    }

    private String message() {
        String base = activity.getString(R.string.access_description);
        if (result == null) return base + "\n\n" + activity.getString(R.string.access_standard_active);
        int status;
        switch (result.status) {
            case READY: status = R.string.access_ready; break;
            case NO_ROOT: status = R.string.access_no_root; break;
            case NO_MAGISK: status = R.string.access_no_magisk; break;
            case MODULE_MISSING: status = R.string.access_module_missing; break;
            case MODULE_INACTIVE: status = R.string.access_module_inactive; break;
            case INCOMPATIBLE: status = R.string.access_incompatible; break;
            case TIMEOUT: status = R.string.access_timeout; break;
            default: status = R.string.access_failed;
        }
        String text = base + "\n\n" + activity.getString(status);
        if (result.status != RootAccessProbe.Status.READY)
            return text + "\n" + activity.getString(R.string.access_standard_active);
        text += "\n" + activity.getString(R.string.access_magisk_version, result.magiskVersion);
        if (!result.gpuClockHz.isEmpty())
            text += "\n" + activity.getString(R.string.access_gpu_clock, result.gpuClockHz);
        return text;
    }

    private void cancelPending() {
        generation++;
        if (pending != null) {
            pending.cancel(true);
            pending = null;
        }
    }

    void close() {
        if (closed) return;
        closed = true;
        cancelPending();
        result = null;
        worker.shutdownNow();
        main.removeCallbacksAndMessages(null);
        if (dialog != null) dialog.dismiss();
    }
}
