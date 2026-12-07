package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;

/** Current-pair evidence for the bounded integer RGB motion reference. */
final class EngineNativeMotionConfidence {
    private EngineNativeMotionConfidence() {}
    static final class Limits {
        final double minReliability, maxCodeResidual, minTrustedFraction;
        final int tileEdge;
        final double minTileTrustedFraction;
        Limits(double minReliability,double maxCodeResidual,double minTrustedFraction) {
            this(minReliability,maxCodeResidual,minTrustedFraction,0,0);
        }
        /** Optional spatial guard; 0/0 disables it for baseline comparison. */
        Limits(double minReliability,double maxCodeResidual,double minTrustedFraction,int tileEdge,double minTileTrustedFraction) {
            if(!unit(minReliability)||minReliability==0||!unit(maxCodeResidual)
                    ||!unit(minTrustedFraction)||minTrustedFraction==0||!unit(minTileTrustedFraction)
                    ||tileEdge<0||tileEdge>64||(tileEdge==0)!=(minTileTrustedFraction==0))
                throw new IllegalArgumentException("Invalid confidence limits");
            this.minReliability=minReliability;this.maxCodeResidual=maxCodeResidual;
            this.minTrustedFraction=minTrustedFraction;this.tileEdge=tileEdge;this.minTileTrustedFraction=minTileTrustedFraction;
        }
    }
    static final class Evidence {
        final int pixels, reciprocalPairs, trustedPairs, trustedMovingPairs;
        final double forwardMeanReliability, reverseMeanReliability, trustedFraction;
        final boolean admitted, spatialChecked, spatialAdmitted;
        final double minForwardTileTrustedFraction,minReverseTileTrustedFraction;
        private Evidence(int pixels,int reciprocalPairs,int trustedPairs,int trustedMovingPairs,
                double forwardMeanReliability,double reverseMeanReliability,Limits limits,double minForward,double minReverse) {
            this.pixels=pixels;this.reciprocalPairs=reciprocalPairs;this.trustedPairs=trustedPairs;
            this.trustedMovingPairs=trustedMovingPairs;
            this.forwardMeanReliability=forwardMeanReliability;this.reverseMeanReliability=reverseMeanReliability;
            this.trustedFraction=(double)trustedPairs/pixels;
            this.spatialChecked=limits.tileEdge!=0;
            this.minForwardTileTrustedFraction=minForward;this.minReverseTileTrustedFraction=minReverse;
            this.spatialAdmitted=!spatialChecked||(minForward>=limits.minTileTrustedFraction&&minReverse>=limits.minTileTrustedFraction);
            this.admitted=trustedFraction>=limits.minTrustedFraction&&spatialAdmitted;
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
        int edge=limits.tileEdge,cols=edge==0?0:(w+edge-1)/edge,rows=edge==0?0:(h+edge-1)/edge;
        int[] forward=new int[cols*rows],reverse=new int[cols*rows];
        for(int i=0;i<n;i++) {
            int j=f.endpoint(i,w);
            if(r.endpoint(j,w)!=i) continue;
            reciprocal++;
            if(Math.min(f.reliability[i],r.reliability[j])<limits.minReliability) continue;
            int diff=0;
            for(int c=0;c<3;c++) diff=Math.max(diff,Math.abs(a[3*i+c]-b[3*j+c]));
            if((double)diff/maximum>limits.maxCodeResidual) continue;
            trusted++;
            if(edge!=0) {
                forward[(i/w/edge)*cols+i%w/edge]++;
                reverse[(j/w/edge)*cols+j%w/edge]++;
            }
            if(i!=j) moving++;
        }
        double minF=Double.NaN,minR=Double.NaN;
        if(edge!=0) {
            minF=1;minR=1;
            for(int y=0;y<rows;y++) for(int x=0;x<cols;x++) {
                int count=Math.min(edge,w-x*edge)*Math.min(edge,h-y*edge),k=y*cols+x;
                minF=Math.min(minF,(double)forward[k]/count);
                minR=Math.min(minR,(double)reverse[k]/count);
            }
        }
        return new Evidence(n,reciprocal,trusted,moving,mf,mr,limits,minF,minR);
    }
}
