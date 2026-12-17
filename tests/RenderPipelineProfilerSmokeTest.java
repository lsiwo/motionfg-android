package dev.lsiwo.motionfg;

public final class RenderPipelineProfilerSmokeTest {
    public static void main(String[] args) {
        RenderPipelineProfiler profiler = new RenderPipelineProfiler();
        check(profiler.drainSummary() == null, "empty profiler has no report");

        profiler.recordNs(RenderPipelineProfiler.CAPTURE_LATCH, 100_000L);
        profiler.recordNs(RenderPipelineProfiler.CAPTURE_LATCH, 1_000_000L);
        profiler.recordNs(RenderPipelineProfiler.CAPTURE_LATCH, 18_000_000L);
        profiler.recordNs(RenderPipelineProfiler.LUMA_PREFETCH, 350_000L);
        profiler.recordNs(RenderPipelineProfiler.FLOW_ESTIMATE, 4_500_000L);
        profiler.recordNs(RenderPipelineProfiler.FLOW_COARSE_SUBMIT, 1_100_000L);
        profiler.recordNs(RenderPipelineProfiler.SCENE_CUT_SUBMIT, 250_000L);
        profiler.recordNs(RenderPipelineProfiler.FLOW_FINE_SUBMIT, 2_100_000L);
        profiler.recordNs(RenderPipelineProfiler.MOTION_VALIDATE_SUBMIT, 700_000L);
        profiler.recordNs(RenderPipelineProfiler.RENDER_SUBMIT, 2_500_000L);
        profiler.recordNs(RenderPipelineProfiler.WARP_SUBMIT, 1_700_000L);
        profiler.recordNs(RenderPipelineProfiler.VSYNC_DISPATCH, 900_000L);
        profiler.recordNs(RenderPipelineProfiler.VSYNC_PERIOD, 8_333_333L);
        profiler.recordNs(RenderPipelineProfiler.PRESENT_INTERVAL, 16_666_667L);
        profiler.recordMillis(RenderPipelineProfiler.GPU_COMPLETION, 3.5f);
        profiler.recordMillis(RenderPipelineProfiler.GPU_COMPLETION, Float.NaN);
        profiler.recordNs(RenderPipelineProfiler.SWAP_CALL, -1L);
        profiler.recordNs(99, 1_000_000L);
        profiler.recordPressure(2L, 3L);
        profiler.recordPressure(-1L, 0L);
        profiler.recordPendingFences(1);
        profiler.recordPendingFences(2);
        profiler.recordPendingFences(1);

        String report = profiler.drainSummary();
        check(report != null, "report contains recorded samples");
        check(report.contains("latch{n=3"), "per-stage sample count");
        check(report.contains("p95=>16ms"), "histogram p95 bucket");
        check(report.contains("max=18.0ms"), "maximum duration");
        check(report.contains("lumaPrefetch{n=1"), "luma prefetch measured separately");
        check(report.contains("flowEstimate{n=1"), "optical-flow estimation measured separately");
        check(report.contains("flowCoarse{n=1"), "coarse flow submission measured separately");
        check(report.contains("sceneCut{n=1"), "scene cut submission measured separately");
        check(report.contains("flowFine{n=1"), "fine flow submission measured separately");
        check(report.contains("motionValidate{n=1"), "motion validation submission measured separately");
        check(report.contains("render{n=1"), "separate render submission stage");
        check(report.contains("warpSubmit{n=1"), "interpolation draw submission measured separately");
        check(report.contains("vsyncDispatch{n=1"), "VSync callback dispatch lateness measured separately");
        check(report.contains("vsyncPeriod{n=1"), "actual VSync interval measured separately");
        check(report.contains("presentInterval{n=1"), "successful presentation interval measured separately");
        check(report.contains("gpuComplete{n=1"), "GPU completion kept separate");
        check(report.contains("missed=2,replaced=3,fencesMax=2"), "pressure/fence diagnostics");
        check(profiler.drainSummary() == null, "drain resets bounded window");

        profiler.recordNs(RenderPipelineProfiler.SCHEDULER_LATENESS, 500_000L);
        check(profiler.drainSummary().contains("late{n=1"), "scheduler lateness stage");
        for (int i=0;i<95;i++) profiler.recordNs(RenderPipelineProfiler.PRESENT_INTERVAL,8_000_000L);
        for (int i=0;i<4;i++) profiler.recordNs(RenderPipelineProfiler.PRESENT_INTERVAL,64_000_000L);
        profiler.recordNs(RenderPipelineProfiler.PRESENT_INTERVAL,513_000_000L);
        String tail = profiler.drainSummary();
        check(tail.contains("p95=<=8ms"), "legacy percentile stays comparable");
        check(tail.contains("hist=0:0:0:0:0:95:0:0:4:0:0:0:1"), "extended tail histogram");
        check(profiler.drainSummary()==null, "histogram interval reset");
        profiler.recordNs(RenderPipelineProfiler.PRESENT_INTERVAL,16_000_001L);
        tail=profiler.drainSummary();
        check(tail.contains("p95=>16ms") && tail.contains("hist=0:0:0:0:0:0:0:1:0:0:0:0:0"), "extended boundary");
        verifyPendingFenceAge(profiler);
        verifyFramePaths(profiler);
        verifyGpuFramePaths(profiler);
        verifyEngine14Window();
        verifySwapMeter();
        System.out.println("Render pipeline profiler smoke test passed: bounded stage metrics, approximate p95 buckets, pressure counters, and clean interval reset.");
    }

