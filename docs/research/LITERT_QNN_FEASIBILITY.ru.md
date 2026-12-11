# LiteRT / XNNPACK / Qualcomm QNN feasibility for MotionFG Gate 3

**Status:** architecture research only; no runtime dependency or vendor SDK downloaded/added.  
**Reviewed:** 2026-12-09.  
**Target:** Poco F4 GT / Snapdragon 8 Gen 1 / SM8450 / Adreno 730.

## Decision summary

1. **CPU fallback candidate:** LiteRT 2.4.1 CompiledModel API with its CPU/XNNPACK path. Do not embed XNNPACK's low-level API directly; upstream describes XNNPACK as a framework primitive and recommends consuming it through a high-level runtime. XNNPACK supports ARM64 Android, Fully Connected and Tanh, which match the MFM1 MLP operations.
2. **Qualcomm hardware candidate:** LiteRT Qualcomm QNN / HTP backend is technically plausible for SM8450. The v2.4.1 Qualcomm SoC table lists SM8450 with Hexagon/HTP architecture V69. The compiler mapping includes FullyConnected → QNN_OP_FULLY_CONNECTED and Tanh → QNN_OP_TANH.
3. **No QNN integration yet:** QAIRT SDK and matching Android runtime/compiler/dispatch libraries are required. The documented SDK is distributed through Qualcomm Software Center; the LiteRT Python SDK wheel repackaging the QAIRT SDK needs about 5.5 GB download/unpacked storage and network access. No SDK was downloaded and no license/terms were accepted. This remains an access/approval blocker.
4. **No physical qualification:** emulator/host tests cannot prove QNN availability, HTP execution, latency, energy or thermal behavior on the actual Poco F4 GT. A physical SM8450 device and compatible firmware/runtime are required.

## Why LiteRT rather than direct XNNPACK

The current LiteRT upstream release at review time is **v2.4.1**, published 2026-11-28. LiteRT is Apache-2.0. Its current project README directs new inference integrations to the **CompiledModel API** and states that the older TensorFlow Lite Interpreter API is in maintenance mode. The upstream XNNPACK README says XNNPACK is not intended as a direct end-user inference API; it is a low-level primitive library for higher-level frameworks. XNNPACK is BSD-licensed and lists ARM64 Android, Fully Connected and Tanh support.

The LiteRT v2.4.1 Maven build script packages these group/artifact families:
- com.google.ai.edge.litert:litert:2.4.1
- com.google.ai.edge.litert:litert-api:2.4.1
- optional GPU packages litert-gpu and litert-gpu-api.

These are candidate coordinates from the upstream packaging script, not dependencies added to MotionFG. Actual app wiring, ABI contents, R8/manifest requirements and exact CPU provider behavior still need a small integration spike and artifact inspection.

## MFM1 graph mapping

The research MFM1 model has 6 scalar features, 12 tanh hidden units and one scalar logit (97 parameters). A candidate LiteRT graph is:

- input tensor: FP32 [batch, 6];
- FullyConnected: 6 → 12 with bias;
- Tanh;
- FullyConnected: 12 → 1 with bias;
- output tensor: FP32 [batch, 1].

The source checkpoint stores big-endian FP64 weights; a LiteRT graph would use FP32 or a separately qualified FP16 variant. Conversion must be followed by numerical parity tests against the Java MFM1 reference over representative batches and extreme/edge inputs. A quantized variant must be treated as a separate model candidate and must pass the same quality gates.

The upstream XNNPACK operator list includes Fully Connected and Tanh. The LiteRT Qualcomm compiler support table maps FullyConnected and Tanh to QNN operations. This is operator-level feasibility only; it does not prove that the complete graph is delegated or faster. Batch size, tensor layout, precision, graph partitioning, buffer conversion and invocation overhead must be measured.

## SM8450 / QNN details

The LiteRT v2.4.1 litert/vendors/qualcomm/supported_soc.csv lists:
- Qualcomm SoC: **SM8450**
- HTP / Hexagon architecture: **V69**.

The Kotlin NPU sample lists SM8450 and Android S+. MotionFG's current build configuration is minSdk 34, compileSdk 37 and NDK 28; the upstream LiteRT v2.4.1 Qualcomm prerequisite document uses Ubuntu 22.04, Clang 17 and NDK r25c as its reference build environment. The project's NDK 28 is newer, but exact compatibility with the pinned QAIRT toolchain has not been built or verified. Do not assume SDK/NDK compatibility without an actual build.

The upstream QAIRT workspace pinned by LiteRT v2.4.1 references **QAIRT 2.52.0.261104**. The Qualcomm runtime path needs mutually compatible LiteRT compiler plugin, dispatch library and QAIRT runtime/HTP libraries (including Android QNN libraries and the matching Hexagon V69 stub/skeleton). Keep all versions aligned; do not mix arbitrary QAIRT versions or copy vendor libraries from unrelated ROMs.

The LiteRT Qualcomm docs describe offline AOT compilation on a Linux host, on-device JIT and on-device AOT with compiler cache. These are separate deployment paths and must be tested separately.

## Blockers and safe next actions

### Blocked pending user access/approval
- Access to Qualcomm Software Center and permission to obtain QAIRT 2.52.0.261104 (or a newer explicitly compatible release).
- Review/approval of the Qualcomm SDK and runtime redistribution/license terms before bundling vendor binaries.
- Access to the physical Poco F4 GT for HTP and thermal/energy testing.

### Safe work that can proceed without those blockers
- Keep the CPU reference and analytic fallback as the correctness baseline.
- After the augmented MFM1 candidate passes exact-head synthetic CI, convert its 6→12→1 graph to LiteRT FP32 and compare against Java reference.
- Add LiteRT CPU/XNNPACK as an isolated research backend, not a production default; benchmark batched candidate scoring against Java CPU.
- Keep GPU/NPU delegates opt-in and fail closed to CPU/analytic fallback.
- Only implement QNN deployment after the SDK/license/access blocker is resolved and physical SM8450 validation is available.

## Primary sources

- LiteRT v2.4.1 release: https://github.com/google-ai-edge/LiteRT/releases/tag/v2.4.1
- LiteRT project README / CompiledModel guidance / Apache-2.0: https://github.com/google-ai-edge/LiteRT
- LiteRT Qualcomm SoC table: https://github.com/google-ai-edge/LiteRT/blob/v2.4.1/litert/vendors/qualcomm/supported_soc.csv
- LiteRT Qualcomm operator mapping: https://github.com/google-ai-edge/LiteRT/blob/v2.4.1/litert/vendors/qualcomm/compiler/Qualcomm_QNN_Compiler.md
- LiteRT Qualcomm QAIRT SDK instructions: https://github.com/google-ai-edge/LiteRT/blob/v2.4.1/litert/vendors/qualcomm/doc/QAIRT_SDK.md
- LiteRT Qualcomm HTP build/run instructions: https://github.com/google-ai-edge/LiteRT/blob/v2.4.1/litert/vendors/qualcomm/doc/HTP_INSTRUCTIONS.md
- XNNPACK README and operator coverage: https://github.com/google/XNNPACK
- XNNPACK BSD license: https://github.com/google/XNNPACK/blob/master/LICENSE
