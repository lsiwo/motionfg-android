#!/usr/bin/env bash
set -euo pipefail
project=$(cd -- "$(dirname -- "$0")" && pwd)
# Keep Python I/O UTF-8 so reports and captured subprocess output survive hosts
# whose locale cannot represent a non-ASCII checkout path.
export PYTHONUTF8=1
export PYTHONIOENCODING=utf-8
bash -n "$project/build.sh"
python3 "$project/tools/verify_source.py"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/dev/lsiwo/motionfg"
javac -encoding UTF-8 -d "$tmp" \
  "$project/app/java/dev/lsiwo/motionfg/GenerationLimits.java" \
  "$project/app/java/dev/lsiwo/motionfg/FramePacer.java" \
  "$project/app/java/dev/lsiwo/motionfg/CaptureGeometry.java" \
  "$project/app/java/dev/lsiwo/motionfg/CaptureSessionState.java" \
  "$project/app/java/dev/lsiwo/motionfg/VideoTimeline.java" \
  "$project/app/java/dev/lsiwo/motionfg/GpuBudgetController.java" \
  "$project/app/java/dev/lsiwo/motionfg/ThermalBudgetController.java" \
  "$project/app/java/dev/lsiwo/motionfg/AdaptiveBudgetPolicy.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineWorkPlan.java" \
  "$project/app/java/dev/lsiwo/motionfg/ReferenceMotionSolver.java" \
  "$project/app/java/dev/lsiwo/motionfg/EnginePyramidPlan.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineFlowPlan.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineConsistencyPlan.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineGpuFrameMemoryPlan.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineQualityPolicy.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineFlowConsistency.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineBidirectionalReconstruction.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineGpuStageCostModel.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineDeadlineScheduler.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineTemporalHistoryPolicy.java" \
  "$project/tests/research/EngineSrInputContinuity.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineSpatialSrReference.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineTemporalSrReference.java" \
  "$project/app/src/gpuProbe/java/dev/lsiwo/motionfg/EngineProductionSrContractOracle.java" \
  "$project/app/src/gpuProbe/java/dev/lsiwo/motionfg/EngineLayeredOcclusionOracle.java" \
  "$project/app/src/gpuProbe/java/dev/lsiwo/motionfg/EngineScriptedCutOracle.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineTemporalSrMotionBridge.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineSpatialHistorySlots.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineSrGpuMemoryPlan.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineNeuralFusionReference.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineNeuralFgFrameReference.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineInferenceGate.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineInferenceWorker.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineModelCatalog.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineInferenceBackend.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineModelRuntime.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineResearchBatchBackend.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineJavaCpuReferenceBackend.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineNativeMotionReference.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineRgbReconstructionReference.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineNativeFrameBatch.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineNativeMotionConfidence.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineNativeSceneGuard.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineNativeMfgPolicy.java" \
  "$project/app/java/dev/lsiwo/motionfg/EngineCoverageRepairReference.java" \
  "$project/app/java/dev/lsiwo/motionfg/CaptureProfile.java" \
  "$project/app/java/dev/lsiwo/motionfg/GenerationModePolicy.java" \
  "$project/app/java/dev/lsiwo/motionfg/DeviceRenderBudget.java" \
  "$project/app/java/dev/lsiwo/motionfg/RenderPipelineProfiler.java" \
  "$project/app/java/dev/lsiwo/motionfg/SwapBackpressurePolicy.java" \
  "$project/app/java/dev/lsiwo/motionfg/GlFramebufferState.java" \
  "$project/app/java/dev/lsiwo/motionfg/GlTextureState.java" \
  "$project/app/java/dev/lsiwo/motionfg/GlProgramState.java" \
  "$project/app/java/dev/lsiwo/motionfg/GlUniformState.java" \
  "$project/app/java/dev/lsiwo/motionfg/GlTextureSizeState.java" \
  "$project/app/java/dev/lsiwo/motionfg/GlTextureMemoryStats.java" \
  "$project/tests/CaptureSessionStateSmokeTest.java" \
  "$project/tests/VideoTimelineSmokeTest.java" \
  "$project/tests/GpuBudgetControllerSmokeTest.java" \
  "$project/tests/RenderPipelineProfilerSmokeTest.java" \
  "$project/tests/SwapBackpressurePolicySmokeTest.java" \
  "$project/tests/GlFramebufferStateSmokeTest.java" \
  "$project/tests/GlTextureStateSmokeTest.java" \
  "$project/tests/GlProgramStateSmokeTest.java" \
  "$project/tests/GlUniformStateSmokeTest.java" \
  "$project/tests/GlTextureAllocationLifecycleSmokeTest.java" \
  "$project/tests/ThermalBudgetControllerSmokeTest.java" \
  "$project/tests/AdaptiveBudgetPolicySmokeTest.java" \
  "$project/tests/EngineWorkPlanSmokeTest.java" \
  "$project/tests/ReferenceMotionSolverTest.java" \
  "$project/tests/EnginePyramidPlanSmokeTest.java" \
  "$project/tests/EngineFlowPlanSmokeTest.java" \
  "$project/tests/EngineConsistencyPlanSmokeTest.java" \
  "$project/tests/EngineGpuFrameMemoryPlanTest.java" \
  "$project/tests/EngineQualityPolicySmokeTest.java" \
  "$project/tests/EngineFlowConsistencyTest.java" \
  "$project/tests/EngineBidirectionalReconstructionTest.java" \
  "$project/tests/EngineGpuStageCostModelTest.java" \
  "$project/tests/EngineDeadlineSchedulerTest.java" \
  "$project/tests/EngineTemporalHistoryPolicyTest.java" \
  "$project/tests/EngineSrInputContinuityTest.java" \
  "$project/tests/EngineSpatialSrReferenceTest.java" \
  "$project/tests/EngineTemporalSrReferenceTest.java" \
  "$project/tests/EngineProductionSrContractOracleTest.java" \
  "$project/tests/EngineLayeredOcclusionOracleTest.java" \
  "$project/tests/EngineScriptedCutOracleTest.java" \
  "$project/tests/EngineTemporalSrMotionBridgeTest.java" \
  "$project/tests/EngineSpatialHistorySlotsTest.java" \
  "$project/tests/EngineSrGpuMemoryPlanTest.java" \
  "$project/tests/EngineNeuralFusionReferenceTest.java" \
  "$project/tests/EngineInferenceGateTest.java" \
  "$project/tests/EngineInferenceWorkerTest.java" \
  "$project/tests/EngineModelCatalogTest.java" \
  "$project/tests/EngineModelRuntimeTest.java" \
  "$project/tests/EngineResearchBatchBackendTest.java" \
  "$project/tests/EngineJavaCpuReferenceBackendTest.java" \
  "$project/tests/EngineRgbReconstructionReferenceTest.java" \
  "$project/tests/EngineRgbPairedVisibilityTest.java" \
  "$project/tests/EngineNativeFrameBatchTest.java" \
  "$project/tests/EngineNativeMotionConfidenceTest.java" \
  "$project/tests/EngineNativeSpatialConfidenceTest.java" \
  "$project/tests/EngineNativeSceneGuardTest.java" \
  "$project/tests/EngineNativeSceneBatchTest.java" \
  "$project/tests/EngineNativeMfgPolicyTest.java" \
  "$project/tests/EngineCoverageRepairReferenceTest.java" \
  "$project/tests/GenerationModePolicySmokeTest.java" \
  "$project/tests/DeviceRenderBudgetSmokeTest.java" \
  "$project/tests/FramePacerSmokeTest.java" \
  "$project/tests/AdaptiveFramePacerSmokeTest.java" \
  "$project/tests/AdaptiveFramePacerJitterTest.java" \
  "$project/tests/CaptureGeometrySmokeTest.java" \
  "$project/tests/FramePacerMotionDemandSmokeTest.java" \
  "$project/tests/DeviceRenderBudgetMatrixSmokeTest.java"
