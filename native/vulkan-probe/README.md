# MotionFG Vulkan AHardwareBuffer import POC

Research only, isolated from the APK, renderer and release workflows. This first slice attempts a real dedicated import and bind of a 64×64 sampled RGBA8 Android hardware buffer to a Vulkan 1.1 image. It checks the device extension, compute queue, external-image import compatibility, actual AHB format and memory allowlist. Unsupported capabilities exit 77; failures exit 1; a successful import/bind exits 0. All allocated objects are released; no queue submission or device wait is performed.

This is not a MediaProjection capture adapter, image sampling/verification, explicit fence synchronization, Vulkan frame generation, or evidence of device compatibility/performance. The probe requires an Android NDK and Android device for compilation and execution; no production backend is selected by it. Future slices must separately implement capture, ownership/layout transitions, synchronization and verified pixel output before admission.

## Local host check (only memory selection)
```sh
cc -std=c11 -Wall -Wextra -Werror -pedantic -fsanitize=undefined memory_type_test.c -o memory_type_test
./memory_type_test
```

## Android build recipe (not yet executed)
From this directory, with an installed Android NDK and its Linux x86_64 host toolchain, for arm64 Android API 34:
```sh
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android34-clang" \
  -std=c11 -Wall -Wextra -Werror ahb_import.c -landroid -lvulkan -o motionfg-ahb-probe
```
No downloaded dependency or automatic device deployment. Run on an authorized device only. Treat exit 0 as import-only evidence; validate the actual device/driver and execution log separately.

## Acquire-fence status helper (independent second slice)

`acquire_fence.h` queries a borrowed Linux sync_file FD once via SYNC_IOC_FILE_INFO, without a fence-completion wait or ownership transfer. -1 denotes no acquire fence; any other invalid FD, failed query, zero fence count or unexpected/error status fails closed. Pending frames must be deferred/dropped by the eventual capture owner; ready alone is not a Vulkan ownership/layout transition or authorization to reuse a buffer. The caller must keep the borrowed FD and associated image alive throughout the query and manage release fences separately. The helper is not yet wired into the importer or Android capture. A syscall has no demonstrated real-time latency bound.

Linux host regression:
```sh
cc -std=c11 -Wall -Wextra -Werror -pedantic -fsanitize=undefined acquire_fence_test.c -o acquire_fence_test
./acquire_fence_test
```
Mocked kernel status exercises ready/pending/error and malformed results; real pipe and closed FD exercise actual rejected ioctl calls and preservation of borrowed descriptors. No valid Android sync_file, Vulkan semaphore import, queue submission, or actual GPU ownership transition tested.
