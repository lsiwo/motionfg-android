package dev.lsiwo.motionfg;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Magisk-compatible, read-only root diagnostics. No sysfs writes are performed. */
final class RootAccess {
    private static final String DIAGNOSTIC_SCRIPT =
            "set +e; " +
            "echo '=== ROOT IDENTITY ==='; id; " +
            "echo '=== DEVICE ==='; " +
            "echo MODEL: $(getprop ro.product.manufacturer) $(getprop ro.product.model); " +
            "echo ANDROID: $(getprop ro.build.version.release) API-$(getprop ro.build.version.sdk); " +
            "echo KERNEL: $(uname -r); " +
            "echo SELINUX: $(getenforce 2>/dev/null); " +
            "echo '=== GPU ==='; " +
            "if [ -r /sys/class/kgsl/kgsl-3d0/gpuclk ]; then echo KGSL_GPU_HZ: $(cat /sys/class/kgsl/kgsl-3d0/gpuclk); fi; " +
            "if [ -r /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq ]; then echo KGSL_DEVFREQ_HZ: $(cat /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq); fi; " +
            "for f in /sys/class/devfreq/*/name; do [ -r \"$f\" ] || continue; n=$(cat \"$f\"); d=${f%/name}; " +
            "echo DEVFREQ_NAME: $n; [ -r \"$d/cur_freq\" ] && echo DEVFREQ_HZ: $(cat \"$d/cur_freq\"); done; " +
            "echo '=== CPU FREQUENCIES (kHz) ==='; c=0; " +
            "for f in /sys/devices/system/cpu/cpu[0-9]*/cpufreq/scaling_cur_freq; do " +
            "[ -r \"$f\" ] || continue; echo ${f%/cpufreq/scaling_cur_freq}: $(cat \"$f\"); c=$((c+1)); [ $c -ge 8 ] && break; done; " +
            "echo '=== THERMAL ZONES (raw millidegrees where applicable) ==='; c=0; " +
            "for f in /sys/class/thermal/thermal_zone*/temp; do [ -r \"$f\" ] || continue; " +
            "echo ${f%/temp}: $(cat \"$f\"); c=$((c+1)); [ $c -ge 12 ] && break; done";

    private RootAccess() {}

    static String collect() {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", DIAGNOSTIC_SCRIPT)
                    .redirectErrorStream(true).start();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return "Root request timed out. Check the Magisk prompt and superuser settings.";
            }
            try (InputStream input = process.getInputStream();
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[2048];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                String result = output.toString(StandardCharsets.UTF_8.name()).trim();
                if (result.isEmpty()) return "No output from su. Is Magisk installed and root permission granted?";
                if (!result.contains("uid=0")) return "Root was not granted. Magisk may have denied this app.\n\n" + result;
                return "ROOT GRANTED\n\n" + result;
            }
        } catch (Exception error) {
            if (process != null) process.destroyForcibly();
            return "Cannot execute Magisk su: " + error.getClass().getSimpleName()
                    + ": " + String.valueOf(error.getMessage());
        }
    }
}
