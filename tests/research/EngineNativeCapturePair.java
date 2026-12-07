package dev.lsiwo.motionfg;

/** Test-only bridge for explicitly SDR, opaque RGBA8 completed readbacks.
 * No GL calls or native work. Caller owns the capture generation and timestamps. */
final class EngineNativeCapturePair {
    static final int MAX_PIXELS=4096;
    static final long MAX_GAP_NS=100_000_000L;
    enum Status { PRIMED, PAIRED, GAP, STALE }
    static final class Frame {
        final long generation,index,time;
        final int width,height;
        private final short[] rgb;
        Frame(long generation,long index,long time,int width,int height,byte[] bottomLeftRgba) {
            long n=(long)width*height;
            if(generation<0||index<0||time<=0||width<=0||height<=0||n>MAX_PIXELS
                    ||bottomLeftRgba==null||bottomLeftRgba.length!=4*n)
                throw new IllegalArgumentException("Invalid SDR capture");
            this.generation=generation;this.index=index;this.time=time;this.width=width;this.height=height;
            rgb=new short[(int)n*3];
            for(int y=0;y<height;y++)for(int x=0;x<width;x++) {
                int src=4*((height-1-y)*width+x),dst=3*(y*width+x);
                if((bottomLeftRgba[src+3]&255)!=255)throw new IllegalArgumentException("Nonopaque capture");
                for(int c=0;c<3;c++)rgb[dst+c]=(short)(bottomLeftRgba[src+c]&255);
            }
        }
        short[] pixels() {return rgb.clone();}
    }
    static final class Offer {
        final Status status;
        final Frame older,newer;
        private Offer(Status status,Frame older,Frame newer) {
            this.status=status;this.older=older;this.newer=newer;
        }
    }
    private long generation=-1;
    private Frame latest;
    synchronized void reset(long nextGeneration) {
        if(nextGeneration<0||nextGeneration<=generation)throw new IllegalArgumentException("Generation must increase");
        generation=nextGeneration;latest=null;
    }
    /** A missing capture index or excessive gap primes a new pair, never bridges it. */
    synchronized Offer accept(Frame frame) {
        if(frame==null)throw new IllegalArgumentException("Null capture");
        if(frame.generation!=generation)return new Offer(Status.STALE,null,null);
        Frame prior=latest;
        if(prior!=null) {
            if(frame.index<=prior.index||frame.time<=prior.time)return new Offer(Status.STALE,null,null);
            if(frame.width!=prior.width||frame.height!=prior.height)
                throw new IllegalArgumentException("Geometry changed without generation reset");
        }
        latest=frame;
        if(prior==null)return new Offer(Status.PRIMED,null,frame);
        if(frame.index-prior.index!=1||frame.time-prior.time>MAX_GAP_NS)
            return new Offer(Status.GAP,null,frame);
        return new Offer(Status.PAIRED,prior,frame);
    }
}
