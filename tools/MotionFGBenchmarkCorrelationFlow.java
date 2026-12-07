package dev.lsiwo.motionfg;

/**
 * Independent offline exhaustive normalized-correlation motion estimator.
 * Tests whether coarse-to-fine basin lock and photometric sensitivity limit
 * the reference solver. Not a realtime implementation or a DLSS model.
 */
final class MotionFGBenchmarkCorrelationFlow {
    private static final long MAX_SAMPLE_WORK = 100_000_000L;
    private static final float INF = Float.POSITIVE_INFINITY;
    private static final int SHORTLIST_SIZE = 12;

    static final class Work {
        long sparseSamples;
        long fullSamples;
        long total() { return sparseSamples + fullSamples; }
    }

    private static final class Search {
        float best = INF, second = INF;
        int x, y;
        void offer(float cost, int dx, int dy) {
            if (!Float.isFinite(cost)) return;
            if (cost < best || (cost == best && dx * dx + dy * dy < x * x + y * y)) {
                second = best; best = cost; x = dx; y = dy;
            } else if (cost < second) second = cost;
        }
    }

    private MotionFGBenchmarkCorrelationFlow() {}

    static ReferenceMotionSolver.FlowField solve(byte[] a, byte[] b,
            int w, int h, int tile, int radius, int bound) {
        return solve(a, b, w, h, tile, radius, bound, false, new Work());
    }

    static ReferenceMotionSolver.FlowField solve(byte[] a, byte[] b,
            int w, int h, int tile, int radius, int bound, boolean shortlist, Work work) {
        return solve(a, b, w, h, tile, radius, bound, shortlist, false, work);
    }

