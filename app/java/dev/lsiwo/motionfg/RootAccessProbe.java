package dev.lsiwo.motionfg;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Explicit, one-shot, read-only Magisk capability probe. No caller-supplied shell input. */
final class RootAccessProbe {
    enum Status { READY, NO_ROOT, NO_MAGISK, MODULE_MISSING, MODULE_INACTIVE, INCOMPATIBLE, TIMEOUT, FAILED }
    static final class Result {
        final Status status;
        final int magiskVersion;
        final String gpuClockHz;
        Result(Status status, int version, String clock) {
            this.status = status; this.magiskVersion = version; this.gpuClockHz = clock;
        }
    }

    // Only the user's MotionFG module marker and a read-only optional KGSL counter.
    // No executable module payload, persistent daemon, game access or configuration writes.
    private static final String COMMAND =
            "if [ \"$(id -u)\" != 0 ]; then exit 1; fi; " +
            "printf 'UID=0\\n'; v=$(magisk -V 2>/dev/null); printf 'MAGISK=%s\\n' \"$v\"; " +
            "m=/data/adb/modules/motionfg_advanced; " +
            "if [ ! -d \"$m\" ]; then printf 'MODULE=missing\\n'; " +
            "elif [ -e \"$m/disable\" ] || [ -e \"$m/remove\" ]; then printf 'MODULE=inactive\\n'; " +
            "elif [ \"$(head -c 64 \"$m/protocol\" 2>/dev/null)\" = 'motionfg-root-api=1' ]; then printf 'MODULE=ready\\n'; " +
            "else printf 'MODULE=incompatible\\n'; fi; " +
            "if [ -r /sys/class/kgsl/kgsl-3d0/gpuclk ]; then " +
            "printf 'GPU_HZ='; head -c 32 /sys/class/kgsl/kgsl-3d0/gpuclk 2>/dev/null; printf '\\n'; fi";

    private RootAccessProbe() {}

    static Result run() {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", COMMAND).redirectErrorStream(true).start();
            if (!process.waitFor(25, TimeUnit.SECONDS)) return simple(Status.TIMEOUT);
            if (process.exitValue() != 0) return simple(Status.NO_ROOT);
            try (InputStream input = process.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[256];
                int available;
                while ((available = input.available()) > 0) {
                    int n = input.read(buffer, 0, Math.min(available, buffer.length));
                    if (n <= 0) break;
                    if (bytes.size() + n > 4096) return simple(Status.FAILED);
                    bytes.write(buffer, 0, n);
                }
                return parse(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            return simple(process == null ? Status.NO_ROOT : Status.FAILED);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return simple(Status.FAILED);
        } catch (RuntimeException e) {
            return simple(Status.FAILED);
        } finally {
            if (process != null) process.destroyForcibly();
        }
    }

    static Result parse(String output) {
        if (output == null || output.length() > 4096) return simple(Status.FAILED);
        int uid = 0, magisk = 0, module = 0, gpu = 0, version = 0;
        String moduleState = "", clock = "";
        for (String line : output.split("\\r?\\n")) {
            if ("UID=0".equals(line)) uid++;
            else if (line.startsWith("UID=")) return simple(Status.NO_ROOT);
            else if (line.startsWith("MAGISK=")) {
                if (++magisk != 1) return simple(Status.FAILED);
                String value = line.substring(7);
                if (value.matches("[0-9]{1,9}")) version = Integer.parseInt(value);
            } else if (line.startsWith("MODULE=")) {
                if (++module != 1) return simple(Status.FAILED);
                moduleState = line.substring(7);
            } else if (line.startsWith("GPU_HZ=")) {
                if (++gpu != 1) return simple(Status.FAILED);
                String value = line.substring(7).trim();
                if (value.matches("[0-9]{1,12}")) clock = value;
            }
        }
        if (uid != 1) return simple(Status.NO_ROOT);
        if (magisk != 1 || version <= 0) return simple(Status.NO_MAGISK);
        Status status;
        if (module != 1) status = Status.FAILED;
        else switch (moduleState) {
            case "ready": status = Status.READY; break;
            case "missing": status = Status.MODULE_MISSING; break;
            case "inactive": status = Status.MODULE_INACTIVE; break;
            default: status = Status.INCOMPATIBLE;
        }
        return new Result(status, version, status == Status.READY ? clock : "");
    }

    private static Result simple(Status status) { return new Result(status, 0, ""); }
}
