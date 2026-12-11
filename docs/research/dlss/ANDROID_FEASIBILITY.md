# Android Feasibility Matrix

Версия 0.1 · 2026-12-06

## MediaProjection path
CONFIRMED: MediaProjection captures user-selected display/app content into a VirtualDisplay/Surface workflow. Android 14+ requires fresh user consent for each capture session; a MediaProjection instance may be used for one createVirtualDisplay call. Configuration changes should use VirtualDisplay.resize and setSurface; onStop callback must release capture resources [S10][S11].

The capture result is a flattened image stream. It does not expose game-engine depth, object/camera motion vectors, jitter, projection matrices, ray samples, material guides or separate UI layers.

## Engine-integration path
Possible only when a game/engine developer intentionally integrates a supported SDK/plugin and exports renderer buffers with documented lifetime/synchronization. This is not a mechanism for injecting into arbitrary games or bypassing sandbox/anti-cheat.

## Backend policy
- GLES 3.0 remains the production baseline/fallback.
- Vulkan or vendor-specific compute/ML paths require a separate backend interface, runtime capability probe, resource interoperability proof, correctness tests and measured benefit.
- QNN is Qualcomm-specific and requires supported Snapdragon hardware plus compatible QNN SDK/runtime; ONNX Runtime docs list chipset/version requirements [S13]. It cannot be the universal backend.
- NNAPI, QNN, GPU delegates and CPU execution are optional paths; never assume one is available on every Android device.
- A device-name check is not a substitute for runtime capability discovery.

## Rootless constraints
No root, Magisk, hidden APIs, privileged permissions, thermal-limit modification or process injection. MotionFG controls only its own app resources and output queue.

## Current feasibility summary
| Capability | MediaProjection | Engine integration |
|---|---|---|
| Final color | Yes, user-consented | Yes |
| True depth / object MVs | No | If renderer exports |
| Jitter / camera matrices | No | If renderer exports |
| HUD/UI separate layers | No, only heuristics | If renderer exports |
| Screen-space FG | Possible, constrained | Possible with richer guides |
| True DLSS SR/RR/DLSS 5 equivalent | No | Not implied; independent implementation/research required |
| Reflex control of game queue | No | Not NVIDIA Reflex; own scheduler only |

## Android 14 lifecycle gate
Test consent per session, service type/permission, callback registration, user-stop, lock-screen termination, orientation/size changes, surface replacement, resource release and restart. Do not call createVirtualDisplay twice on one MediaProjection instance [S11].
