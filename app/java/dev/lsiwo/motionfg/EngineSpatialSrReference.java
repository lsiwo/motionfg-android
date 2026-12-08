package dev.lsiwo.motionfg;

/** Bounded linear-RGB spatial SR reference, not a live renderer or a neural model. */
final class EngineSpatialSrReference {
    static final int MAX_OUTPUT_PIXELS = 262144;
    private final int width, height, scale, outWidth, outHeight;
    private final Axis xAxis, yAxis;
    private final double[] horizontal, block;

    EngineSpatialSrReference(int width, int height, int scale) {
        if (width <= 0 || height <= 0 || scale < 2 || scale > 4
                || (long) width * height > MAX_OUTPUT_PIXELS / (scale * scale)) {
            throw new IllegalArgumentException("Invalid or excessive SR geometry");
        }
        this.width = width;
        this.height = height;
        this.scale = scale;
        outWidth = width * scale;
        outHeight = height * scale;
        xAxis = new Axis(width, scale);
        yAxis = new Axis(height, scale);
        horizontal = new double[outWidth * height];
        block = new double[scale * scale];
    }

    int outputLength() { return outWidth * outHeight * 3; }

    /** Input/output are separate interleaved normalized linear RGB arrays. */
    void reconstruct(float[] input, float[] output) {
        if (input == null || output == null || input == output
                || input.length != width * height * 3 || output.length != outputLength()) {
            throw new IllegalArgumentException("Invalid SR buffers");
        }
        for (float v : input) {
            if (!Float.isFinite(v) || v < 0f || v > 1f) throw new IllegalArgumentException("Invalid linear RGB");
        }
        for (int c = 0; c < 3; c++) {
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < outWidth; x++) {
                    double v = 0;
                    for (int k = 0; k < 6; k++) {
                        int j = x * 6 + k;
                        v += input[(y * width + xAxis.indices[j]) * 3 + c] * xAxis.weights[j];
                    }
                    horizontal[y * outWidth + x] = v;
                }
            }
            for (int ly = 0; ly < height; ly++) {
                for (int lx = 0; lx < width; lx++) project(input, output, lx, ly, c);
            }
        }
    }

    private void project(float[] input, float[] output, int lx, int ly, int c) {
        double target = input[(ly * width + lx) * 3 + c];
        double lo = target, hi = target;
        for (int y = Math.max(0, ly - 1); y <= Math.min(height - 1, ly + 1); y++) {
            for (int x = Math.max(0, lx - 1); x <= Math.min(width - 1, lx + 1); x++) {
                double v = input[(y * width + x) * 3 + c];
                lo = Math.min(lo, v); hi = Math.max(hi, v);
            }
        }
        double shift = 0;
        if (target != lo && target != hi) {
            double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
            for (int dy = 0; dy < scale; dy++) {
                int y = ly * scale + dy;
                for (int dx = 0; dx < scale; dx++) {
                    int x = lx * scale + dx;
                    double v = 0;
                    for (int k = 0; k < 6; k++) {
                        int j = y * 6 + k;
                        v += horizontal[yAxis.indices[j] * outWidth + x] * yAxis.weights[j];
                    }
                    block[dy * scale + dx] = v;
                    min = Math.min(min, v); max = Math.max(max, v);
                }
            }
            double left = lo - max, right = hi - min;
            for (int i = 0; i < 30; i++) {
                double mid = (left + right) * 0.5, sum = 0;
                for (double v : block) sum += clamp(v + mid, lo, hi);
                if (sum < target * block.length) left = mid; else right = mid;
            }
            shift = (left + right) * 0.5;
        }
        for (int dy = 0; dy < scale; dy++) {
            for (int dx = 0; dx < scale; dx++) {
                double v = target == lo || target == hi ? target : clamp(block[dy * scale + dx] + shift, lo, hi);
                output[((ly * scale + dy) * outWidth + lx * scale + dx) * 3 + c] = (float) v;
            }
        }
    }

    private static double clamp(double v, double lo, double hi) { return Math.min(hi, Math.max(lo, v)); }
    private static double sinc(double x) { return Math.abs(x) < 1e-12 ? 1 : Math.sin(Math.PI * x) / (Math.PI * x); }

    private static final class Axis {
        final int[] indices;
        final double[] weights;
        Axis(int n, int scale) {
            indices = new int[n * scale * 6]; weights = new double[indices.length];
            for (int p = 0; p < n * scale; p++) {
                double u = (p + 0.5) / scale - 0.5, total = 0;
                int base = (int) Math.floor(u);
                for (int k = 0; k < 6; k++) {
                    int sample = base - 2 + k, j = p * 6 + k;
                    double d = u - sample;
                    indices[j] = Math.max(0, Math.min(n - 1, sample));
                    weights[j] = Math.abs(d) < 3 ? sinc(d) * sinc(d / 3) : 0;
                    total += weights[j];
                }
                for (int k = 0; k < 6; k++) weights[p * 6 + k] /= total;
            }
        }
    }
}
