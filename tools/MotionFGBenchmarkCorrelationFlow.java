package dev.lsiwo.motionfg;

/**
 * Independent offline exhaustive normalized-correlation motion estimator.
 * Tests whether coarse-to-fine basin lock and photometric sensitivity limit
 * the reference solver. Not a realtime implementation or a DLSS model.
 */
final class MotionFGBenchmarkCorrelationFlow {
    private static final long MAX_SAMPLE_WORK = 100_000_000L;
    private static final float INF = Float.POSITIVE_INFINITY;

    private MotionFGBenchmarkCorrelationFlow() {}

    static ReferenceMotionSolver.FlowField solve(byte[] a, byte[] b,
            int w, int h, int tile, int radius, int bound) {
        if (w < 8 || h < 8 || w > 8192 || h > 8192 || a == null || b == null
                || (long) w * h != a.length || a.length != b.length
                || tile < 8 || tile > 64 || (tile & (tile - 1)) != 0
                || radius < 1 || radius > 8 || bound < 0 || bound > 64)
            throw new IllegalArgumentException("Invalid correlation flow input");
        int cols = 1 + (w - 1) / tile, rows = 1 + (h - 1) / tile;
        int n = Math.multiplyExact(cols, rows);
        long side = 2L * bound + 1, patch = 2L * radius + 1;
        if ((long) n * side * side * patch * patch > MAX_SAMPLE_WORK)
            throw new IllegalArgumentException("Offline correlation work cap exceeded");
        float[] dx = new float[n], dy = new float[n], conf = new float[n];
        float[] best = new float[n], second = new float[n];
        double sumConf = 0, sumBest = 0;
        int valid = 0;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                int i = row * cols + col;
                int cx = Math.min(w - 1, col * tile + tile / 2);
                int cy = Math.min(h - 1, row * tile + tile / 2);
                int x0 = Math.max(0, cx - radius), x1 = Math.min(w - 1, cx + radius);
                int y0 = Math.max(0, cy - radius), y1 = Math.min(h - 1, cy + radius);
                Patch source = new Patch(a, w, x0, x1, y0, y1);
                best[i] = second[i] = 1f;
                if (source.variance < 4.0) continue;
                float lo = INF, next = INF;
                int bx = 0, by = 0;
                for (int vy = Math.max(-bound, -y0); vy <= Math.min(bound, h - 1 - y1); vy++) {
                    for (int vx = Math.max(-bound, -x0); vx <= Math.min(bound, w - 1 - x1); vx++) {
                        float c = source.cost(b, w, vx, vy);
                        if (!Float.isFinite(c)) continue;
                        if (c < lo || (c == lo && vx * vx + vy * vy < bx * bx + by * by)) {
                            next = lo;
                            lo = c; bx = vx; by = vy;
                        } else if (c < next) next = c;
                    }
                }
                if (!Float.isFinite(lo)) continue;
                // Refine only when both adjacent candidates are valid local flanks.
                float subX = 0, subY = 0;
                if (bx > -bound && bx < bound && x0 + bx > 0 && x1 + bx < w - 1)
                    subX = offset(source.cost(b, w, bx - 1, by), lo, source.cost(b, w, bx + 1, by));
                if (by > -bound && by < bound && y0 + by > 0 && y1 + by < h - 1)
                    subY = offset(source.cost(b, w, bx, by - 1), lo, source.cost(b, w, bx, by + 1));
                dx[i] = bx + subX; dy[i] = by + subY;
                best[i] = lo;
                second[i] = Float.isFinite(next) ? next : 1f;
                // Confidence is an ambiguity/texture heuristic, not a probability.
                double separation = Float.isFinite(next)
                        ? (next - lo) / Math.max(next, 0.015) : 0;
                conf[i] = (float) clamp(Math.min(1, source.variance / 900.0)
                        * separation * Math.max(0, 1 - 2 * lo), 0, 1);
                sumConf += conf[i]; sumBest += lo; valid++;
            }
        }
        return new ReferenceMotionSolver.FlowField(cols, rows, tile, dx, dy, conf, best, second,
                valid == 0 ? 0 : (float) (sumConf / valid),
                valid == 0 ? 1 : (float) (sumBest / valid), valid);
    }

    private static final class Patch {
        final byte[] a;
        final int x0, x1, y0, y1, count;
        final long sumA, sumAA;
        final double variance;
        Patch(byte[] a, int w, int x0, int x1, int y0, int y1) {
            this.a = a; this.x0 = x0; this.x1 = x1; this.y0 = y0; this.y1 = y1;
            count = (x1 - x0 + 1) * (y1 - y0 + 1);
            long s = 0, ss = 0;
            for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) {
                int v = a[y * w + x] & 255;
                s += v; ss += v * v;
            }
            sumA = s; sumAA = ss;
            variance = Math.max(0, (double) ss / count - (double) s * s / count / count);
        }
        float cost(byte[] b, int w, int dx, int dy) {
            long sumB = 0, sumBB = 0, sumAB = 0;
            for (int y = y0; y <= y1; y++) {
                int ar = y * w, br = (y + dy) * w + dx;
                for (int x = x0; x <= x1; x++) {
                    int av = a[ar + x] & 255, bv = b[br + x] & 255;
                    sumB += bv; sumBB += bv * bv; sumAB += av * bv;
                }
            }
            double va = (double) count * sumAA - (double) sumA * sumA;
            double vb = (double) count * sumBB - (double) sumB * sumB;
            if (va < 4.0 * count * count || vb < 4.0 * count * count) return INF;
            double covariance = (double) count * sumAB - (double) sumA * sumB;
            double correlation = clamp(covariance / Math.sqrt(va * vb), -1, 1);
            return (float) (0.5 * (1 - correlation));
        }
    }

    private static float offset(float l, float c, float r) {
        if (!Float.isFinite(l) || !Float.isFinite(r) || l < c || r < c) return 0;
        double curvature = l + r - 2.0 * c;
        return curvature < 0.002 ? 0 : (float) clamp(0.5 * (l - r) / curvature, -0.5, 0.5);
    }
    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    static void selfTest() {
        int w = 40, h = 32, shiftX = 5, shiftY = -3;
        byte[] a = new byte[w * h], b = new byte[w * h];
        java.util.Random random = new java.util.Random(27);
        for (int i = 0; i < a.length; i++) a[i] = (byte) (20 + random.nextInt(91));
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int sx = x - shiftX, sy = y - shiftY;
            if (sx >= 0 && sx < w && sy >= 0 && sy < h)
                b[y * w + x] = (byte) (2 * (a[sy * w + sx] & 255) + 10);
        }
        ReferenceMotionSolver.FlowField f = solve(a, b, w, h, 8, 3, 8);
        ReferenceMotionSolver.FlowField r = solve(b, a, w, h, 8, 3, 8);
        check(Math.hypot(f.dxAt(2, 1) - shiftX, f.dyAt(2, 1) - shiftY) < 0.5
                && f.confidenceAt(2, 1) > 0.2, "Gain/offset-invariant forward translation");
        check(Math.hypot(r.dxAt(3, 1) + shiftX, r.dyAt(3, 1) + shiftY) < 0.5
                && r.confidenceAt(3, 1) > 0.2, "Gain/offset-invariant backward translation");
        byte[] flat = new byte[w * h];
        ReferenceMotionSolver.FlowField blank = solve(flat, flat, w, h, 8, 3, 8);
        check(blank.validTiles == 0 && blank.meanConfidence == 0, "Flat patches must not claim motion");
        boolean bounded = false;
        try { solve(new byte[512 * 512], new byte[512 * 512], 512, 512, 8, 8, 64); }
        catch (IllegalArgumentException expected) { bounded = true; }
        check(bounded, "Excessive exhaustive-search workload must be rejected");
    }
    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
