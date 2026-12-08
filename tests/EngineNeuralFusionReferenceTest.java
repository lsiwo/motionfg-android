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

    public static void main(String[] args) throws Exception {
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