    static ReferenceMotionSolver.FlowField solve(byte[] a, byte[] b,
            int w, int h, int tile, int radius, int bound, boolean shortlist, boolean fractional, Work work) {
        if (work == null) throw new IllegalArgumentException("Work counter required");
        if (w < 8 || h < 8 || w > 8192 || h > 8192 || a == null || b == null
                || (long) w * h != a.length || a.length != b.length
                || tile < 8 || tile > 64 || (tile & (tile - 1)) != 0
                || radius < 1 || radius > 8 || bound < 0 || bound > 64)
            throw new IllegalArgumentException("Invalid correlation flow input");
        int cols = 1 + (w - 1) / tile, rows = 1 + (h - 1) / tile;
        int n = Math.multiplyExact(cols, rows);
        long side = 2L * bound + 1, patch = 2L * radius + 1;
        // Conservative bound: up to 81 quarter-grid, 9 eighth-grid
        // and one initial fractional candidate, plus four parabolic flanks.
        long candidates = side * side + (fractional ? 95L : 0L);
        if ((long) n * candidates * patch * patch > MAX_SAMPLE_WORK)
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
                Patch source = new Patch(a, w, x0, x1, y0, y1, false);
                best[i] = second[i] = 1f;
                if (source.variance < 4.0) continue;
                int minX = Math.max(-bound, -x0), maxX = Math.min(bound, w - 1 - x1);
                int minY = Math.max(-bound, -y0), maxY = Math.min(bound, h - 1 - y1);
                Patch sparse = shortlist ? new Patch(a, w, x0, x1, y0, y1, true) : null;
                Search match = search(source, sparse, b, w, minX, maxX, minY, maxY, work);
                float lo = match.best, next = match.second;
                int bx = match.x, by = match.y;
                if (!Float.isFinite(lo)) continue;
                // Refine only when both adjacent candidates are valid local flanks.
                float subX = 0, subY = 0;
                if (bx > -bound && bx < bound && x0 + bx > 0 && x1 + bx < w - 1)
                    subX = offset(source.cost(b, w, bx - 1, by, work), lo, source.cost(b, w, bx + 1, by, work));
                if (by > -bound && by < bound && y0 + by > 0 && y1 + by < h - 1)
                    subY = offset(source.cost(b, w, bx, by - 1, work), lo, source.cost(b, w, bx, by + 1, work));
                if (fractional) {
                    double[] refined = refine(source, b, w, bx, by, bx + subX, by + subY,
                            minX, maxX, minY, maxY, work);
                    dx[i] = (float) refined[0]; dy[i] = (float) refined[1];
                } else {
                    dx[i] = bx + subX; dy[i] = by + subY;
                }
                // Deliberately keep integer-peak ambiguity/confidence semantics
                // identical: nearby fractional samples are not independent modes.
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

    private static Search search(Patch full, Patch sparse, byte[] target, int w,
            int minX, int maxX, int minY, int maxY, Work work) {
        Search best = new Search();
        // Sparse variance cannot safely screen a flat or tiny subset.
        int candidates = (maxX - minX + 1) * (maxY - minY + 1);
        if (sparse == null || sparse.count < 8 || sparse.variance < 4 || candidates <= SHORTLIST_SIZE * 9) {
            for (int y = minY; y <= maxY; y++)
                for (int x = minX; x <= maxX; x++)
                    best.offer(full.cost(target, w, x, y, work), x, y);
            return best;
        }
        // Screen every legal displacement using the same fixed checkerboard.
        // Keep K distinct hypotheses, then evaluate their 3x3 neighborhoods
        // exactly. Ranking is approximate; full-search parity is not assumed.
        float[] costs = new float[SHORTLIST_SIZE];
        int[] xs = new int[SHORTLIST_SIZE], ys = new int[SHORTLIST_SIZE];
        int size = 0;
        for (int y = minY; y <= maxY; y++) for (int x = minX; x <= maxX; x++) {
            float cost = sparse.cost(target, w, x, y, work);
            if (!Float.isFinite(cost)) continue;
            int k = size;
            while (k > 0 && (cost < costs[k - 1] || (cost == costs[k - 1]
                    && x * x + y * y < xs[k - 1] * xs[k - 1] + ys[k - 1] * ys[k - 1]))) k--;
            if (k >= SHORTLIST_SIZE) continue;
            int end = Math.min(size, SHORTLIST_SIZE - 1);
            for (int j = end; j > k; j--) {
                costs[j] = costs[j - 1]; xs[j] = xs[j - 1]; ys[j] = ys[j - 1];
            }
            costs[k] = cost; xs[k] = x; ys[k] = y;
            size = Math.min(size + 1, SHORTLIST_SIZE);
        }
        if (size == 0) {
            for (int y = minY; y <= maxY; y++)
                for (int x = minX; x <= maxX; x++)
                    best.offer(full.cost(target, w, x, y, work), x, y);
            return best;
        }
        // Unique exact evaluations; duplicate candidates must not become
        // artificial runner-up matches and suppress confidence.
        int spanX = maxX - minX + 1;
        boolean[] seen = new boolean[candidates];
        for (int k = 0; k < size; k++)
            for (int y = Math.max(minY, ys[k] - 1); y <= Math.min(maxY, ys[k] + 1); y++)
                for (int x = Math.max(minX, xs[k] - 1); x <= Math.min(maxX, xs[k] + 1); x++) {
                    int i = (y - minY) * spanX + x - minX;
                    if (seen[i]) continue;
                    seen[i] = true;
                    best.offer(full.cost(target, w, x, y, work), x, y);
                }
        // A sparse winner can have insufficient full-patch variance.
        if (!Float.isFinite(best.best))
            for (int y = minY; y <= maxY; y++)
                for (int x = minX; x <= maxX; x++)
                    if (!seen[(y - minY) * spanX + x - minX])
                        best.offer(full.cost(target, w, x, y, work), x, y);
        return best;
    }

    private static final class Patch {
        final byte[] a;
        final int x0, x1, y0, y1, count;
        final long sumA, sumAA;
        final double variance;
        final boolean sparse;
        Patch(byte[] a, int w, int x0, int x1, int y0, int y1, boolean sparse) {
            this.a = a; this.x0 = x0; this.x1 = x1; this.y0 = y0; this.y1 = y1;
            this.sparse = sparse;
            int n = 0;
            long s = 0, ss = 0;
            for (int y = y0; y <= y1; y++)
                for (int x = x0 + (sparse ? (y - y0) % 2 : 0); x <= x1; x += sparse ? 2 : 1) {
                    int v = a[y * w + x] & 255;
                    s += v; ss += v * v; n++;
                }
            count = n;
            sumA = s; sumAA = ss;
            variance = Math.max(0, (double) ss / count - (double) s * s / count / count);
        }
        float cost(byte[] b, int w, int dx, int dy, Work work) {
            if (sparse) work.sparseSamples += count; else work.fullSamples += count;
            long sumB = 0, sumBB = 0, sumAB = 0;
            for (int y = y0; y <= y1; y++) {
                int ar = y * w, br = (y + dy) * w + dx;
                for (int x = x0 + (sparse ? (y - y0) % 2 : 0); x <= x1; x += sparse ? 2 : 1) {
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

    /** Fractional candidate uses fixed source patch support and exact
     * bilinear target sampling in the observed code domain for matching.
     * This is distinct from linear-light RGB reconstruction. */
    private static double fractionalCost(Patch p, byte[] b, int w,
            double dx, double dy, Work work) {
        if (p.sparse) throw new IllegalArgumentException("Full patch required");
        work.fullSamples += p.count;
        double sb = 0, sbb = 0, sab = 0;
        int h = b.length / w;
        for (int y = p.y0; y <= p.y1; y++) {
            double ty = y + dy;
            int y0 = (int)Math.floor(ty), y1 = Math.min(y0 + 1, h - 1);
            double fy = ty - y0;
            for (int x = p.x0; x <= p.x1; x++) {
                double tx = x + dx;
                int x0 = (int)Math.floor(tx), x1 = Math.min(x0 + 1, w - 1);
                double fx = tx - x0;
                double a = b[y0*w+x0] & 255, c = b[y0*w+x1] & 255;
                double d = b[y1*w+x0] & 255, e = b[y1*w+x1] & 255;
                double top = a+(c-a)*fx, bottom = d+(e-d)*fx;
                double v = top+(bottom-top)*fy;
                sb += v; sbb += v*v; sab += (p.a[y*w+x]&255)*v;
            }
        }
        double va = (double)p.count*p.sumAA-(double)p.sumA*p.sumA;
        double vb = p.count*sbb-sb*sb;
        if (va < 4.0*p.count*p.count || vb < 4.0*p.count*p.count) return INF;
        return .5*(1-clamp((p.count*sab-p.sumA*sb)/Math.sqrt(va*vb),-1,1));
    }

    private static void offerFractional(Patch p, byte[] b, int w, double x, double y,
            int minX, int maxX, int minY, int maxY, Work work, double[] best) {
        if (x<minX || x>maxX || y<minY || y>maxY) return;
        double cost=fractionalCost(p,b,w,x,y,work);
        // Keep incumbent on numerical ties. Never substitute a higher-cost
        // candidate simply because it has finer nominal precision.
        if (cost < best[2]-1e-12) {
            best[0]=x; best[1]=y; best[2]=cost;
        }
    }

    private static double[] refine(Patch p, byte[] b, int w, int bx, int by,
            double initialX, double initialY, int minX, int maxX, int minY, int maxY, Work work) {
        double[] best={initialX,initialY,fractionalCost(p,b,w,initialX,initialY,work)};
        for(int j=-4;j<=4;j++) for(int i=-4;i<=4;i++)
            offerFractional(p,b,w,bx+i*.25,by+j*.25,minX,maxX,minY,maxY,work,best);
        double x=best[0], y=best[1];
        for(int j=-1;j<=1;j++) for(int i=-1;i<=1;i++)
            offerFractional(p,b,w,x+i*.125,y+j*.125,minX,maxX,minY,maxY,work,best);
        return best;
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
        Work fullWork = new Work(), fastWork = new Work();
        solve(a, b, w, h, 8, 3, 8, false, fullWork);
        ReferenceMotionSolver.FlowField fast = solve(a, b, w, h, 8, 3, 8, true, fastWork);
        check(Math.hypot(fast.dxAt(2, 1) - shiftX, fast.dyAt(2, 1) - shiftY) < 0.5
                && fast.confidenceAt(2, 1) > 0.2, "Shortlist gain/offset translation");
        check(fastWork.sparseSamples > 0 && fullWork.sparseSamples == 0
                && fastWork.total() > 0, "Work accounting must distinguish sparse and exact samples");
        // Construct a source patch directly from a fractional target sample:
        // the intended shift is known independently of the optimizer.
        byte[] target = new byte[w*h], shifted = new byte[w*h];
        random = new java.util.Random(90);
        for (int i=0;i<target.length;i++) target[i]=(byte)(20+random.nextInt(216));
        for (int y=0;y<h-1;y++) for(int x=0;x<w-1;x++) {
            double top=.625*(target[y*w+x]&255)+.375*(target[y*w+x+1]&255);
            double bottom=.625*(target[(y+1)*w+x]&255)+.375*(target[(y+1)*w+x+1]&255);
            shifted[y*w+x]=(byte)Math.round(.75*top+.25*bottom);
        }
        Patch fixture=new Patch(shifted,w,8,14,8,14,false);
        Work fractionalWork=new Work();
        double startCost=fractionalCost(fixture,target,w,0,0,fractionalWork);
        double[] refined=refine(fixture,target,w,0,0,0,0,-8,8,-8,8,fractionalWork);
        check(Math.hypot(refined[0]-.375,refined[1]-.25)<.13
                && refined[2]<startCost*.05,"Fractional matching fixture");
        check(fractionalWork.fullSamples<=92L*fixture.count,"Bounded fractional work");
        double[] border=refine(fixture,target,w,0,0,0,0,0,0,0,0,new Work());
        check(border[0]==0 && border[1]==0,"Zero-width legal search interval");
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
