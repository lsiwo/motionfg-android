package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;

/** Current-pair evidence for the bounded integer RGB motion reference. */
final class EngineNativeMotionConfidence {
    private EngineNativeMotionConfidence() {}
    static final class Limits {
        final double minReliability, maxCodeResidual, minTrustedFraction;
        Limits(double minReliability,double maxCodeResidual,double minTrustedFraction) {
            if(!unit(minReliability)||minReliability==0||!unit(maxCodeResidual)
                    ||!unit(minTrustedFraction)||minTrustedFraction==0)
                throw new IllegalArgumentException("Invalid confidence limits");
            this.minReliability=minReliability;this.maxCodeResidual=maxCodeResidual;
            this.minTrustedFraction=minTrustedFraction;
        }
    }
    static final class Evidence {
        final int pixels, reciprocalPairs, trustedPairs, trustedMovingPairs;
        final double forwardMeanReliability, reverseMeanReliability, trustedFraction;
        final boolean admitted;
        private Evidence(int pixels,int reciprocalPairs,int trustedPairs,int trustedMovingPairs,
                double forwardMeanReliability,double reverseMeanReliability,Limits limits) {
            this.pixels=pixels;this.reciprocalPairs=reciprocalPairs;this.trustedPairs=trustedPairs;
            this.trustedMovingPairs=trustedMovingPairs;
            this.forwardMeanReliability=forwardMeanReliability;this.reverseMeanReliability=reverseMeanReliability;
            this.trustedFraction=(double)trustedPairs/pixels;
            this.admitted=trustedFraction>=limits.minTrustedFraction;
        }
    }
    private static boolean unit(double v) { return Double.isFinite(v)&&v>=0&&v<=1; }
    private static final class Direction {
        final int[] dx,dy;
        final double[] confidence,reliability;
        Direction(ByteBuffer in,int n) {
            dx=new int[n];dy=new int[n];confidence=new double[n];reliability=new double[n];
            for(int i=0;i<n;i++) {dx[i]=in.getInt();dy[i]=in.getInt();confidence[i]=in.getDouble();reliability[i]=in.getDouble();}
        }
        int endpoint(int i,int w) {return (i/w+dy[i])*w+i%w+dx[i];}
        double validate(Direction reverse,int w) {
            double sum=0;
            for(int i=0;i<dx.length;i++) {
                int j=endpoint(i,w),x=dx[i]+reverse.dx[j],y=dy[i]+reverse.dy[j];
                double expected=confidence[i]*reverse.confidence[j]/(1.+x*x+y*y);
                if(Math.abs(expected-reliability[i])>2e-12) throw new IllegalArgumentException("Inconsistent reciprocal evidence");
                sum+=reliability[i];
            }
            return sum/dx.length;
        }
    }
    /** Count each exactly reciprocal link once. Code residual is max-channel
     * normalized code difference, not a perceptual/linear HDR error metric.
     * Caller owns stable buffers for this synchronous evaluation. */
    static Evidence evaluate(short[] a,short[] b,int w,int h,int maximum,byte[] field,Limits limits) {
        if(limits==null||(maximum!=255&&maximum!=1023)||!EngineNativeMotionReference.valid(field,w,h)
                ||a==null||b==null||a.length!=3L*w*h||b.length!=3L*w*h)
            throw new IllegalArgumentException("Invalid confidence input");
        int n=w*h;
        for(short[] frame:new short[][]{a,b}) for(short code:frame)
            if(code<0||code>maximum) throw new IllegalArgumentException("Invalid RGB code");
        ByteBuffer in=ByteBuffer.wrap(field);
        Direction f=new Direction(in,n),r=new Direction(in,n);
        double mf=f.validate(r,w),mr=r.validate(f,w);
        int reciprocal=0,trusted=0,moving=0;
        for(int i=0;i<n;i++) {
            int j=f.endpoint(i,w);
            if(r.endpoint(j,w)!=i) continue;
            reciprocal++;
            if(Math.min(f.reliability[i],r.reliability[j])<limits.minReliability) continue;
            int diff=0;
            for(int c=0;c<3;c++) diff=Math.max(diff,Math.abs(a[3*i+c]-b[3*j+c]));
            if((double)diff/maximum>limits.maxCodeResidual) continue;
            trusted++;
            if(i!=j) moving++;
        }
        return new Evidence(n,reciprocal,trusted,moving,mf,mr,limits);
    }
}
