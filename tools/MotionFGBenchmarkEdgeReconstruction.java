package dev.lsiwo.motionfg;

/**
 * Offline grayscale SDR reconstruction candidate following selected equations of
 * engine_reconstruct.frag. CPU flow/consistency inputs are not GLES textures;
 * this is a controlled reconstruction ablation, not device shader parity.
 * No golden pixels, scene identifiers or analytic masks are accepted.
 */
final class MotionFGBenchmarkEdgeReconstruction {
    private MotionFGBenchmarkEdgeReconstruction() {}

    // Offline ablation only. Bit 2: linear warp, bit 1: phase weighting,
    // bit 0: confidence-floor policy (including exact-source preservation).
    static boolean supports(String mode) {
        return "edge-aware-sdr".equals(mode) || "edge-inverse-sdr".equals(mode)
                || "edge-cycle-sdr".equals(mode) || "edge-local-sdr".equals(mode)
                || (mode != null && mode.matches("edge-ablation-[01]{3}"));
    }

    private static int flags(String mode) {
        if (!supports(mode)) throw new IllegalArgumentException("Invalid reconstruction experiment");
        return ("edge-aware-sdr".equals(mode) || "edge-inverse-sdr".equals(mode)
                || "edge-cycle-sdr".equals(mode) || "edge-local-sdr".equals(mode)) ? 7
                : Integer.parseInt(mode.substring("edge-ablation-".length()), 2);
    }

    static byte[] reconstruct(int width, int height, int tile, float phase,
            byte[] a, byte[] b,
            float[] fx, float[] fy, float[] fc, float[] fa,
            float[] bx, float[] by, float[] bc, float[] ba) {
        return reconstruct(width, height, tile, phase, a, b, fx, fy, fc, fa,
                bx, by, bc, ba, "edge-aware-sdr");
    }

