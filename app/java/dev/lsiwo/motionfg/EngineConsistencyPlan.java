package dev.lsiwo.motionfg;

/** Preflight memory plan for two flow pyramids plus one RGBA8 consistency map. */
final class EngineConsistencyPlan {
    static final int MASK_BYTES_PER_CELL = 4;
    final EngineFlowPlan flowPlan;
    final long maskBytes;
    final long totalBytes;

    private EngineConsistencyPlan(EngineFlowPlan flowPlan, long maskBytes, long totalBytes) {
        this.flowPlan = flowPlan;
        this.maskBytes = maskBytes;
        this.totalBytes = totalBytes;
    }

    static EngineConsistencyPlan create(EngineFlowPlan flowPlan, long maxBytes) {
        if (flowPlan == null) throw new IllegalArgumentException("Flow plan is required");
        if (maxBytes <= 0L) throw new IllegalArgumentException("Memory budget must be positive");
        if (flowPlan.totalCells <= 0L || flowPlan.totalBytes <= 0L) {
            throw new IllegalArgumentException("Flow plan must contain allocated cells");
        }
        if (flowPlan.totalCells > Long.MAX_VALUE / MASK_BYTES_PER_CELL) {
            throw new IllegalArgumentException("Consistency mask size overflows");
        }
        long maskBytes = flowPlan.totalCells * MASK_BYTES_PER_CELL;
        long remaining = Long.MAX_VALUE - maskBytes;
        if (flowPlan.totalBytes > remaining / 2L) {
            throw new IllegalArgumentException("Bidirectional consistency memory size overflows");
        }
        long totalBytes = flowPlan.totalBytes * 2L + maskBytes;
        if (totalBytes > maxBytes) {
            throw new IllegalArgumentException("Bidirectional flow and consistency mask exceed memory budget");
        }
        return new EngineConsistencyPlan(flowPlan, maskBytes, totalBytes);
    }
}
