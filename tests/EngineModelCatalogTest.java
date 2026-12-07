package dev.lsiwo.motionfg;

import java.nio.ByteBuffer;
import java.security.MessageDigest;

final class EngineModelCatalogTest {
    private static void check(boolean b) { if (!b) throw new AssertionError(); }
    private static void reject(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Unapproved model accepted");
    }
    public static void main(String[] args) throws Exception {
        byte[] raw=new byte[EngineNeuralFusionReference.MODEL_BYTES];
        ByteBuffer.wrap(raw).putInt(0x4d464731).put((byte)1);
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(raw);
        EngineModelCatalog.Contract fg=EngineModelCatalog.Contract.FG_GRAY8_SRGB_V1;
        EngineModelCatalog.Contract repair=EngineModelCatalog.Contract.COVERAGE_GRAY8_SRGB_V1;
        EngineModelCatalog.Pin pin=new EngineModelCatalog.Pin(fg,digest,"fixture parity only");
        EngineModelCatalog.Pin[] pins={pin};
        EngineModelCatalog catalog=EngineModelCatalog.research(pins);
        digest[0]^=1; pins[0]=null;
        EngineModelCatalog.Approval approved=catalog.open(fg,raw);
        check(!approved.deployment() && approved.contract==fg && approved.evidence.equals("fixture parity only"));
        check(Math.abs(approved.model().predict(new double[12],.4)-.4)<1e-12);
        reject(()->EngineModelCatalog.production().open(fg,raw));
        reject(()->EngineModelCatalog.production().open(repair,raw));
        reject(()->catalog.open(repair,raw));
        reject(()->catalog.open(null,raw));
        reject(()->catalog.open(fg,new byte[0]));
        byte[] corrupt=raw.clone(); corrupt[10]^=1;
        reject(()->catalog.open(fg,corrupt));
        reject(()->EngineModelCatalog.research(pin,pin));
        reject(()->EngineModelCatalog.research((EngineModelCatalog.Pin)null));
        reject(()->new EngineModelCatalog.Pin(fg,new byte[31],"fixture"));
        reject(()->new EngineModelCatalog.Pin(fg,new byte[32]," "));
        byte[] actual=MessageDigest.getInstance("SHA-256").digest(raw);
        EngineModelCatalog wrong=EngineModelCatalog.research(new EngineModelCatalog.Pin(repair,actual,"wrong kind"));
        reject(()->wrong.open(repair,raw));
        reject(()->EngineInferenceWorker.forProduction(approved));
        reject(()->EngineInferenceWorker.forResearch(null));
        raw[5]^=1;
        check(Math.abs(approved.model().predict(new double[12],.4)-.4)<1e-12);
        System.out.println("MODEL_CATALOG: 16 integrity, contract, provenance and isolation checks passed");
    }
}
