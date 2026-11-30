package dev.lsiwo.motionfg;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Magisk bridge for read-only telemetry and one narrowly-scoped render-thread hint. */
final class RootAccess {
    private static final String GPU_THREAD_NAME = "MotionFG GPU";
    private static final String DIAGNOSTIC_PREFIX =
            "set +e; " +
            "echo '=== ROOT IDENTITY ==='; id; " +
            "echo '=== DEVICE ==='; " +
            "echo MODEL: $(getprop ro.product.manufacturer) $(getprop ro.product.model); " +
            "echo ANDROID: $(getprop ro.build.version.release) API-$(getprop ro.build.version.sdk); " +
            "echo KERNEL: $(uname -r); " +
            "echo SELINUX: $(getenforce 2>/dev/null); " +
            "echo '=== GPU / DEVFREQ ==='; " +
            "for f in /sys/class/kgsl/kgsl-3d0/gpuclk /sys/class/kgsl/kgsl-3d0/max_gpuclk " +
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage /sys/class/kgsl/kgsl-3d0/gpubusy; do " +
            "[ -r \"$f\" ] && echo KGSL_$(basename \"$f\")_RAW: $(cat \"$f\"); done; " +
            "for d in /sys/class/devfreq/*; do [ -d \"$d\" ] || continue; " +
            "n=unknown; [ -r \"$d/name\" ] && n=$(cat \"$d/name\"); " +
            "echo DEVFREQ_NAME: $n; " +
            "for k in cur_freq min_freq max_freq governor; do " +
            "[ -r \"$d/$k\" ] && echo DEVFREQ_${k}_RAW: $(cat \"$d/$k\"); done; done; " +
            "echo '=== CPU POLICIES (frequency values are usually kHz) ==='; " +
            "for d in /sys/devices/system/cpu/cpufreq/policy[0-9]*; do [ -d \"$d\" ] || continue; " +
            "echo POLICY: ${d##*/}; " +
            "for k in related_cpus affected_cpus scaling_governor scaling_cur_freq " +
            "cpuinfo_min_freq cpuinfo_max_freq scaling_min_freq scaling_max_freq; do " +
            "[ -r \"$d/$k\" ] && echo CPU_${k}: $(cat \"$d/$k\"); done; done; " +
            "echo '=== CPU ONLINE / APP AFFINITY ==='; " +
            "[ -r /sys/devices/system/cpu/online ] && echo CPU_ONLINE: $(cat /sys/devices/system/cpu/online); " +
            "[ -r /proc/$APP_PID/status ] && grep -E '^(Cpus_allowed_list|Mems_allowed_list):' /proc/$APP_PID/status; " +
            "echo '=== MOTIONFG RENDER THREAD ==='; found=0; " +
            "for d in /proc/$APP_PID/task/[0-9]*; do [ -r \"$d/comm\" ] || continue; " +
            "n=$(cat \"$d/comm\"); [ \"$n\" = 'MotionFG GPU' ] || continue; " +
            "tid=${d##*/}; echo GPU_THREAD_TID: $tid; " +
            "ps -o ni= -p \"$tid\" 2>/dev/null | while read v; do echo GPU_THREAD_NICE: $v; done; found=1; done; " +
            "[ $found -eq 1 ] || echo GPU_THREAD: not-running; " +
            "echo '=== THERMAL ZONES (raw values; units are kernel-specific) ==='; c=0; " +
            "for d in /sys/class/thermal/thermal_zone[0-9]*; do [ -d \"$d\" ] || continue; " +
            "t=unknown; [ -r \"$d/type\" ] && t=$(cat \"$d/type\"); " +
            "[ -r \"$d/temp\" ] || continue; echo THERMAL_ZONE: ${d##*/} TYPE=$t TEMP_RAW=$(cat \"$d/temp\"); " +
            "c=$((c+1)); [ $c -ge 16 ] && break; done";

    private RootAccess() {}

    static String collect(int appPid) {
        if (appPid <= 0) return "Invalid app process ID.";
        String script = "APP_PID=" + appPid + "; " + DIAGNOSTIC_PREFIX;
        String result = runSu(script, 30);
        if (result.isEmpty()) return "No output from su. Is Magisk installed and root permission granted?";
        if (!result.contains("uid=0")) return "Root was not granted. Magisk may have denied this app.\n\n" + result;
        return "ROOT GRANTED\n\n" + result;
    }

    /**
     * Applies a modest nice=-4 hint only to the named MotionFG GPU HandlerThread.
     * The old value is returned so CaptureService can restore it at session end.
     */
    static String boostRenderThread(int pid, int tid) {
        if (pid <= 0 || tid <= 0) return "INVALID_TARGET";
        String script =
                "set +e; " +
                "pid=" + pid + "; tid=" + tid + "; d=/proc/$pid/task/$tid; " +
                "[ -r \"$d/comm\" ] || { echo THREAD_NOT_FOUND; exit 0; }; " +
                "name=$(cat \"$d/comm\"); " +
                "[ \"$name\" = 'MotionFG GPU' ] || { echo THREAD_NAME_MISMATCH; exit 0; }; " +
                "stat_line=$(cat \"$d/stat\"); rest=${stat_line##*) }; set -- $rest; old_nice=${17}; " +
                "case \"$old_nice\" in ''|*[!0-9-]*) echo NICE_PARSE_FAILED; exit 0;; esac; " +
                "if [ \"$old_nice\" -gt -4 ]; then " +
                "renice -n -4 -p \"$tid\" >/dev/null 2>&1 || { echo RENICE_FAILED; exit 0; }; " +
                "new_nice=-4; else new_nice=$old_nice; fi; " +
                "echo ROOT_OK; echo APPLIED=1; echo OLD_NICE=$old_nice; echo NEW_NICE=$new_nice";
        return runSu(script, 5);
    }

    /** Restore is restricted to the same PID/TID and thread name recorded during apply. */
    static String restoreRenderThread(int pid, int tid, int oldNice) {
        if (pid <= 0 || tid <= 0 || oldNice < -20 || oldNice > 19) return "INVALID_RESTORE_TARGET";
        String script =
                "set +e; " +
                "pid=" + pid + "; tid=" + tid + "; old=" + oldNice + "; d=/proc/$pid/task/$tid; " +
                "[ -r \"$d/comm\" ] || { echo THREAD_ALREADY_EXITED; exit 0; }; " +
                "name=$(cat \"$d/comm\"); " +
                "[ \"$name\" = 'MotionFG GPU' ] || { echo THREAD_NAME_MISMATCH; exit 0; }; " +
                "renice -n \"$old\" -p \"$tid\" >/dev/null 2>&1 || { echo RESTORE_FAILED; exit 0; }; " +
                "echo RESTORED=1; echo NICE=$old";
        return runSu(script, 5);
    }

    static int outputValue(String output, String key, int fallback) {
        if (output == null) return fallback;
        String prefix = key + "=";
        for (String line : output.split("\\r?\\n")) {
            if (!line.startsWith(prefix)) continue;
            try { return Integer.parseInt(line.substring(prefix.length()).trim()); }
            catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    private static String runSu(String script, int timeoutSeconds) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", script)
                    .redirectErrorStream(true).start();
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return "ROOT_COMMAND_TIMEOUT";
            }
            try (InputStream input = process.getInputStream();
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[2048];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                return output.toString(StandardCharsets.UTF_8.name()).trim();
            }
        } catch (Exception error) {
            if (process != null) process.destroyForcibly();
            return "ROOT_COMMAND_ERROR: " + error.getClass().getSimpleName()
                    + ": " + String.valueOf(error.getMessage());
        }
    }
}