    private static void verifySwapMeter() {
        RenderPipelineProfiler.SwapWindow window = new RenderPipelineProfiler.SwapWindow();
        RenderPipelineProfiler.FallbackCause budget = RenderPipelineProfiler.FallbackCause.fromScheduler(
                EngineDeadlineScheduler.Reason.MANDATORY_WORK_EXCEEDS_BUDGET);
        check(budget == RenderPipelineProfiler.FallbackCause.DEADLINE_OR_BUDGET, "budget fallback is explicit");
        window.record(RenderPipelineProfiler.FRAME_SOURCE, RenderPipelineProfiler.FallbackCause.WARMING_UP, 250_000L);
        window.record(RenderPipelineProfiler.FRAME_EXPERIMENTAL, RenderPipelineProfiler.FallbackCause.NONE, 8_000_000L);
        window.record(RenderPipelineProfiler.FRAME_LEGACY, RenderPipelineProfiler.FallbackCause.NONE, 8_000_000L);
        window.record(RenderPipelineProfiler.FRAME_FALLBACK, budget, 9_000_000L);
        window.record(RenderPipelineProfiler.FRAME_FALLBACK, budget, 9_000_000L);
        window.record(RenderPipelineProfiler.FRAME_FALLBACK, null, 513_000_000L);
        window.record(-1, budget, 1L);
        check(window.hasSwaps(), "valid output is counted");
        RenderPipelineProfiler.SwapSnapshot s = window.drain(500_000_000L);
        check(s.rate() == 12 && s.source == 1 && s.experimental == 1 && s.legacy == 1 && s.fallback == 3,
                "time-normalized counts, history is not counted twice");
        check(s.ageSamples==6 && s.p50AgeNs==8_000_000L && s.p95AgeNs==Long.MAX_VALUE
                && s.p99AgeNs==Long.MAX_VALUE, "quantiles use queued samples, zero and invalid kind excluded");
        check(s.cause == budget, "only dominant fallback cause is exposed");
        check(!window.hasSwaps() && window.drain(0L).cause == RenderPipelineProfiler.FallbackCause.NONE,
                "drain clears causes and counts including invalid interval");
        window.record(RenderPipelineProfiler.FRAME_FALLBACK, null, 513_000_000L);
        check(window.drain(1_000_000_000L).cause == RenderPipelineProfiler.FallbackCause.RECONSTRUCTION_FAILED,
                "unknown engine failure has a safe generic reason");
        window.record(RenderPipelineProfiler.FRAME_SOURCE, null, 0L);
        window.reset();
        check(!window.hasSwaps(), "stop, suspend and EGL recreation can clear the interval");
    }

    private static void verifyPendingFenceAge(RenderPipelineProfiler profiler) {
        long now = 2_000_000_000L;
        check(RenderPipelineProfiler.oldestPendingAgeNs(now,0,0)==0,"no tracked work");
        check(RenderPipelineProfiler.oldestPendingAgeNs(now,now+1,0)==0,"future timestamp ignored");
        check(RenderPipelineProfiler.oldestPendingAgeNs(now,now,0)==0,"same instant ignored");
        check(RenderPipelineProfiler.oldestPendingAgeNs(-1,1,2)==0,"invalid clock ignored");
        check(RenderPipelineProfiler.oldestPendingAgeNs(now,now-8_000_000L,now-32_000_000L)==32_000_000L,
                "oldest of both slots, independent of slot order");
        check(RenderPipelineProfiler.oldestPendingAgeNs(now,now-32_000_000L,now-8_000_000L)==32_000_000L,
                "reversed slot order");
        check(RenderPipelineProfiler.oldestPendingAgeNs(Long.MAX_VALUE,1,0)==Long.MAX_VALUE-1,
                "positive timestamp subtraction remains bounded");
        profiler.recordNs(RenderPipelineProfiler.GPU_PENDING_AGE,0);
        profiler.recordNs(RenderPipelineProfiler.GPU_PENDING_AGE,8_000_000L);
        profiler.recordNs(RenderPipelineProfiler.GPU_PENDING_AGE,513_000_000L);
        String report=profiler.drainSummary();
        check(report.contains("gpuPendingAge{n=2") && report.contains("max=513.0ms")
                && report.contains("hist=0:0:0:0:0:1:0:0:0:0:0:0:1"),
                "pending age includes uncensored long-tail observation");
        check(profiler.drainSummary()==null,"pending-age interval reset");
    }