java -cp "$tmp" dev.lsiwo.motionfg.FramePacerSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.AdaptiveFramePacerSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.AdaptiveFramePacerJitterTest
java -cp "$tmp" dev.lsiwo.motionfg.CaptureGeometrySmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.FramePacerMotionDemandSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.DeviceRenderBudgetMatrixSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.CaptureSessionStateSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.VideoTimelineSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.GpuBudgetControllerSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.ThermalBudgetControllerSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.AdaptiveBudgetPolicySmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineWorkPlanSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.ReferenceMotionSolverTest
java -cp "$tmp" dev.lsiwo.motionfg.EnginePyramidPlanSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineFlowPlanSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineConsistencyPlanSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineGpuFrameMemoryPlanTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineQualityPolicySmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineFlowConsistencyTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineBidirectionalReconstructionTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineGpuStageCostModelTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineDeadlineSchedulerTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineInferenceGateTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineInferenceWorkerTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineModelCatalogTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineModelRuntimeTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineResearchBatchBackendTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineJavaCpuReferenceBackendTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineRgbReconstructionReferenceTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineRgbPairedVisibilityTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineNativeFrameBatchTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineNativeMotionConfidenceTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineNativeSpatialConfidenceTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineNativeSceneGuardTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineNativeSceneBatchTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineNativeMfgPolicyTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineTemporalHistoryPolicyTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineSrInputContinuityTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineSpatialSrReferenceTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineTemporalSrReferenceTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineProductionSrContractOracleTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineLayeredOcclusionOracleTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineScriptedCutOracleTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineTemporalSrMotionBridgeTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineSpatialHistorySlotsTest
java -cp "$tmp" dev.lsiwo.motionfg.EngineSrGpuMemoryPlanTest
java -cp "$tmp" dev.lsiwo.motionfg.GenerationModePolicySmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.DeviceRenderBudgetSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.RenderPipelineProfilerSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.SwapBackpressurePolicySmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.GlFramebufferStateSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.GlTextureStateSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.GlProgramStateSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.GlUniformStateSmokeTest
java -cp "$tmp" dev.lsiwo.motionfg.GlTextureAllocationLifecycleSmokeTest
python3 "$project/tests/PhotometricMetricSmokeTest.py"
python3 "$project/tests/MotionFGBenchmarkHarnessSmokeTest.py"
python3 "$project/tests/InterpolationColorSmokeTest.py"
python3 "$project/tests/FlowRangeSmokeTest.py"
python3 "$project/tests/ArtifactGuardSmokeTest.py"
python3 "$project/tests/M5_10HudStructureGuardSmokeTest.py"
python3 "$project/tests/NativeCaptureDefaultSourceSmokeTest.py"
python3 "$project/tests/FullDisplayCaptureSourceSmokeTest.py"
python3 "$project/tests/Android13CapturePromptSourceSmokeTest.py"
python3 "$project/tests/EdgeAwareFlowSmokeTest.py"
python3 "$project/tests/SpatialFlowReconstructionSmokeTest.py"
python3 "$project/tests/M5_12QualityArtifactAndBudgetSmokeTest.py"
python3 "$project/tests/MotionVectorEncodingFallbackSmokeTest.py"
python3 "$project/tests/QualityProfileResolutionSmokeTest.py"
python3 "$project/tests/AdaptiveGridPreallocationSourceSmokeTest.py"
python3 "$project/tests/ProcessingModeNoReallocationSourceSmokeTest.py"
python3 "$project/tests/M2_9_SceneMotionGuardsSmokeTest.py"
python3 "$project/tests/GpuCompletionAdaptiveSourceSmokeTest.py"
python3 "$project/tests/RenderFenceSchedulingSourceSmokeTest.py"
python3 "$project/tests/ThermalStatusLifecycleSourceSmokeTest.py"
python3 "$project/tests/PerformanceHintSessionSourceSmokeTest.py"
python3 "$project/tests/AdaptiveBudgetIntegrationSourceSmokeTest.py"
python3 "$project/tests/RenderPipelineProfilerSourceSmokeTest.py"
python3 "$project/tests/SwapBackpressurePolicySourceSmokeTest.py"
python3 "$project/tests/VsyncControlSourceSmokeTest.py"
python3 "$project/tests/AdaptiveVsyncPacingSourceSmokeTest.py"
python3 "$project/tests/M4_25ProfilerHeartbeatSourceSmokeTest.py"
python3 "$project/tests/M4_25RuntimeDeltaSmokeTest.py"
python3 "$project/tests/RenderProfileComparisonToolSmokeTest.py"
python3 "$project/tests/DeviceProfileCaptureKitSourceSmokeTest.py"
python3 "$project/tests/AngleBackendToggleSourceSmokeTest.py"
python3 "$project/tests/CaptureProfileFallbackSourceSmokeTest.py"
python3 "$project/tests/RenderProfileSetValidationSmokeTest.py"
python3 "$project/tests/M4_28RuntimeFreezeSmokeTest.py"
python3 "$project/tests/LearnedMotionModelCardSmokeTest.py"
python3 "$project/tests/LearnedMotionAuditSmokeTest.py"
python3 "$project/tests/LearnedMotionAugmentedTrainerSmokeTest.py"
python3 "$project/tests/LearnedMotionVisibilityTrainerSmokeTest.py"
python3 "$project/tests/LearnedMotionHybridAuditSmokeTest.py"
python3 "$project/tests/LearnedMotionImageAuditSmokeTest.py"
python3 "$project/tests/EnginePyramidShaderSmokeTest.py"
python3 "$project/tests/EngineGpuPyramidSourceSmokeTest.py"
python3 "$project/tests/EngineFlowShaderSmokeTest.py"
python3 "$project/tests/EngineGpuFlowSourceSmokeTest.py"
python3 "$project/tests/EngineLocalHistoryMaskGpuProbeSourceSmokeTest.py"
python3 "$project/tests/EngineGpuConsistencySourceSmokeTest.py"
python3 "$project/tests/EngineReconstructionShaderSmokeTest.py"
python3 "$project/tests/EngineGpuReconstructionSourceSmokeTest.py"
python3 "$project/tests/EngineGlesTimerQueryAdapterSourceSmokeTest.py"
python3 "$project/tests/EngineGpuStageTimingSourceSmokeTest.py"
python3 "$project/tests/EngineGpuLumaPairSourceSmokeTest.py"
python3 "$project/tests/EngineGpuFramePipelineSourceSmokeTest.py"
python3 "$project/tests/EngineGpuResourceLifecycleSourceSmokeTest.py"
python3 "$project/tests/EngineGpuFramePipelineFactorySourceSmokeTest.py"
python3 "$project/tests/ExperimentalEngineIntegrationSourceSmokeTest.py"
python3 "$project/tests/EngineGpuContextLossSourceSmokeTest.py"
python3 "$project/tests/GlFramebufferStateSourceSmokeTest.py"
python3 "$project/tests/GlTextureStateSourceSmokeTest.py"
python3 "$project/tests/GlProgramStateSourceSmokeTest.py"
python3 "$project/tests/GlUniformStateSourceSmokeTest.py"
python3 "$project/tests/TextureAllocationLifecycleSourceSmokeTest.py"
python3 "$project/tests/RenderPassSafetySourceSmokeTest.py"
python3 "$project/tests/M4_2ShaderSamplingReuseSmokeTest.py"
python3 "$project/tests/M4_3FlowExactMatchEarlyExitSmokeTest.py"
python3 "$project/tests/M4_4FlowLowerBoundPruningSmokeTest.py"
python3 "$project/tests/M4_5FlowCoarseRingDedupSmokeTest.py"
python3 "$project/tests/M4_6FlowPriorBorderDedupSmokeTest.py"
python3 "$project/tests/M4_7FlowPriorVectorDedupSmokeTest.py"
python3 "$project/tests/M4_8FlowPriorRefinementCenterSkipSmokeTest.py"
python3 "$project/tests/M4_9FlowSubpixelCenterScoreReuseSmokeTest.py"
python3 "$project/tests/M4_10FlowSubpixelReferenceStatsReuseSmokeTest.py"
python3 "$project/tests/M4_11FlowSubpixelCenteredReferenceReuseSmokeTest.py"
python3 "$project/tests/M4_12FlowAdaptiveStructureGatingSmokeTest.py"
python3 "$project/tests/M4_13FlowFastFiveTapCornerReuseSmokeTest.py"
python3 "$project/tests/M4_14FlowFastUnusedCornerArithmeticSmokeTest.py"
python3 "$project/tests/M4_15FlowSharedReferenceDescriptorSmokeTest.py"
python3 "$project/tests/M4_16FlowSaturatedStructureWeightSmokeTest.py"
python3 "$project/tests/M4_17FlowBoundedCandidateRawReuseSmokeTest.py"
python3 "$project/tests/M4_18FlowPostCornerLowerBoundSmokeTest.py"
python3 "$project/tests/M4_19FlowSubpixelCurvatureGateSmokeTest.py"
python3 "$project/tests/LiveModeUiGuardSmokeTest.py"
python3 "$project/tests/GenerationLimitSmokeTest.py"
python3 "$project/tests/CaptureLatencyPathSourceSmokeTest.py"
python3 "$project/tests/M5_18DeviceAdaptiveAndLatencySmokeTest.py"
python3 "$project/tests/OverlayLiveSettingsAndSystemUiSmokeTest.py"
python3 "$project/tests/ThemeModeSourceSmokeTest.py"
python3 "$project/tests/InterfaceRedesignSourceSmokeTest.py"
python3 "$project/tests/InGameOverlayRedesignSourceSmokeTest.py"
python3 "$project/tests/PublicRepositoryHygieneSmokeTest.py"
python3 "$project/tests/OverlayLifecycleSourceSmokeTest.py"
python3 "$project/tests/MotionEngineSurfaceDetachSourceSmokeTest.py"
python3 "$project/tests/EglContextRecoverySourceSmokeTest.py"
python3 "$project/tests/CaptureServiceStateMachineSourceSmokeTest.py"
python3 "$project/tests/ComposeMigrationSourceSmokeTest.py"
python3 "$project/tests/LauncherGlassSourceSmokeTest.py"
python3 "$project/tests/DemoActivityLifecycleSourceSmokeTest.py"
python3 "$project/tests/VideoExportLifecycleSourceSmokeTest.py"
python3 "$project/tests/VideoExportTimelineSourceSmokeTest.py"
python3 "$project/tests/BuildParityPermissionSmokeTest.py"
python3 "$project/tests/BuildParityCompilerTargetSmokeTest.py"
python3 "$project/tests/AndroidJdkImageSmokeTest.py"
python3 "$project/tests/AndroidPlatformResolutionSmokeTest.py"
python3 "$project/tests/BuildParityClassRootSmokeTest.py"
python3 "$project/tests/EngineGlesOutputCaptureAdapterSourceSmokeTest.py"
python3 "$project/tools/motionfg_spatial_sr.py" --self-test
python3 "$project/tools/motionfg_temporal_sr.py" --self-test
python3 "$project/tools/motionfg_estimated_registration.py" --self-test
python3 "$project/tools/motionfg_temporal_aa.py" --self-test
python3 "$project/tools/motionfg_rgb_temporal_aa.py" --self-test
python3 "$project/tools/motionfg_rgb_temporal_sr.py" --self-test
python3 "$project/tools/motionfg_neural_sr.py" --self-test
python3 "$project/tools/motionfg_deep_sr.py" --self-test
python3 "$project/tools/motionfg_neural_temporal_sr.py" --self-test
python3 "$project/tools/motionfg_neural_fg.py" --self-test
python3 "$project/tools/motionfg_fg_repair.py" --self-test
python3 "$project/tools/motionfg_rgb_coverage.py" --self-test
python3 "$project/tools/motionfg_joint_mfg.py" --self-test
python3 "$project/tools/motionfg_fg_transfer.py" --self-test
python3 "$project/tools/motionfg_neural_export.py" --classes "$tmp" --self-test
python3 "$project/tools/motionfg_coverage_java.py" --classes "$tmp"
