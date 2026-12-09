package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

final class EnginePackedFloatProviderTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static double evaluate(EngineModelCatalog.Contract contract, double scale, long seed) throws Exception {
        Random rng = new Random(seed);
        byte[] raw = new byte[EngineNeuralFusionReference.MODEL_BYTES];
        ByteBuffer b = ByteBuffer.wrap(raw).putInt(0x4d464731).put((byte)contract.kind.id);
        for (int i = 0; i < EngineNeuralFusionReference.PARAMETERS; i++)
            b.putDouble((2 * rng.nextDouble() - 1) * scale);
        EngineModelCatalog.Approval approval = EngineModelCatalog.research(new EngineModelCatalog.Pin(contract,
                MessageDigest.getInstance("SHA-256").digest(raw), "FP32 parity fixture")).open(contract, raw);
        EngineNeuralFusionReference model = approval.model();
        float[] snapshot = model.researchCoefficients();
        check(snapshot.length == EngineNeuralFusionReference.PARAMETERS);
        ByteBuffer original = ByteBuffer.wrap(raw); original.position(5);
        for (float coefficient : snapshot) check(coefficient == (float)original.getDouble());
        snapshot[0] = Float.NaN;
        check(Float.isFinite(model.researchCoefficients()[0]));
        int rows = EngineInferenceWorker.MAX_ROWS;
        double[][] x = new double[rows][EngineNeuralFusionReference.FEATURES];
        double[] p = new double[rows];
        for (int i = 0; i < rows; i++) {
            for (int k = 0; k < x[i].length; k++) x[i][k] = rng.nextDouble();
            p[i] = Math.max(1e-12, Math.min(1 - 1e-12, rng.nextDouble()));
        }
        p[0] = Double.MIN_VALUE; p[1] = Math.nextDown(1.0); p[2] = .5;
        EngineInferenceWorker.Job job = new EngineInferenceWorker.Job(contract, 1, 1, 100, 200, 100,
                2, 10, 3, 5, x, p);
        EngineInferenceWorker worker = EngineInferenceWorker.forResearch(approval,
                EngineInferenceWorker.packedFloatResearchProvider());
        worker.advance(1, 1);
        check(worker.submit(job, 110) == EngineInferenceGate.Reason.READY);
        check(worker.runNext(() -> 110) == EngineInferenceWorker.Run.COMPLETED);
        EngineInferenceWorker.Result result = worker.take(120);
        check(result != null);
        double[] values = result.values();
        double max = 0, sum = 0;
        for (int i = 0; i < rows; i++) {
            check(Double.isFinite(values[i]) && values[i] >= 0 && values[i] <= 1);
            double error = Math.abs(values[i] - model.predict(x[i], p[i]));
            max = Math.max(max, error); sum += error;
        }
        AtomicInteger calls = new AtomicInteger();
        check(EngineInferenceWorker.packedFloatResearchProvider().predict(model, x, p,
                () -> calls.incrementAndGet() < 5) == null);
        check(calls.get() == 5);
        System.out.printf(java.util.Locale.ROOT, "%s scale=%.1f rows=%d max=%.12g mean=%.12g%n",
                contract, scale, rows, max, sum / rows);
        return max;
    }
    public static void main(String[] args) throws Exception {
        for (EngineModelCatalog.Contract contract : EngineModelCatalog.Contract.values()) {
            check(evaluate(contract, 1, 175531 + contract.ordinal()) < 1e-5);
            // Stress near the allowed coefficient bounds; only a diagnostic numerical bound.
            check(evaluate(contract, 100, 185531 + contract.ordinal()) < 0.01);
        }
        System.out.println("PACKED_FP32: 16384 rows, parameter order, ownership and cancellation checks passed");
    }
}
