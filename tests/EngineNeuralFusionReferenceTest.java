package dev.lsiwo.motionfg;

import java.io.DataInputStream;
import java.security.MessageDigest;
import java.nio.ByteBuffer;

/** Python-generated parity stream; host only, never included as a model asset. */
final class EngineNeuralFusionReferenceTest {
    private static void reject(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid input accepted");
    }

    private static void learned() throws Exception {
        DataInputStream in=new DataInputStream(System.in);
        byte[] mh=new byte[32],motion=new byte[EngineNeuralFgFrameReference.LearnedMotion.BYTES];
        byte[] fh=new byte[32],fusion=new byte[EngineNeuralFusionReference.MODEL_BYTES];
        in.readFully(mh);in.readFully(motion);in.readFully(fh);in.readFully(fusion);
        int w=in.readInt(),h=in.readInt();
        if(w!=16||h!=12)throw new AssertionError("Invalid fixture geometry");
        byte[] a=new byte[w*h],b=new byte[w*h];in.readFully(a);in.readFully(b);
        EngineModelCatalog.Approval approval=EngineModelCatalog.research(
                new EngineModelCatalog.Pin(EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1,fh,"learned parity"))
                .open(EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1,fusion);
        EngineNeuralFgFrameReference.Pair pair=EngineNeuralFgFrameReference.prepareLearnedResearch(a,b,w,h,motion,mh);
        byte[] bad=motion.clone();bad[0]^=1;
        reject(()->EngineNeuralFgFrameReference.prepareLearnedResearch(a,b,w,h,bad,mh));
        if(!java.util.Arrays.equals(a,pair.render(0,16_000_000L,false,approval))
                ||!java.util.Arrays.equals(b,pair.render(1,16_000_000L,false,approval)))
            throw new AssertionError("Learned endpoint mismatch");
        int max=0;
        for(double t:new double[]{.25,.5,.75}){
            byte[] expected=new byte[w*h];in.readFully(expected);
            byte[] actual=pair.render(t,16_000_000L,false,approval);
            for(int i=0;i<expected.length;i++)
                max=Math.max(max,Math.abs((expected[i]&255)-(actual[i]&255)));
        }
        if(max>1||in.read()!=-1)throw new AssertionError("Learned motion frame parity max="+max);
        // Same learned pair with distinct RGB channels, using analytic shared fusion.
        short[] ra=new short[3*a.length],rb=new short[3*b.length];
        for(int i=0;i<a.length;i++){
            ra[3*i]=(short)(a[i]&255);ra[3*i+1]=(short)(255-(a[i]&255));ra[3*i+2]=73;
            rb[3*i]=(short)(b[i]&255);rb[3*i+1]=(short)(255-(b[i]&255));rb[3*i+2]=73;
        }
        EngineNeuralFgFrameReference.RgbPair rgb=EngineNeuralFgFrameReference.prepareRgbLearnedResearch(ra,rb,w,h,motion,mh);
        if(!java.util.Arrays.equals(ra,rgb.render(0,16_000_000L,false))
                ||!java.util.Arrays.equals(rb,rgb.render(.5,0,false)))
            throw new AssertionError("RGB endpoint/reset contract");
        short[] color=rgb.render(.5,16_000_000L,false);
        for(int i=0;i<a.length;i++)if(color[3*i+2]!=73)
            throw new AssertionError("Shared RGB fusion changed constant blue");
        // Explicit SDR fusion adaptation with the actual checkpoint.
        for(double phase:new double[]{.25,1./3,.5,2./3,.75}){
            short[] fused=rgb.render(phase,16_000_000L,false,approval);
            if(!java.util.Arrays.equals(fused,rgb.render(phase,16_000_000L,false,approval)))
                throw new AssertionError("RGB learned fusion nondeterministic");
            for(int i=0;i<a.length;i++)if(fused[3*i+2]!=73)
                throw new AssertionError("Learned RGB fusion changed constant blue");
        }
        // Degenerate zero-motion gray RGB pair retains the grayscale feature contract.
        EngineNeuralFgFrameReference.Pair grayOne=EngineNeuralFgFrameReference.prepare(
                new byte[]{(byte)40},new byte[]{(byte)180},1,1);
        EngineNeuralFgFrameReference.RgbPair rgbOne=EngineNeuralFgFrameReference.prepareRgbAnalyticResearch(
                new short[]{40,40,40},new short[]{180,180,180},1,1,
                EngineNeuralFgFrameReference.RgbTransfer.SRGB_REC709);
        for(double phase:new double[]{.25,.5,.75}){
            int expected=grayOne.render(phase,16_000_000L,false,approval)[0]&255;
            for(short value:rgbOne.render(phase,16_000_000L,false,approval))
                if(Math.abs(value-expected)>1)throw new AssertionError("Gray RGB fusion mismatch");
        }
        // Distinct colors share the same quantized Rec.709 encoded luma.
        // Shift a nonrepeating chromatic texture by two pixels; midpoint
        // must be the one-pixel shift in the interior for the analytic path.
        short[] ca=new short[3*w*h],cb=new short[3*w*h];
        java.util.Random colors=new java.util.Random(83491);
        for(int i=0;i<w*h;i++){
            int red=colors.nextInt(256);
            ca[3*i]=(short)red;
            ca[3*i+1]=(short)Math.round((54-.2126*red)/.7152);
            if(ca[3*i+1]<0)ca[3*i+1]=0;
            if(Math.round(.2126*ca[3*i]+.7152*ca[3*i+1])!=54)
                throw new AssertionError("Invalid equal-luma fixture");
        }
        for(int y=0;y<h;y++)for(int x=0;x<w;x++)
            System.arraycopy(ca,3*(y*w+Math.max(0,x-2)),cb,3*(y*w+x),3);
        EngineNeuralFgFrameReference.RgbPair chroma=EngineNeuralFgFrameReference.prepareRgbAnalyticResearch(
                ca,cb,w,h,EngineNeuralFgFrameReference.RgbTransfer.SRGB_REC709);
        short[] chromaMid=chroma.render(.5,16_000_000L,false);
        for(int y=4;y<h-4;y++)for(int x=5;x<w-5;x++)for(int c=0;c<3;c++)
            if(Math.abs(chromaMid[3*(y*w+x)+c]-ca[3*(y*w+x-1)+c])>1)
                throw new AssertionError("Equal-luma motion reconstruction mismatch");
        short[] pa={0,256,512},pb={1023,768,512};
        EngineNeuralFgFrameReference.RgbPair pq=EngineNeuralFgFrameReference.prepareRgbAnalyticResearch(
                pa,pb,1,1,EngineNeuralFgFrameReference.RgbTransfer.PQ_REC2020);
        reject(()->pq.render(.5,16_000_000L,false,approval));
        short[] mid=pq.render(.5,16_000_000L,false);
        if(mid[0]<850||mid[0]>=1023||mid[1]<=256||mid[1]>=768||mid[2]!=512
                ||!java.util.Arrays.equals(pb,pq.render(1,16_000_000L,false)))
            throw new AssertionError("PQ linear-light reconstruction contract");
        System.out.println("LEARNED_MOTION_JAVA phases=3 max_code_error="+max+" RGB8 and PQ10 reference executed");
    }

