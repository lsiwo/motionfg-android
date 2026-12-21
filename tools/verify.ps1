# Native Windows equivalent of verify.sh. Avoids Bash/WSL path translation.
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$ProjectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Push-Location $ProjectRoot
$TempRoot = Join-Path ([System.IO.Path]::GetTempPath()) ('motionfg-verify-' + [guid]::NewGuid().ToString('N'))

function Resolve-CommandPath([string]$Name) {
    $command = Get-Command $Name -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($null -eq $command -or [string]::IsNullOrWhiteSpace($command.Source)) {
        throw "Required command '$Name' was not found in PATH."
    }
    return $command.Source
}

function Invoke-Checked([string]$FilePath, [string[]]$Arguments) {
    Write-Host (('> ' + $FilePath + ' ' + ($Arguments -join ' '))) -ForegroundColor DarkGray
    & $FilePath @Arguments
    $code = $LASTEXITCODE
    if ($code -ne 0) {
        throw "Command failed with exit code ${code}: $FilePath"
    }
}

try {
    # Keep Python I/O UTF-8 even when the host ANSI code page cannot represent the
    # checkout path (for example a Cyrillic Windows user folder).
    $env:PYTHONUTF8 = '1'
    $env:PYTHONIOENCODING = 'utf-8'

    $pythonCommand = Get-Command 'python' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($null -ne $pythonCommand -and -not [string]::IsNullOrWhiteSpace($pythonCommand.Source)) {
        $PythonPath = $pythonCommand.Source
        $PythonPrefix = @()
    } else {
        $PythonPath = Resolve-CommandPath 'py'
        $PythonPrefix = @('-3')
    }

    $JavaPath = Resolve-CommandPath 'java'
    $JavacPath = Resolve-CommandPath 'javac'

    New-Item -ItemType Directory -Path $TempRoot -Force | Out-Null
    $Classes = Join-Path $TempRoot 'classes'
    New-Item -ItemType Directory -Path $Classes -Force | Out-Null

    # Pass project-relative paths to the JDK tools. On Windows the java/javac
    # launcher decodes command-line arguments with the ANSI code page
    # (sun.jnu.encoding), so an absolute checkout path containing non-ASCII
    # characters (for example a Cyrillic user folder) arrives as '?' and javac
    # rejects it with "Invalid filename". Relative paths stay ASCII-safe.
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/verify_source.py'))

    $JavaSources = @(
        'app/java/dev/lsiwo/motionfg/GenerationLimits.java',
        'app/java/dev/lsiwo/motionfg/CaptureProfile.java',
        'app/java/dev/lsiwo/motionfg/GenerationModePolicy.java',
        'app/java/dev/lsiwo/motionfg/DeviceRenderBudget.java',
        'app/java/dev/lsiwo/motionfg/FramePacer.java',
        'app/java/dev/lsiwo/motionfg/CaptureGeometry.java',
        'app/java/dev/lsiwo/motionfg/CaptureSessionState.java',
        'app/java/dev/lsiwo/motionfg/VideoTimeline.java',
        'app/java/dev/lsiwo/motionfg/GpuBudgetController.java',
        'app/java/dev/lsiwo/motionfg/ThermalBudgetController.java',
        'app/java/dev/lsiwo/motionfg/AdaptiveBudgetPolicy.java',
        'app/java/dev/lsiwo/motionfg/EngineWorkPlan.java',
        'app/java/dev/lsiwo/motionfg/ReferenceMotionSolver.java',
        'app/java/dev/lsiwo/motionfg/EnginePyramidPlan.java',
        'app/java/dev/lsiwo/motionfg/EngineFlowPlan.java',
        'app/java/dev/lsiwo/motionfg/EngineConsistencyPlan.java',
        'app/java/dev/lsiwo/motionfg/EngineGpuFrameMemoryPlan.java',
        'app/java/dev/lsiwo/motionfg/EngineQualityPolicy.java',
        'app/java/dev/lsiwo/motionfg/EngineFlowConsistency.java',
        'app/java/dev/lsiwo/motionfg/EngineBidirectionalReconstruction.java',
        'app/java/dev/lsiwo/motionfg/EngineGpuStageCostModel.java',
        'app/java/dev/lsiwo/motionfg/EngineDeadlineScheduler.java',
        'app/java/dev/lsiwo/motionfg/EngineTemporalHistoryPolicy.java',
        'tests/research/EngineSrInputContinuity.java',
        'app/java/dev/lsiwo/motionfg/EngineSpatialSrReference.java',
        'app/java/dev/lsiwo/motionfg/EngineTemporalSrReference.java',
        'app/src/gpuProbe/java/dev/lsiwo/motionfg/EngineProductionSrContractOracle.java',
        'app/src/gpuProbe/java/dev/lsiwo/motionfg/EngineLayeredOcclusionOracle.java',
        'app/src/gpuProbe/java/dev/lsiwo/motionfg/EngineScriptedCutOracle.java',
        'app/java/dev/lsiwo/motionfg/EngineTemporalSrMotionBridge.java',
        'app/java/dev/lsiwo/motionfg/EngineSpatialHistorySlots.java',
        'app/java/dev/lsiwo/motionfg/EngineSrGpuMemoryPlan.java',
        'app/java/dev/lsiwo/motionfg/EngineNeuralFusionReference.java',
        'app/java/dev/lsiwo/motionfg/EngineNeuralFgFrameReference.java',
        'app/java/dev/lsiwo/motionfg/EngineInferenceGate.java',
        'app/java/dev/lsiwo/motionfg/EngineInferenceWorker.java',
        'app/java/dev/lsiwo/motionfg/EngineModelCatalog.java',
        'app/java/dev/lsiwo/motionfg/EngineInferenceBackend.java',
        'app/java/dev/lsiwo/motionfg/EngineModelRuntime.java',
        'app/java/dev/lsiwo/motionfg/EngineResearchBatchBackend.java',
        'app/java/dev/lsiwo/motionfg/EngineJavaCpuReferenceBackend.java',
        'app/java/dev/lsiwo/motionfg/EngineNativeMotionReference.java',
        'app/java/dev/lsiwo/motionfg/EngineRgbReconstructionReference.java',
        'app/java/dev/lsiwo/motionfg/EngineNativeFrameBatch.java',
        'app/java/dev/lsiwo/motionfg/EngineNativeMotionConfidence.java',
        'app/java/dev/lsiwo/motionfg/EngineNativeSceneGuard.java',
        'app/java/dev/lsiwo/motionfg/EngineNativeMfgPolicy.java',
        'app/java/dev/lsiwo/motionfg/EngineCoverageRepairReference.java',
        'app/java/dev/lsiwo/motionfg/RenderPipelineProfiler.java',
        'app/java/dev/lsiwo/motionfg/SwapBackpressurePolicy.java',
        'app/java/dev/lsiwo/motionfg/GlFramebufferState.java',
        'app/java/dev/lsiwo/motionfg/GlTextureState.java',
        'app/java/dev/lsiwo/motionfg/GlProgramState.java',
        'app/java/dev/lsiwo/motionfg/GlUniformState.java',
        'app/java/dev/lsiwo/motionfg/GlTextureSizeState.java',
        'app/java/dev/lsiwo/motionfg/GlTextureMemoryStats.java',
        'tests/CaptureSessionStateSmokeTest.java',
        'tests/VideoTimelineSmokeTest.java',
        'tests/GpuBudgetControllerSmokeTest.java',
        'tests/ThermalBudgetControllerSmokeTest.java',
        'tests/AdaptiveBudgetPolicySmokeTest.java',
        'tests/EngineWorkPlanSmokeTest.java',
        'tests/ReferenceMotionSolverTest.java',
        'tests/EnginePyramidPlanSmokeTest.java',
        'tests/EngineFlowPlanSmokeTest.java',
        'tests/EngineConsistencyPlanSmokeTest.java',
        'tests/EngineGpuFrameMemoryPlanTest.java',
        'tests/EngineQualityPolicySmokeTest.java',
        'tests/EngineFlowConsistencyTest.java',
        'tests/EngineBidirectionalReconstructionTest.java',
        'tests/EngineGpuStageCostModelTest.java',
        'tests/EngineDeadlineSchedulerTest.java',
        'tests/EngineTemporalHistoryPolicyTest.java',
        'tests/EngineSrInputContinuityTest.java',
        'tests/EngineSpatialSrReferenceTest.java',
        'tests/EngineTemporalSrReferenceTest.java',
        'tests/EngineProductionSrContractOracleTest.java',
        'tests/EngineLayeredOcclusionOracleTest.java',
        'tests/EngineScriptedCutOracleTest.java',
        'tests/EngineTemporalSrMotionBridgeTest.java',
        'tests/EngineSpatialHistorySlotsTest.java',
        'tests/EngineSrGpuMemoryPlanTest.java',
        'tests/EngineNeuralFusionReferenceTest.java',
        'tests/EngineInferenceGateTest.java',
        'tests/EngineInferenceWorkerTest.java',
        'tests/EngineModelCatalogTest.java',
        'tests/EngineModelRuntimeTest.java',
        'tests/EngineResearchBatchBackendTest.java',
        'tests/EngineJavaCpuReferenceBackendTest.java',
        'tests/EngineRgbReconstructionReferenceTest.java',
        'tests/EngineRgbPairedVisibilityTest.java',
        'tests/EngineNativeFrameBatchTest.java',
        'tests/EngineNativeMotionConfidenceTest.java',
        'tests/EngineNativeSpatialConfidenceTest.java',
        'tests/EngineNativeSceneGuardTest.java',
        'tests/EngineNativeSceneBatchTest.java',
        'tests/EngineNativeMfgPolicyTest.java',
        'tests/EngineCoverageRepairReferenceTest.java',
        'tests/RenderPipelineProfilerSmokeTest.java',
        'tests/SwapBackpressurePolicySmokeTest.java',
        'tests/GlFramebufferStateSmokeTest.java',
        'tests/GlTextureStateSmokeTest.java',
        'tests/GlProgramStateSmokeTest.java',
        'tests/GlUniformStateSmokeTest.java',
        'tests/GlTextureAllocationLifecycleSmokeTest.java',
        'tests/FramePacerSmokeTest.java',
        'tests/AdaptiveFramePacerSmokeTest.java',
        'tests/AdaptiveFramePacerJitterTest.java',
        'tests/CaptureGeometrySmokeTest.java',
        'tests/GenerationModePolicySmokeTest.java',
        'tests/DeviceRenderBudgetSmokeTest.java',
        'tests/DeviceRenderBudgetMatrixSmokeTest.java',
        'tests/FramePacerMotionDemandSmokeTest.java'
    )
    foreach ($source in $JavaSources) {
        if (-not (Test-Path -LiteralPath $source -PathType Leaf)) {
            throw "Required Java test source is missing: $source"
        }
    }
    Invoke-Checked -FilePath $JavacPath -Arguments (@('-encoding', 'UTF-8', '-d', $Classes) + $JavaSources)

    $JavaTests = @(
        'FramePacerSmokeTest',
        'AdaptiveFramePacerSmokeTest',
        'AdaptiveFramePacerJitterTest',
        'CaptureGeometrySmokeTest',
        'GenerationModePolicySmokeTest',
        'DeviceRenderBudgetSmokeTest',
        'CaptureSessionStateSmokeTest',
        'VideoTimelineSmokeTest',
        'GpuBudgetControllerSmokeTest',
        'ThermalBudgetControllerSmokeTest',
        'AdaptiveBudgetPolicySmokeTest',
        'EngineWorkPlanSmokeTest',
        'ReferenceMotionSolverTest',
        'EnginePyramidPlanSmokeTest',
        'EngineFlowPlanSmokeTest',
        'EngineConsistencyPlanSmokeTest',
        'EngineGpuFrameMemoryPlanTest',
        'EngineQualityPolicySmokeTest',
        'EngineFlowConsistencyTest',
        'EngineBidirectionalReconstructionTest',
        'EngineGpuStageCostModelTest',
        'EngineDeadlineSchedulerTest',
        'EngineInferenceGateTest',
        'EngineInferenceWorkerTest',
        'EngineModelCatalogTest',
        'EngineModelRuntimeTest',
        'EngineResearchBatchBackendTest',
        'EngineJavaCpuReferenceBackendTest',
        'EngineRgbReconstructionReferenceTest',
        'EngineRgbPairedVisibilityTest',
        'EngineNativeFrameBatchTest',
        'EngineNativeMotionConfidenceTest',
        'EngineNativeSpatialConfidenceTest',
        'EngineNativeSceneGuardTest',
        'EngineNativeSceneBatchTest',
        'EngineNativeMfgPolicyTest',
        'EngineTemporalHistoryPolicyTest',
        'EngineSrInputContinuityTest',
        'EngineSpatialSrReferenceTest',
        'EngineTemporalSrReferenceTest',
        'EngineProductionSrContractOracleTest',
        'EngineLayeredOcclusionOracleTest',
        'EngineScriptedCutOracleTest',
        'EngineTemporalSrMotionBridgeTest',
        'EngineSpatialHistorySlotsTest',
        'EngineSrGpuMemoryPlanTest',
        'RenderPipelineProfilerSmokeTest',
        'SwapBackpressurePolicySmokeTest',
        'GlFramebufferStateSmokeTest',
        'GlTextureStateSmokeTest',
        'GlProgramStateSmokeTest',
        'GlUniformStateSmokeTest',
        'GlTextureAllocationLifecycleSmokeTest',
        'FramePacerMotionDemandSmokeTest',
        'DeviceRenderBudgetMatrixSmokeTest'
    )
    foreach ($test in $JavaTests) {
        Invoke-Checked -FilePath $JavaPath -Arguments @('-cp', $Classes, ('dev.lsiwo.motionfg.' + $test))
    }

    $PythonTests = @(
        'MotionFGBenchmarkHarnessSmokeTest.py',
        'PhotometricMetricSmokeTest.py',
        'InterpolationColorSmokeTest.py',
        'FlowRangeSmokeTest.py',
        'ArtifactGuardSmokeTest.py',
        'M5_10HudStructureGuardSmokeTest.py',
        'NativeCaptureDefaultSourceSmokeTest.py',
        'FullDisplayCaptureSourceSmokeTest.py',
        'Android13CapturePromptSourceSmokeTest.py',

        'EdgeAwareFlowSmokeTest.py',
        'SpatialFlowReconstructionSmokeTest.py',
        'M5_12QualityArtifactAndBudgetSmokeTest.py',
        'MotionVectorEncodingFallbackSmokeTest.py',
        'QualityProfileResolutionSmokeTest.py',
        'AdaptiveGridPreallocationSourceSmokeTest.py',
        'ProcessingModeNoReallocationSourceSmokeTest.py',
        'M2_9_SceneMotionGuardsSmokeTest.py',
        'GpuCompletionAdaptiveSourceSmokeTest.py',
        'RenderFenceSchedulingSourceSmokeTest.py',
        'ThermalStatusLifecycleSourceSmokeTest.py',
        'PerformanceHintSessionSourceSmokeTest.py',
        'AdaptiveBudgetIntegrationSourceSmokeTest.py',
        'RenderPipelineProfilerSourceSmokeTest.py',
        'SwapBackpressurePolicySourceSmokeTest.py',
        'VsyncControlSourceSmokeTest.py',
        'AdaptiveVsyncPacingSourceSmokeTest.py',
        'M4_25ProfilerHeartbeatSourceSmokeTest.py',
        'M4_25RuntimeDeltaSmokeTest.py',
        'RenderProfileComparisonToolSmokeTest.py',
        'DeviceProfileCaptureKitSourceSmokeTest.py',
        'AngleBackendToggleSourceSmokeTest.py',
        'CaptureProfileFallbackSourceSmokeTest.py',
        'RenderProfileSetValidationSmokeTest.py',
        'M4_28RuntimeFreezeSmokeTest.py',
        'LearnedMotionModelCardSmokeTest.py',
        'LearnedMotionAuditSmokeTest.py',
        'LearnedMotionAugmentedTrainerSmokeTest.py',
        'LearnedMotionVisibilityTrainerSmokeTest.py',
        'LearnedMotionHybridAuditSmokeTest.py',
        'LearnedMotionImageAuditSmokeTest.py',
        'EnginePyramidShaderSmokeTest.py',
        'EngineGpuPyramidSourceSmokeTest.py',
        'EngineFlowShaderSmokeTest.py',
        'EngineGpuFlowSourceSmokeTest.py',
        'EngineLocalHistoryMaskGpuProbeSourceSmokeTest.py',
        'EngineGpuConsistencySourceSmokeTest.py',
        'EngineReconstructionShaderSmokeTest.py',
        'EngineGpuReconstructionSourceSmokeTest.py',
        'EngineGlesTimerQueryAdapterSourceSmokeTest.py',
        'EngineGpuStageTimingSourceSmokeTest.py',
        'EngineGpuLumaPairSourceSmokeTest.py',
        'EngineGpuFramePipelineSourceSmokeTest.py',
        'EngineGpuResourceLifecycleSourceSmokeTest.py',
        'EngineGpuFramePipelineFactorySourceSmokeTest.py',
        'ExperimentalEngineIntegrationSourceSmokeTest.py',
        'EngineGpuContextLossSourceSmokeTest.py',
        'GlFramebufferStateSourceSmokeTest.py',
        'GlTextureStateSourceSmokeTest.py',
        'GlProgramStateSourceSmokeTest.py',
        'GlUniformStateSourceSmokeTest.py',
        'TextureAllocationLifecycleSourceSmokeTest.py',
        'RenderPassSafetySourceSmokeTest.py',
        'M4_2ShaderSamplingReuseSmokeTest.py',
        'M4_3FlowExactMatchEarlyExitSmokeTest.py',
        'M4_4FlowLowerBoundPruningSmokeTest.py',
        'M4_5FlowCoarseRingDedupSmokeTest.py',
        'M4_6FlowPriorBorderDedupSmokeTest.py',
        'M4_7FlowPriorVectorDedupSmokeTest.py',
        'M4_8FlowPriorRefinementCenterSkipSmokeTest.py',
        'M4_9FlowSubpixelCenterScoreReuseSmokeTest.py',
        'M4_10FlowSubpixelReferenceStatsReuseSmokeTest.py',
        'M4_11FlowSubpixelCenteredReferenceReuseSmokeTest.py',
        'M4_12FlowAdaptiveStructureGatingSmokeTest.py',
        'M4_13FlowFastFiveTapCornerReuseSmokeTest.py',
        'M4_14FlowFastUnusedCornerArithmeticSmokeTest.py',
        'M4_15FlowSharedReferenceDescriptorSmokeTest.py',
        'M4_16FlowSaturatedStructureWeightSmokeTest.py',
        'M4_17FlowBoundedCandidateRawReuseSmokeTest.py',
        'M4_18FlowPostCornerLowerBoundSmokeTest.py',
        'M4_19FlowSubpixelCurvatureGateSmokeTest.py',
        'LiveModeUiGuardSmokeTest.py',
        'GenerationLimitSmokeTest.py',
        'CaptureLatencyPathSourceSmokeTest.py',
        'M5_18DeviceAdaptiveAndLatencySmokeTest.py',
        'OverlayLiveSettingsAndSystemUiSmokeTest.py',
        'ThemeModeSourceSmokeTest.py',
        'InterfaceRedesignSourceSmokeTest.py',
        'InGameOverlayRedesignSourceSmokeTest.py',
        'PublicRepositoryHygieneSmokeTest.py',
        'OverlayLifecycleSourceSmokeTest.py',
        'MotionEngineSurfaceDetachSourceSmokeTest.py',
        'EglContextRecoverySourceSmokeTest.py',
        'CaptureServiceStateMachineSourceSmokeTest.py',
        'ComposeMigrationSourceSmokeTest.py',
        'LauncherGlassSourceSmokeTest.py',
        'DemoActivityLifecycleSourceSmokeTest.py',
        'VideoExportLifecycleSourceSmokeTest.py',
        'VideoExportTimelineSourceSmokeTest.py',
        'BuildParityPermissionSmokeTest.py',
        'BuildParityCompilerTargetSmokeTest.py',
        'AndroidJdkImageSmokeTest.py',
        'AndroidPlatformResolutionSmokeTest.py',
        'BuildParityClassRootSmokeTest.py',
        'EngineGlesOutputCaptureAdapterSourceSmokeTest.py'
    )
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_spatial_sr.py', '--self-test'))
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_temporal_sr.py', '--self-test'))
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_estimated_registration.py', '--self-test'))
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_temporal_aa.py', '--self-test'))
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_rgb_temporal_aa.py', '--self-test'))
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_rgb_temporal_sr.py', '--self-test'))
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_neural_sr.py', '--self-test'))
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_deep_sr.py', '--self-test'))
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_neural_temporal_sr.py', '--self-test'))
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_neural_fg.py', '--self-test'))
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_fg_repair.py', '--self-test'))
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_rgb_coverage.py', '--self-test'))
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_joint_mfg.py', '--self-test'))
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_fg_transfer.py', '--self-test'))
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_neural_export.py', '--classes', $Classes, '--java', $JavaPath, '--self-test'))
    Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @('tools/motionfg_coverage_java.py', '--classes', $Classes, '--java', $JavaPath))
    foreach ($test in $PythonTests) {
        Invoke-Checked -FilePath $PythonPath -Arguments ($PythonPrefix + @(Join-Path 'tests' $test))
    }

    Write-Host 'Motion FG source verification passed (Windows native).' -ForegroundColor Green
}
finally {
    if (Test-Path -LiteralPath $TempRoot) {
        Remove-Item -LiteralPath $TempRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
    Pop-Location
}