    private static void verifyFramePaths(RenderPipelineProfiler profiler) {
        profiler.recordFrameSubmission(RenderPipelineProfiler.FRAME_SOURCE);
        profiler.recordFrameSubmission(RenderPipelineProfiler.FRAME_EXPERIMENTAL);
        profiler.recordFrameSubmission(RenderPipelineProfiler.FRAME_LEGACY);
        profiler.recordFrameSubmission(RenderPipelineProfiler.FRAME_FALLBACK);
        profiler.recordFrameSubmission(-1);
        profiler.recordFrameSwap(RenderPipelineProfiler.FRAME_SOURCE);
        profiler.recordFrameSwap(RenderPipelineProfiler.FRAME_FALLBACK);
        profiler.recordStageReplacement();
        profiler.recordStageDiscard();
        profiler.recordSwapFailure();
        check(profiler.drainSummary().contains("framePaths{sub=1:1:1:1,swap=1:0:0:1,stageReplaced=1,stageDiscarded=1,swapFailed=1}"),
                "submission and successful swap are separate; rejected kind ignored");
        check(profiler.drainSummary()==null, "frame counts reset");
        profiler.recordFrameSwap(RenderPipelineProfiler.FRAME_EXPERIMENTAL);
        check(profiler.drainSummary().contains("sub=0:0:0:0,swap=0:1:0:0"),
                "staged submission and swap can span reporting windows");
    }

    private static void verifyGpuFramePaths(RenderPipelineProfiler profiler) {
        profiler.recordFrameGpuCompletion(RenderPipelineProfiler.FRAME_EXPERIMENTAL, true);
        profiler.recordFrameGpuCompletion(RenderPipelineProfiler.FRAME_FALLBACK, true);
        profiler.recordFrameGpuCompletion(RenderPipelineProfiler.FRAME_LEGACY, false);
        profiler.recordFrameGpuCompletion(-1, true);
        check(profiler.drainSummary().contains("frameGpu{signalled=0:1:0:1,uncertain=0:0:1:0}"),
                "trustworthy fences and exceptional completions remain distinct");
        check(profiler.drainSummary()==null, "GPU accounting resets per window");
        profiler.recordFrameGpuCompletion(RenderPipelineProfiler.FRAME_SOURCE, true);
        check(profiler.drainSummary().equals("frameGpu{signalled=1:0:0:0,uncertain=0:0:0:0}"),
                "fence completion may occur in a later reporting window");
    }

    private static void verifyEngine14Window() {
        RenderPipelineProfiler.Engine14Window window = new RenderPipelineProfiler.Engine14Window();
        check(window.drainSummary() == null, "idle engine 1.4 emits no field");
        window.recordWarmup(true);
        window.recordWarmup(false);
        window.recordWarmup(false);
        window.recordFallback(EngineDeadlineScheduler.Reason.MANDATORY_WORK_EXCEEDS_BUDGET);
        window.recordFallback(EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP);
        window.recordFallback(EngineDeadlineScheduler.Reason.COST_MODEL_WARMING_UP);
        window.recordFallback(EngineDeadlineScheduler.Reason.READY);
        window.recordDraw(true);
        window.recordDraw(false);
        window.recordLatePresent();
        String summary = window.drainSummary();
        check(summary.equals("engine14Diag{warmSubmit=1,warmDeferred=2,syntheticDraw=2,reuse=1,"
                + "latePresent=1,COST_MODEL_WARMING_UP=2,MANDATORY_WORK_EXCEEDS_BUDGET=1}"),
                "engine 1.4 reason counters and reuse are separate");
        check(window.drainSummary() == null, "engine 1.4 window resets");
        window.recordFallback(EngineDeadlineScheduler.Reason.SOURCE_TOO_OLD);
        check(window.drainSummary().contains("SOURCE_TOO_OLD=1"), "fallback alone reports");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