    public static void main(String[] args) throws Exception {
        if(args.length==1&&args[0].equals("learned")){learned();return;}
        DataInputStream in = new DataInputStream(System.in);
        int id = in.readUnsignedByte();
        EngineNeuralFusionReference.Kind kind;
        if (id == 1) kind = EngineNeuralFusionReference.Kind.FG_FUSION;
        else if (id == 2) kind = EngineNeuralFusionReference.Kind.COVERAGE_REPAIR;
        else throw new AssertionError("Unknown fixture kind");
        byte[] hash = new byte[32];
        byte[] raw = new byte[EngineNeuralFusionReference.MODEL_BYTES];
        in.readFully(hash);
        in.readFully(raw);
        EngineNeuralFusionReference model = EngineNeuralFusionReference.load(raw, hash, kind);
        if (model.kind() != kind) throw new AssertionError("Wrong model kind");
        int count = in.readInt();
        if (count != 96) throw new AssertionError("Unexpected parity count");
        double max = 0.;
        for (int i = 0; i < count; ++i) {
            double[] x = new double[EngineNeuralFusionReference.FEATURES];
            for (int j = 0; j < x.length; ++j) x[j] = in.readDouble();
            double prior = in.readDouble(), expected = in.readDouble();
            double actual = model.predict(x, prior);
            double error = Math.abs(expected-actual);
            if (!Double.isFinite(actual) || actual < 0 || actual > 1 || error > 2e-12) {
                throw new AssertionError("Python/Java prediction mismatch: " + error);
            }
            max = Math.max(max, error);
        }
        if (in.read() != -1) throw new AssertionError("Trailing parity stream");
        // Exercise the new complete research frame provider with the same
        // actual checkpoint used by this existing parity stream.
        if(kind==EngineNeuralFusionReference.Kind.FG_FUSION){
            EngineModelCatalog.Approval approval=EngineModelCatalog.research(
                new EngineModelCatalog.Pin(EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1,hash,"existing parity stream"))
                .open(EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1,raw);
            byte[] a=new byte[48],b=new byte[48];
            for(int i=0;i<a.length;i++){a[i]=(byte)(i*73+19);b[i]=(byte)(i*31+71);}
            EngineNeuralFgFrameReference.Pair pair=EngineNeuralFgFrameReference.prepare(a,b,8,6);
            if(!java.util.Arrays.equals(a,pair.render(0,16_000_000L,false,approval))
                    ||!java.util.Arrays.equals(b,pair.render(.5,0,false,approval)))
                throw new AssertionError("FG frame endpoint/reset mismatch");
            byte[] mid=pair.render(.5,16_000_000L,false,approval);
            if(mid.length!=48||!java.util.Arrays.equals(mid,pair.render(.5,16_000_000L,false,approval)))
                throw new AssertionError("FG frame provider output mismatch");
        }
        byte[] bad = raw.clone();
        bad[bad.length-1] ^= 1;
        reject(() -> EngineNeuralFusionReference.load(bad, hash, kind));
        reject(() -> EngineNeuralFusionReference.load(new byte[0], hash, kind));
        EngineNeuralFusionReference.Kind wrong = kind == EngineNeuralFusionReference.Kind.FG_FUSION
                ? EngineNeuralFusionReference.Kind.COVERAGE_REPAIR : EngineNeuralFusionReference.Kind.FG_FUSION;
        reject(() -> EngineNeuralFusionReference.load(raw, hash, wrong));
        byte[] nonfinite = raw.clone();
        ByteBuffer.wrap(nonfinite).putDouble(5, Double.NaN);
        byte[] nonfiniteHash = MessageDigest.getInstance("SHA-256").digest(nonfinite);
        reject(() -> EngineNeuralFusionReference.load(nonfinite, nonfiniteHash, kind));
        reject(() -> model.predict(new double[11], .5));
        reject(() -> model.predict(new double[12], 0.));
        reject(() -> model.predict(new double[12], Double.NaN));
        double[] x = new double[12];
        x[0] = Double.POSITIVE_INFINITY;
        reject(() -> model.predict(x, .5));
        x[0] = 2.;
        reject(() -> model.predict(x, .5));
        x[0] = .25;
        double before = model.predict(x, .5);
        raw[5] ^= 1;
        if (model.predict(x, .5) != before) throw new AssertionError("Mutable checkpoint");
        System.out.println("NEURAL_JAVA_PARITY kind=" + kind + " cases=" + count
                + " max_abs_error=" + max + " integrity/schema/input guards passed");
    }
}
