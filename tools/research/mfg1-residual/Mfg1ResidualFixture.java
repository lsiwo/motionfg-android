package dev.lsiwo.motionfg;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.MessageDigest;

/** Offline fixture runner; uses the existing pinned model loader and provider. */
final class Mfg1ResidualFixture {
    public static void main(String[] args) throws Exception {
        try (DataInputStream in = new DataInputStream(new FileInputStream(args[0]));
             DataOutputStream out = new DataOutputStream(new FileOutputStream(args[1]))) {
            int kind = in.readUnsignedByte();
            EngineModelCatalog.Contract contract = EngineModelCatalog.Contract.values()[kind - 1];
            int rows = in.readInt();
            if (rows <= 0 || rows > EngineInferenceWorker.MAX_ROWS) throw new IllegalArgumentException("rows");
            byte[] raw = new byte[EngineNeuralFusionReference.MODEL_BYTES];
            in.readFully(raw);
            EngineModelCatalog.Approval approval = EngineModelCatalog.research(new EngineModelCatalog.Pin(
                    contract, MessageDigest.getInstance("SHA-256").digest(raw), "synthetic parity fixture")).open(contract, raw);
            double[][] x = new double[rows][12];
            double[] p = new double[rows];
            for (int i = 0; i < rows; ++i) {
                for (int k = 0; k < 12; ++k) x[i][k] = in.readDouble();
                p[i] = in.readDouble();
            }
            if (in.read() != -1) throw new IllegalArgumentException("trailing fixture");
            double[] packed = EngineInferenceWorker.packedFloatResearchProvider().predict(approval.model(), x, p, () -> true);
            for (int i = 0; i < rows; ++i) {
                out.writeDouble(packed[i]);
                out.writeDouble(approval.model().predict(x[i], p[i]));
            }
        }
    }
}
