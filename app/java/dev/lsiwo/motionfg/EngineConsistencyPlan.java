package dev.lsiwo.motionfg;

/** Preflight memory plan for two flow pyramids plus two directional RGBA8 consistency maps. */
final class EngineConsistencyPlan {
    static final int MASK_BYTES_PER_CELL = 4;
    static final int DIRECTION_COUNT = 2;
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
        long bytesPerCell = (long) MASK_BYTES_PER_CELL * DIRECTION_COUNT;
        if (flowPlan.totalCells > Long.MAX_VALUE / bytesPerCell) {
            throw new IllegalArgumentException("Directional consistency mask size overflows");
        }
        long maskBytes = flowPlan.totalCells * bytesPerCell;
        if (flowPlan.totalBytes > (Long.MAX_VALUE - maskBytes) / 2L) {
            throw new IllegalArgumentException("Bidirectional consistency memory size overflows");
        }
        long totalBytes = flowPlan.totalBytes * 2L + maskBytes;
        if (totalBytes > maxBytes) {
            throw new IllegalArgumentException("Bidirectional flow and directional masks exceed memory budget");
        }
        return new EngineConsistencyPlan(flowPlan, maskBytes, totalBytes);
    }
}
