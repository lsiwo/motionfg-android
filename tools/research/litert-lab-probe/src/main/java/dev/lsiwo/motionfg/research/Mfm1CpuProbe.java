package dev.lsiwo.motionfg.research;

import android.content.res.AssetManager;
import com.google.ai.edge.litert.Accelerator;
import com.google.ai.edge.litert.CompiledModel;
import com.google.ai.edge.litert.TensorBuffer;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Research Android instrumentation helper. No renderer caller or app asset registration. */
public final class Mfm1CpuProbe {
    private static final String TFLITE = "mfm1.tflite";
    private static final String MODEL_HASH = "0faefc137b7d29acdb9f05bb0fa7b9ac9ca177b93119f0d0c833581a0f916dd2";
    private static final String REF_HASH = "cc727609fd822e0774fa22276e1c7454df908378ffd31437d3a46cf2f7483f78";
    private static final int FEATURES=6, HIDDEN=12, REPS=120, WARMUP=24;

    private Mfm1CpuProbe() {}

    static byte[] readPinned(InputStream input, int length, String digest) throws Exception {
        byte[] bytes = input.readNBytes(length+1);
        byte[] expected = new byte[32];
        for (int i=0;i<32;i++) expected[i]=(byte)Integer.parseInt(digest.substring(i*2,i*2+2),16);
        if (bytes.length!=length || !MessageDigest.isEqual(expected,MessageDigest.getInstance("SHA-256").digest(bytes)))
            throw new IOException("Unexpected model asset");
        return bytes;
    }

    private static byte[] readPinnedAsset(AssetManager assets,String name,int length,String digest) throws Exception {
        try (InputStream input=assets.open(name)) { return readPinned(input,length,digest); }
    }

    static double[] referenceWeights(byte[] reference) throws IOException {
        var buffer=ByteBuffer.wrap(reference);
        if (reference.length!=780 || buffer.getInt()!=0x4d464d31) throw new IOException("Invalid MFM1");
        double[] weights=new double[97];
        for (int i=0;i<weights.length;i++){
            weights[i]=buffer.getDouble();
            if (!Double.isFinite(weights[i]) || Math.abs(weights[i])>100) throw new IOException("Invalid coefficient");
        }
        return weights;
    }

    static double reference(double[] weights,float[] input,int row) {
        double score=0.;
        for(int j=0;j<HIDDEN;j++){
            double z=0.;
            for(int k=0;k<FEATURES;k++) z+=weights[j*FEATURES+k]*input[row*FEATURES+k];
            score+=weights[84+j]*Math.tanh(z+weights[72+j]);
        }
        return score+weights[96];
    }

    private static long pct(long[] a,double p){
        long[] values=a.clone();
        Arrays.sort(values);
        return values[(int)Math.ceil(p*values.length)-1];
    }

    public static List<String> run(AssetManager assets) throws Exception {
        readPinnedAsset(assets,TFLITE,1332,MODEL_HASH);
        double[] weights=referenceWeights(readPinnedAsset(assets,"motion.mfm",780,REF_HASH));
        var options=new CompiledModel.Options(Accelerator.CPU);
        options.setCpuOptions(new CompiledModel.CpuOptions(1,null,null));
        ArrayList<String> summaries=new ArrayList<>();
        summaries.add("batch,max_abs_error,copy_in_p50_ns,copy_in_p95_ns,invoke_p50_ns,invoke_p95_ns,copy_out_p50_ns,copy_out_p95_ns,total_p50_ns,total_p95_ns");
        for (int rows:new int[]{1,32,256}){
            float[] features=new float[Math.multiplyExact(rows,FEATURES)];
            Random rng=new Random(381222L+rows);
            for (int i=0;i<features.length;i++) features[i]=rng.nextFloat();
            double[] expected=new double[rows];
            for (int i=0;i<rows;i++) expected[i]=reference(weights,features,i);
            var samples=new long[4][REPS];
            double max=0.;
            // Asset bytes are immutable within the same instrumentation APK.
            try (CompiledModel model=CompiledModel.create(assets,TFLITE,options)){
                if (rows!=1) model.resizeInputTensor("features",new int[]{rows,FEATURES});
                List<TensorBuffer> in=model.createInputBuffers();
                try {
                    List<TensorBuffer> out=model.createOutputBuffers();
                    try {
                        if (in.size()!=1 || out.size()!=1) throw new IOException("Unexpected tensor count");
                        for(int i=-WARMUP;i<REPS;i++){
                            long t0=System.nanoTime();
                            in.get(0).writeFloat(features);
                            long t1=System.nanoTime();
                            model.run(in,out);
                            long t2=System.nanoTime();
                            float[] scores=out.get(0).readFloat();
                            long t3=System.nanoTime();
                            if (scores.length!=rows) throw new IOException("Unexpected work size");
                            for(int j=0;j<rows;j++){
                                double error=Math.abs(scores[j]-expected[j]);
                                if (!Double.isFinite(error) || error>1e-5) throw new IOException("MFM1 parity failure");
                                max=Math.max(max,error);
                            }
                            if (i>=0){
                                samples[0][i]=t1-t0; samples[1][i]=t2-t1;
                                samples[2][i]=t3-t2; samples[3][i]=t3-t0;
                            }
                        }
                    } finally { out.forEach(TensorBuffer::close); }
                } finally { in.forEach(TensorBuffer::close); }
            }
            StringBuilder result=new StringBuilder(rows+","+max);
            for (long[] values:samples) result.append(',').append(pct(values,.50)).append(',').append(pct(values,.95));
            summaries.add(result.toString());
        }
        return List.copyOf(summaries);
    }
}
