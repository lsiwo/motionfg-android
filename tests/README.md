# Tests / Проверки

Host Java/Python tests are outside the production APK. Run `./verify.sh` (Linux/macOS) or `tools/verify.ps1` (Windows). Gradle: `:app:verifySource :app:test :app:lintDebug :app:verifyBuildParity`.

| Area | Representative tests |
| --- | --- |
| Motion and reconstruction | [ReferenceMotionSolverTest.java](ReferenceMotionSolverTest.java), [EngineFlowShaderSmokeTest.py](EngineFlowShaderSmokeTest.py), [EngineReconstructionShaderSmokeTest.py](EngineReconstructionShaderSmokeTest.py) |
| Engine policy/resources | [EngineQualityPolicySmokeTest.java](EngineQualityPolicySmokeTest.java), [EngineGpuFrameMemoryPlanTest.java](EngineGpuFrameMemoryPlanTest.java), [EngineGpuFramePipelineSourceSmokeTest.py](EngineGpuFramePipelineSourceSmokeTest.py) |
| Scheduling/budget | [EngineDeadlineSchedulerTest.java](EngineDeadlineSchedulerTest.java), [AdaptiveFramePacerJitterTest.java](AdaptiveFramePacerJitterTest.java), [DeviceRenderBudgetMatrixSmokeTest.java](DeviceRenderBudgetMatrixSmokeTest.java) |
| Capture/lifecycle | [CaptureSessionStateSmokeTest.java](CaptureSessionStateSmokeTest.java), [CaptureServiceStateMachineSourceSmokeTest.py](CaptureServiceStateMachineSourceSmokeTest.py), [EglContextRecoverySourceSmokeTest.py](EglContextRecoverySourceSmokeTest.py) |
| UI/export | [InterfaceRedesignSourceSmokeTest.py](InterfaceRedesignSourceSmokeTest.py), [VideoExportLifecycleSourceSmokeTest.py](VideoExportLifecycleSourceSmokeTest.py), [VideoTimelineSmokeTest.java](VideoTimelineSmokeTest.java) |
| Build/hygiene | [PublicRepositoryHygieneSmokeTest.py](PublicRepositoryHygieneSmokeTest.py), [BuildParityPermissionSmokeTest.py](BuildParityPermissionSmokeTest.py), [M4_28RuntimeFreezeSmokeTest.py](M4_28RuntimeFreezeSmokeTest.py) |

This is a navigation index, not an execution manifest. [verify.sh](../verify.sh) and [verify.ps1](../tools/verify.ps1) define the registered suite. Historical-named tests remain active guards where registered; identical scripts must not be deleted solely by checksum. [fixtures/](fixtures/) contains intentional inputs including small profile logs. [Device validation](../docs/DEVICE-VALIDATION-RU.md) remains separate.

Back: [documentation](../docs/README.md).