    static byte[] reconstruct(int width, int height, int tile, float phase,
            byte[] a, byte[] b,
            float[] fx, float[] fy, float[] fc, float[] fa,
            float[] bx, float[] by, float[] bc, float[] ba, String mode) {
        int policy = flags(mode);
        boolean inverse = "edge-inverse-sdr".equals(mode);
        boolean cycle = "edge-cycle-sdr".equals(mode);
        boolean localMatch = "edge-local-sdr".equals(mode);
        boolean linearWarp = (policy & 4) != 0;
        boolean phaseWeights = (policy & 2) != 0;
        boolean guardedConfidence = (policy & 1) != 0;
        double minimum = guardedConfidence ? 1.0e-5 : 0.;
        long pixels = (long) width * height;
        if (width <= 0 || height <= 0 || pixels > Integer.MAX_VALUE
                || tile < 8 || tile > 64 || (tile & (tile - 1)) != 0
                || !Float.isFinite(phase) || phase <= 0 || phase >= 1
                || a == null || b == null || a.length != pixels || b.length != pixels)
            throw new IllegalArgumentException("Invalid reconstruction input");
        int gw = 1 + (width - 1) / tile, gh = 1 + (height - 1) / tile;
        int cells = Math.multiplyExact(gw, gh);
        validate(fx, cells, false); validate(fy, cells, false);
        validate(bx, cells, false); validate(by, cells, false);
        validate(fc, cells, true); validate(fa, cells, true);
        validate(bc, cells, true); validate(ba, cells, true);
        double t = Math.max(0.001, Math.min(0.999, phase));
        byte[] out = new byte[a.length];
        double[] f = new double[4], r = new double[4];
        int[] indices = new int[4];
        double[] spatial = new double[4];
        double[] inverseScratch = new double[4], next = new double[4];
        double[] sourceA = new double[2], sourceB = new double[2];
        double[] proposalsX = new double[10], proposalsY = new double[10], scores = new double[10];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = y * width + x;
                int guide = taps(x, y, tile, gw, gh, indices, spatial);
                sample(fx, fy, fc, fa, indices, spatial, guide, f);
                sample(bx, by, bc, ba, indices, spatial, guide, r);
                double ax = x - t * f[0], ay = y - t * f[1];
                double rx = x - (1 - t) * r[0], ry = y - (1 - t) * r[1];
                if (inverse) {
                    inverseSource(x,y,t,width,height,tile,gw,gh,fx,fy,fc,fa,
                            f,indices,spatial,inverseScratch,next,sourceA);
                    inverseSource(x,y,1-t,width,height,tile,gw,gh,bx,by,bc,ba,
                            r,indices,spatial,inverseScratch,next,sourceB);
                    ax=sourceA[0]; ay=sourceA[1];
                    rx=sourceB[0]; ry=sourceB[1];
                }
                double wa = f[2] * f[3], wb = r[2] * r[3];
                boolean va = wa > minimum && inside(ax, ay, width, height);
                boolean vb = wb > minimum && inside(rx, ry, width, height);
                if (!va && !vb) {
                    out[i] = t < 0.5 ? a[i] : b[i];
                    continue;
                }
                double ca = va ? sampleFrame(a, width, height, ax, ay, linearWarp) : 0;
                double cb = vb ? sampleFrame(b, width, height, rx, ry, linearWarp) : 0;
                double color;
                if (va && vb) {
                    double la = linear(ca), lb = linear(cb);
                    double disagreement = Math.min(1, Math.abs(la - lb)
                            / Math.max(0.02, Math.max(la, lb)));
                    if (localMatch && disagreement > .08) {
                        // Only consider a local common trajectory if both endpoints
                        // already supply valid evidence. Do not repair unseen surfaces.
                        double alternate=localCandidate(a,b,width,height,x,y,t,ax,ay,rx,ry,
                                f,r,fx,fy,fc,fa,bx,by,bc,ba,indices,proposalsX,proposalsY,scores);
                        if (Double.isFinite(alternate)) {
                            out[i]=(byte)Math.round(clamp01(alternate)*255);
                            continue;
                        }
                    }
                    double z = clamp01((disagreement - 0.08) / (0.40 - 0.08));
                    double agreement = 1 - z * z * (3 - 2 * z);
                    int preferred=0;
                    if (cycle && disagreement > .08) {
                        double ea=cycleEvidence(ax,ay,x,y,t,width,height,tile,gw,gh,
                                fx,fy,fc,fa,bx,by,bc,ba,indices,spatial,inverseScratch,next);
                        double eb=cycleEvidence(rx,ry,x,y,1-t,width,height,tile,gw,gh,
                                bx,by,bc,ba,fx,fy,fc,fa,indices,spatial,inverseScratch,next);
                        preferred=cyclePreference(wa,wb,ea,eb);
                    }
                    if (preferred>0) wb *= agreement;
                    else if (preferred<0) wa *= agreement;
                    else if (wa > wb * 1.15) wb *= agreement;
                    else if (wb > wa * 1.15) wa *= agreement;
                    else if (t < 0.5) wb *= agreement;
                    else wa *= agreement;
                    double weightA = phaseWeights ? (1 - t) * wa : wa;
                    double temporalWeightB = phaseWeights ? t * wb : wb;
                    double total = weightA + temporalWeightB;
                    double weightB = temporalWeightB / (guardedConfidence ? total : Math.max(total, 1.0e-5));
                    color = guardedConfidence && (weightB <= 0 || ca == cb) ? ca
                            : guardedConfidence && weightB >= 1 ? cb : encoded(la + (lb - la) * weightB);
                } else color = va ? ca : cb;
                out[i] = (byte) Math.round(clamp01(color) * 255);
            }
        }
        return out;
    }

    private static void validate(float[] values, int n, boolean unit) {
        if (values == null || values.length != n)
            throw new IllegalArgumentException("Invalid flow grid size");
        for (float v : values)
            if (!Float.isFinite(v) || (unit ? v < 0 || v > 1 : Math.abs(v) > 64))
                throw new IllegalArgumentException("Invalid flow or confidence value");
    }

    // Tile-centred coordinates, same nearest-guide tie rule as shader.
    private static int taps(double x, double y, int tile, int gw, int gh,
            int[] indices, double[] w) {
        double gx = Math.max(0, Math.min(gw - 1, (x - 0.5 * tile) / tile));
        double gy = Math.max(0, Math.min(gh - 1, (y - 0.5 * tile) / tile));
        int x0 = (int) gx, y0 = (int) gy;
        int x1 = Math.min(x0 + 1, gw - 1), y1 = Math.min(y0 + 1, gh - 1);
        double dx = gx - x0, dy = gy - y0;
        indices[0] = y0 * gw + x0; indices[1] = y0 * gw + x1;
        indices[2] = y1 * gw + x0; indices[3] = y1 * gw + x1;
        w[0] = (1 - dx) * (1 - dy); w[1] = dx * (1 - dy);
        w[2] = (1 - dx) * dy; w[3] = dx * dy;
        return indices[(dx <= 0.5 ? 0 : 1) + (dy <= 0.5 ? 0 : 2)];
    }

    private static void sample(float[] x, float[] y, float[] confidence,
            float[] consistency, int[] indices, double[] spatial, int guide, double[] result) {
        double scale = 1.5 + 0.08 * Math.hypot(x[guide], y[guide]);
        double sx = 0, sy = 0, sc = 0, sr = 0, total = 0;
        for (int j = 0; j < 4; j++) {
            int k = indices[j];
            double dx = x[k] - x[guide], dy = y[k] - y[guide];
            double w = spatial[j] * (0.05 + 0.95 * confidence[k])
                    / (1 + 2 * (dx * dx + dy * dy) / (scale * scale));
            sx += w * x[k]; sy += w * y[k]; sc += w * confidence[k];
            total += w;
            // Shader samples the separate consistency texture bilinearly.
            sr += spatial[j] * consistency[k];
        }
        if (total <= 1.0e-5) {
            result[0] = x[guide]; result[1] = y[guide]; result[2] = confidence[guide];
        } else {
            result[0] = sx / total; result[1] = sy / total;
            result[2] = clamp01(sc / total);
        }
        result[3] = clamp01(sr);
    }

    /** Invert q=p+phase*flow(p), starting from the existing approximation.
     * Only accept a strictly smaller geometric residual on the same local
     * motion branch and with sufficient relative evidence. No extrapolation.
     * Retain original coordinates AND reliability on rejection.
     */
    private static void inverseSource(double qx, double qy, double phase,
            int w, int h, int tile, int gw, int gh,
            float[] dx, float[] dy, float[] confidence, float[] consistency,
            double[] seed, int[] indices, double[] spatial, double[] field,
            double[] next, double[] output) {
        double sx=qx-phase*seed[0], sy=qy-phase*seed[1];
        output[0]=sx; output[1]=sy;
        double evidence=seed[2]*seed[3];
        if (evidence<=1e-5 || !inside(sx,sy,w,h)) return;
        double seedX=seed[0], seedY=seed[1];
        double limit=1.5+.08*Math.hypot(seedX,seedY);
        int guide=taps(sx,sy,tile,gw,gh,indices,spatial);
        sample(dx,dy,confidence,consistency,indices,spatial,guide,field);
        if (!compatible(field,seedX,seedY,evidence,limit)) return;
        double initial=Math.hypot(sx+phase*field[0]-qx,sy+phase*field[1]-qy);
        double best=initial;
        if (best<=1e-7) return;
        double bestX=sx,bestY=sy;
        double bestFx=field[0],bestFy=field[1],bestC=field[2],bestR=field[3];
        for (int step=0;step<4;step++) {
            double nx=sx-.75*(sx+phase*field[0]-qx);
            double ny=sy-.75*(sy+phase*field[1]-qy);
            if (!inside(nx,ny,w,h)
                    || Math.hypot(nx-output[0],ny-output[1])>limit) break;
            guide=taps(nx,ny,tile,gw,gh,indices,spatial);
            sample(dx,dy,confidence,consistency,indices,spatial,guide,next);
            if (!compatible(next,seedX,seedY,evidence,limit)) break;
            double residual=Math.hypot(nx+phase*next[0]-qx,ny+phase*next[1]-qy);
            if (residual>=best-1e-7) break;
            best=residual;
            bestX=nx; bestY=ny;
            bestFx=next[0]; bestFy=next[1]; bestC=next[2]; bestR=next[3];
            sx=nx; sy=ny;
            System.arraycopy(next,0,field,0,4);
        }
        // Require a material relative improvement. A smaller inverse
        // residual is not proof of correct visibility or actual motion.
        if (best<initial*.9) {
            output[0]=bestX; output[1]=bestY;
            seed[0]=bestFx; seed[1]=bestFy; seed[2]=bestC; seed[3]=bestR;
        }
    }

    /** Fixed 3x3 patch, same valid support for all hypotheses. Compare decoded
     * intensities, not a golden image. Return infinity if either footprint
     * leaves the image or has no useful texture in one endpoint.
     */
    private static double localCost(byte[] a,byte[] b,int w,int h,
            double ax,double ay,double bx,double by) {
        if (!inside(ax-1,ay-1,w,h) || !inside(ax+1,ay+1,w,h)
                || !inside(bx-1,by-1,w,h) || !inside(bx+1,by+1,w,h))
            return Double.POSITIVE_INFINITY;
        double minA=1,maxA=0,minB=1,maxB=0,error=0;
        for(int j=-1;j<=1;j++) for(int i=-1;i<=1;i++) {
            double va=linear(sampleFrame(a,w,h,ax+i,ay+j,true));
            double vb=linear(sampleFrame(b,w,h,bx+i,by+j,true));
            minA=Math.min(minA,va); maxA=Math.max(maxA,va);
            minB=Math.min(minB,vb); maxB=Math.max(maxB,vb);
            error+=(i==0 && j==0 ? 4 : 1)*Math.abs(va-vb);
        }
        if (maxA-minA<.04 || maxB-minB<.04) return Double.POSITIVE_INFINITY;
        return error/12;
    }

    private static int addProposal(double dx,double dy,double[] px,double[] py,int count) {
        for(int k=0;k<count;k++) if(Math.hypot(dx-px[k],dy-py[k])<.125) return count;
        px[count]=dx; py[count]=dy;
        return count+1;
    }

    /** At most ten candidate trajectories, from the two interpolated vectors
     * and four adjacent tiles of each endpoint. Negative reverse vectors
     * share the forward convention. All candidates use the same phase.
     * NaN means preserve the old reconstruction byte-for-byte.
     */
    private static double localCandidate(byte[] a,byte[] b,int w,int h,int x,int y,double t,
            double ax,double ay,double rx,double ry,double[] f,double[] r,
            float[] fx,float[] fy,float[] fc,float[] fa,
            float[] bx,float[] by,float[] bc,float[] ba,int[] indices,
            double[] px,double[] py,double[] scores) {
        double base=localCost(a,b,w,h,ax,ay,rx,ry);
        if (!Double.isFinite(base) || base<.035) return Double.NaN;
        int n=addProposal(f[0],f[1],px,py,0);
        n=addProposal(-r[0],-r[1],px,py,n);
        for(int k:indices) {
            if(fc[k]*fa[k]>.01) n=addProposal(fx[k],fy[k],px,py,n);
            if(bc[k]*ba[k]>.01) n=addProposal(-bx[k],-by[k],px,py,n);
        }
        int best=-1;
        double bestScore=Double.POSITIVE_INFINITY;
        for(int k=0;k<n;k++) {
            double dx=px[k],dy=py[k];
            // Avoid large unsupported jumps from both original local vectors.
            double distance=Math.min(Math.hypot(dx-f[0],dy-f[1]),Math.hypot(dx+r[0],dy+r[1]));
            double limit=1.5+.08*Math.max(Math.hypot(f[0],f[1]),Math.hypot(r[0],r[1]));
            scores[k]=distance<=limit?localCost(a,b,w,h,x-t*dx,y-t*dy,
                    x+(1-t)*dx,y+(1-t)*dy):Double.POSITIVE_INFINITY;
            if(scores[k]<bestScore) {best=k;bestScore=scores[k];}
        }
        if(best<0 || bestScore>.075 || bestScore>base*.65 || base-bestScore<.025)
            return Double.NaN;
        // A substantially different near-tied trajectory is ambiguous.
        for(int k=0;k<n;k++) if(k!=best && Math.hypot(px[k]-px[best],py[k]-py[best])>=.5
                && scores[k]<bestScore+.012) return Double.NaN;
        double dx=px[best],dy=py[best];
        double va=linear(sampleFrame(a,w,h,x-t*dx,y-t*dy,true));
        double vb=linear(sampleFrame(b,w,h,x+(1-t)*dx,y+(1-t)*dy,true));
        // A low patch cost must not hide a large disagreement at its centre.
        if(Math.abs(va-vb)>.08) return Double.NaN;
        return encoded((1-t)*va+t*vb);
    }

    /** Directional evidence at the actual source and its projected opposite
     * endpoint. Not a calibrated occlusion probability. Out-of-image or
     * unsupported trajectories have no positive evidence.
     */
    private static double cycleEvidence(double sx,double sy,double qx,double qy,double phase,
            int w,int h,int tile,int gw,int gh,
            float[] dx,float[] dy,float[] confidence,float[] consistency,
            float[] rdx,float[] rdy,float[] rconfidence,float[] rconsistency,
            int[] indices,double[] spatial,double[] local,double[] reverse) {
        if (!inside(sx,sy,w,h)) return 0.;
        int guide=taps(sx,sy,tile,gw,gh,indices,spatial);
        sample(dx,dy,confidence,consistency,indices,spatial,guide,local);
        double tx=sx+local[0],ty=sy+local[1];
        if (!inside(tx,ty,w,h)) return 0.;
        guide=taps(tx,ty,tile,gw,gh,indices,spatial);
        sample(rdx,rdy,rconfidence,rconsistency,indices,spatial,guide,reverse);
        double confidencePair=Math.min(local[2],reverse[2]);
        if (confidencePair<.15) return 0.;
        double cycleError=Math.hypot(local[0]+reverse[0],local[1]+reverse[1]);
        double threshold=.5+.01*(Math.hypot(local[0],local[1])+Math.hypot(reverse[0],reverse[1]));
        double projection=Math.hypot(sx+phase*local[0]-qx,sy+phase*local[1]-qy);
        double norm=projection/(.5+.05*Math.hypot(local[0],local[1]));
        return confidencePair*clamp01(1-cycleError/threshold)/(1+norm*norm);
    }

    /** Override the original conflict winner only for materially stronger
     * directional evidence. Never create an invalid source or increase its
     * weight. On ambiguity use exactly the previous conflict rule.
     */
    private static int cyclePreference(double wa,double wb,double ea,double eb) {
        if (ea>=.10 && ea>1.5*eb && wa*ea>1.25*wb*eb) return 1;
        if (eb>=.10 && eb>1.5*ea && wb*eb>1.25*wa*ea) return -1;
        return 0;
    }

    private static boolean compatible(double[] field,double dx,double dy,double evidence,double limit) {
        return field[2]*field[3]>1e-5 && field[2]*field[3]>=.5*evidence
                && Math.hypot(field[0]-dx,field[1]-dy)<=limit;
    }

    private static boolean inside(double x, double y, int w, int h) {
        return x >= 0 && y >= 0 && x <= w - 1 && y <= h - 1;
    }

    private static double sampleFrame(byte[] frame, int w, int h, double x, double y) {
        return sampleFrame(frame, w, h, x, y, true);
    }

    private static double sampleFrame(byte[] frame, int w, int h, double x, double y, boolean linearWarp) {
        int x0 = (int) x, y0 = (int) y;
        int x1 = Math.min(x0 + 1, w - 1), y1 = Math.min(y0 + 1, h - 1);
        double dx = x - x0, dy = y - y0;
        if (!linearWarp) {
            double top = (frame[y0 * w + x0] & 255) * (1 - dx)
                    + (frame[y0 * w + x1] & 255) * dx;
            double bottom = (frame[y1 * w + x0] & 255) * (1 - dx)
                    + (frame[y1 * w + x1] & 255) * dx;
            return (top * (1 - dy) + bottom * dy) / 255.0;
        }
        double a = (frame[y0 * w + x0] & 255) / 255.0;
        double b = (frame[y0 * w + x1] & 255) / 255.0;
        double c = (frame[y1 * w + x0] & 255) / 255.0;
        double d = (frame[y1 * w + x1] & 255) / 255.0;
        if ((dx == 0 && dy == 0) || (a == b && a == c && a == d)) return a;
        double top = linear(a) * (1 - dx) + linear(b) * dx;
        double bottom = linear(c) * (1 - dx) + linear(d) * dx;
        return encoded(top * (1 - dy) + bottom * dy);
    }

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }
    private static double linear(double v) {
        return v < 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }
    private static double encoded(double v) {
        v = clamp01(v);
        return v < 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
    }

    static void selfTest() {
        int[] indices = new int[4]; double[] spatial = new double[4], sampled = new double[4];
        int guide = taps(7, 0, 8, 2, 1, indices, spatial);
        float[] vx = {0, 16}, zero2 = {0, 0}, one2 = {1, 1};
        sample(vx, zero2, one2, one2, indices, spatial, guide, sampled);
        check(sampled[0] < 0.2 && sampled[0] >= 0,
                "Edge-aware interpolation must suppress the incompatible vector (bilinear would be 6 px)");
        byte[] dark = new byte[9], bright = new byte[9];
        java.util.Arrays.fill(bright, (byte) 255);
        float[] zero = {0}, one = {1};
        check(java.util.Arrays.equals(reconstruct(3, 3, 8, 0.25f, dark, bright,
                zero, zero, one, one, zero, zero, one, one), dark), "Conflicting colors choose nearer A");
        check(java.util.Arrays.equals(reconstruct(3, 3, 8, 0.75f, dark, bright,
                zero, zero, one, one, zero, zero, one, one), bright), "Conflicting colors choose nearer B");
        check(java.util.Arrays.equals(reconstruct(3, 3, 8, 0.25f, dark, bright,
                zero, zero, zero, zero, zero, zero, one, one), bright), "One-sided valid warp");
        check(java.util.Arrays.equals(reconstruct(3, 3, 8, 0.75f, dark, bright,
                zero, zero, zero, zero, zero, zero, zero, zero), bright), "No valid warp falls back to genuine B");
        byte[] mildA = new byte[9], mildB = new byte[9];
        java.util.Arrays.fill(mildA, (byte) 180);
        java.util.Arrays.fill(mildB, (byte) 185);
        for (float t : new float[]{0.25f, 0.33333334f, 0.5f, 0.6666667f, 0.75f}) {
            byte[] generated = reconstruct(3, 3, 8, t, mildA, mildB,
                    zero, zero, one, one, zero, zero, one, one);
            int expected = (int) Math.round(255 * encoded((1-t)*linear(180/255.0)+t*linear(185/255.0)));
            for (byte value : generated) check((value & 255)==expected, "Phase-aware fusion");
        }
        float[] tiny = {1.0e-6f};
        check(java.util.Arrays.equals(reconstruct(3, 3, 8, 0.75f, dark, bright,
                zero, zero, tiny, one, zero, zero, tiny, one), bright),
                "Low-confidence two-direction fallback must preserve nearest real B");
        check(java.util.Arrays.equals(reconstruct(3, 3, 8, 0.25f, dark, bright,
                zero, zero, zero, one, zero, zero, tiny, one), dark),
                "Low-confidence lone direction must fall back to nearest real A");
        check(Math.abs(sampleFrame(new byte[]{0,(byte)255},2,1,.5,0)-encoded(.5))<1e-9,
                "Fractional warp must interpolate decoded linear light");
        check(Math.abs(sampleFrame(new byte[]{0,(byte)255},2,1,.5,0,false)-.5)<1e-12,
                "Legacy encoded interpolation control");
        for (String mode : new String[]{"000","001","010","011","100","101","110","111"}) {
            byte[] result = reconstruct(3,3,8,.25f,mildA,mildB,
                    zero,zero,one,one,zero,zero,one,one,"edge-ablation-"+mode);
            int expected = (int)Math.round(255*encoded(linear(180/255.)+
                    (linear(185/255.)-linear(180/255.))*(mode.charAt(1)=='1'?.25:.5)));
            for (byte value : result) check((value & 255)==expected,"Ablation phase control "+mode);
        }
        check(!supports("edge-ablation-112") && !supports("edge-ablation-00"),"Reject unknown variant");
        byte[] identical = {(byte) 17, (byte) 42, (byte) 100, (byte) 250, 0, 1, 2, 3, 4};
        check(java.util.Arrays.equals(reconstruct(3, 3, 8, 0.5f, identical, identical,
                zero, zero, one, one, zero, zero, one, one), identical), "Static image must remain unchanged");
        // Nonconstant, gently varying source field. Check the actual
        // interpolated field residual, not an assumed analytic linear field.
        float[] affine={1,2,3}, zeros={0,0,0}, ones={1,1,1};
        double[] seed=new double[4], scratch=new double[4], next=new double[4], pos=new double[2];
        int qx=12, qy=4;
        guide=taps(qx,qy,8,3,1,indices,spatial);
        sample(affine,zeros,ones,ones,indices,spatial,guide,seed);
        double initialX=qx-.75*seed[0];
        guide=taps(initialX,qy,8,3,1,indices,spatial);
        sample(affine,zeros,ones,ones,indices,spatial,guide,scratch);
        double residual=Math.abs(initialX+.75*scratch[0]-qx);
        inverseSource(qx,qy,.75,24,8,8,3,1,affine,zeros,ones,ones,
                seed,indices,spatial,scratch,next,pos);
        check(Math.abs(pos[0]+.75*seed[0]-qx)<residual*.1,"Inverse warp reduces geometric residual");
        check(pos[1]==qy,"No invented vertical motion");
        double[] constantSeed={2,0,1,1};
        float[] constant={2,2,2};
        inverseSource(qx,qy,.5,24,8,8,3,1,constant,zeros,ones,ones,
                constantSeed,indices,spatial,scratch,next,pos);
        check(pos[0]==11 && pos[1]==qy && constantSeed[0]==2,"Constant translation is exact");
        double[] unsupported={2,0,1,1};
        inverseSource(qx,qy,.5,24,8,8,3,1,constant,zeros,zeros,ones,
                unsupported,indices,spatial,scratch,next,pos);
        check(pos[0]==11 && unsupported[2]==1,"Rejected correction retains original policy");
        double[] outside={2,0,1,1};
        inverseSource(0,qy,.5,24,8,8,3,1,constant,zeros,ones,ones,
                outside,indices,spatial,scratch,next,pos);
        check(pos[0]==-1 && outside[0]==2,"Out of bounds is not clamped into valid evidence");
        check(java.util.Arrays.equals(reconstruct(3,3,8,.5f,identical,identical,
                zero,zero,one,one,zero,zero,one,one,"edge-inverse-sdr"),identical),
                "Inverse static identity");
        // A reciprocal constant field is closed at the actual endpoint.
        float[] plus={2,2,2}, minus={-2,-2,-2}, wrong={1,1,1};
        double e=cycleEvidence(10,4,11,4,.5,24,8,8,3,1,
                plus,zeros,ones,ones,minus,zeros,ones,ones,indices,spatial,scratch,next);
        check(Math.abs(e-1)<1e-12,"Closed trajectory evidence");
        check(cycleEvidence(10,4,11,4,.5,24,8,8,3,1,
                plus,zeros,ones,ones,wrong,zeros,ones,ones,indices,spatial,scratch,next)==0,
                "Nonreciprocal trajectory rejected");
        check(cycleEvidence(23,4,23,4,.5,24,8,8,3,1,
                plus,zeros,ones,ones,minus,zeros,ones,ones,indices,spatial,scratch,next)==0,
                "No extrapolated trajectory");
        check(cycleEvidence(10,4,11,4,.5,24,8,8,3,1,
                plus,zeros,ones,ones,minus,zeros,zeros,ones,indices,spatial,scratch,next)==0,
                "No evidence without reciprocal confidence");
        check(cyclePreference(.4,.5,.9,.1)==1 && cyclePreference(.5,.4,.1,.9)==-1,
                "Symmetric directional preference");
        check(cyclePreference(.4,.5,.2,.2)==0 && cyclePreference(.4,.5,0,0)==0,
                "Ambiguous evidence keeps baseline");
        check(java.util.Arrays.equals(reconstruct(3,3,8,.25f,mildA,mildB,
                zero,zero,one,one,zero,zero,one,one,"edge-cycle-sdr"),
                reconstruct(3,3,8,.25f,mildA,mildB,zero,zero,one,one,zero,zero,one,one)),
                "Agreeing colors unchanged");
        check(java.util.Arrays.equals(reconstruct(3,3,8,.5f,identical,identical,
                zero,zero,one,one,zero,zero,one,one,"edge-cycle-sdr"),identical),
                "Cycle static identity");
        // A translated textured fixture has a unique common trajectory.
        byte[] localA=new byte[24*16],localB=new byte[24*16];
        java.util.Random random=new java.util.Random(721);
        for(int k=0;k<localA.length;k++) localA[k]=(byte)random.nextInt(256);
        for(int yy=0;yy<16;yy++) for(int xx=0;xx<24;xx++)
            localB[yy*24+xx]=localA[yy*24+Math.max(0,xx-2)];
        double[] ff={0,0,1,1},rr={-2,0,1,1};
        double[] px=new double[10],py=new double[10],sc=new double[10];
        double candidate=localCandidate(localA,localB,24,16,10,8,.5,10,8,11,8,
                ff,rr,new float[]{0},new float[]{0},one,one,new float[]{-2},new float[]{0},one,one,
                new int[]{0,0,0,0},px,py,sc);
        check(Double.isFinite(candidate) && Math.abs(candidate-(localA[8*24+9]&255)/255.)<1e-10,
                "Local common trajectory fixture");
        check(Double.isNaN(localCandidate(dark,bright,3,3,1,1,.5,1,1,1,1,
                ff,rr,zero,zero,one,one,zero,zero,one,one,new int[]{0,0,0,0},px,py,sc)),
                "Flat ambiguous patch retains baseline");
        check(Double.isInfinite(localCost(localA,localB,24,16,0,8,1,8)),
                "Local patch must not extrapolate");
        check(java.util.Arrays.equals(reconstruct(3,3,8,.5f,identical,identical,
                zero,zero,one,one,zero,zero,one,one,"edge-local-sdr"),identical),
                "Local static identity");
        boolean rejected = false;
        try {
            reconstruct(3, 3, 8, 0.5f, dark, bright,
                    new float[]{Float.NaN}, zero, one, one, zero, zero, one, one);
        } catch (IllegalArgumentException expected) { rejected = true; }
        check(rejected, "Nonfinite vector must be rejected");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
