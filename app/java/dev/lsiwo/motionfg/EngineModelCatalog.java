package dev.lsiwo.motionfg;

/** Source-owned model pins. Research admission is never deployment approval. */
final class EngineModelCatalog {
    enum Contract {
        FG_GRAY8_SRGB_V1(EngineNeuralFusionReference.Kind.FG_FUSION),
        COVERAGE_GRAY8_SRGB_V1(EngineNeuralFusionReference.Kind.COVERAGE_REPAIR);
        final EngineNeuralFusionReference.Kind kind;
        Contract(EngineNeuralFusionReference.Kind kind) { this.kind=kind; }
    }
    static final class Pin {
        final Contract contract;
        final String evidence;
        private final byte[] digest;
        Pin(Contract contract, byte[] digest, String evidence) {
            if (contract==null || digest==null || digest.length!=32 || evidence==null
                    || evidence.trim().isEmpty() || evidence.length()>256)
                throw new IllegalArgumentException("Invalid model pin");
            this.contract=contract; this.digest=digest.clone(); this.evidence=evidence;
        }
    }
    static final class Approval {
        final Contract contract;
        final String evidence;
        private final EngineNeuralFusionReference model;
        private final boolean deployment;
        private Approval(Pin pin, EngineNeuralFusionReference model, boolean deployment) {
            this.contract=pin.contract; this.evidence=pin.evidence;
            this.model=model; this.deployment=deployment;
        }
        EngineNeuralFusionReference model() { return model; }
        boolean deployment() { return deployment; }
    }
    private final Pin[] pins;
    private final boolean deployment;
    private EngineModelCatalog(boolean deployment, Pin... pins) {
        if (pins==null || pins.length>Contract.values().length)
            throw new IllegalArgumentException("Invalid model catalog");
        this.pins=pins.clone(); this.deployment=deployment;
        for (int i=0;i<this.pins.length;i++) {
            if (this.pins[i]==null) throw new IllegalArgumentException("Missing model pin");
            for (int j=0;j<i;j++) if (this.pins[i].contract==this.pins[j].contract)
                throw new IllegalArgumentException("Duplicate model contract");
        }
    }
    // Only reviewed source changes may add deployment pins. No external catalog parser.
    static EngineModelCatalog production() { return new EngineModelCatalog(true); }
    static EngineModelCatalog research(Pin... pins) { return new EngineModelCatalog(false,pins); }
    Approval open(Contract contract, byte[] payload) {
        if (contract==null) throw new IllegalArgumentException("Missing feature contract");
        for (Pin pin : pins) if (pin.contract==contract) {
            return new Approval(pin,EngineNeuralFusionReference.load(payload,pin.digest,contract.kind),deployment);
        }
        throw new IllegalArgumentException("Model contract not approved in catalog");
    }
}
