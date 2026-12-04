#!/usr/bin/env python3
"""Guards transactional shared texture binding and sampler-state caching."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VIDEO = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")
PROGRAM = (ROOT / "app/java/dev/lsiwo/motionfg/GlProgram.java").read_text(encoding="utf-8")
STATE = (ROOT / "app/java/dev/lsiwo/motionfg/GlTextureState.java").read_text(encoding="utf-8")
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")

if "private final GlTextureState textureState;" not in VIDEO:
    raise SystemExit("GlVideo must own one shared per-context texture cache")
if "GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS" not in VIDEO or "new GlTextureState(scratch[0])" not in VIDEO:
    raise SystemExit("Texture cache must be sized from the current GL context's supported units")
if VIDEO.count("new GlProgram(") != 1:
    raise SystemExit("All remaining GLES 3.0 programs must use the single shared program factory")
if VIDEO.count("glBindTexture(") != 1 or VIDEO.count("glActiveTexture(") != 1:
    raise SystemExit("GlVideo texture allocation binds must be centralized through the shared cache")

for source, start_token, end_token, ordered in (
    (PROGRAM, "    void bindTexture(int unit, int target, int id)", "\n    void integer(String name, int value)",
     ("textureState.needsActivate(unit)", "glActiveTexture(GL_TEXTURE0 + unit)",
      "textureState.markActivated(unit)", "textureState.needsBind(unit, target, id)",
      "glBindTexture(target, id)", "textureState.markBound(unit, target, id)")),
    (VIDEO, "private void parameters(", "private void deleteTextures(",
     ("textureState.needsActivate(0)", "glActiveTexture(GL_TEXTURE0)",
      "textureState.markActivated(0)", "textureState.needsBind(0, type, id)",
      "glBindTexture(type, id)", "textureState.markBound(0, type, id)")),
):
    start = source.index(start_token)
    end = source.index(end_token, start)
    body = source[start:end]
    positions = [body.index(token) for token in ordered]
    if positions != sorted(positions):
        raise SystemExit(f"Texture state transition must commit after GLES calls: {ordered}")

if PROGRAM.count("glBindTexture(") != 1 or PROGRAM.count("glActiveTexture(") != 1:
    raise SystemExit("GlProgram must not issue uncached texture state calls")
if 'void texture(String name, int unit, int target, int id)' not in PROGRAM or 'texture(location(name), unit, target, id);' not in PROGRAM:
    raise SystemExit("Name-based texture helper must delegate through the resolved-location overload")
if 'void texture(int uniformLocation, int unit, int target, int id)' not in PROGRAM or 'integer(uniformLocation, unit);' not in PROGRAM:
    raise SystemExit("Resolved sampler locations must use the per-program integer uniform cache")
if "uniformState.needsIntWrite(uniformLocation, value)" not in PROGRAM or "glUniform1i(uniformLocation, value)" not in PROGRAM:
    raise SystemExit("Sampler units must use the same per-program integer uniform cache")

allocation = VIDEO[VIDEO.index("private void parameters("):VIDEO.index("private void deleteTextures(")]
if "glTexParameteri(type, GL_TEXTURE_MIN_FILTER, GL_LINEAR)" not in allocation:
    raise SystemExit("New texture objects must retain explicit linear filter initialization")
if "glTexParameteri(type, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)" not in allocation:
    raise SystemExit("New texture objects must retain explicit clamp initialization")

delete_start = VIDEO.index("private void deleteTextures(int[] ids)")
delete_end = VIDEO.index("private static int ceil(", delete_start)
delete = VIDEO[delete_start:delete_end]
if "textureState.invalidateTexture(id)" not in delete:
    raise SystemExit("Deleting a texture must invalidate every cached unit binding")
if delete.index("textureState.invalidateTexture(id)") > delete.index("glDeleteTextures("):
    raise SystemExit("Texture-cache invalidation must precede GL deletion")

for token in ("boolean needsActivate(int unit)", "void markActivated(int unit)",
              "boolean needsBind(int unit, int target, int texture)",
              "void markBound(int unit, int target, int texture)",
              "void invalidateTexture(int texture)", "void invalidateAll()",
              "TARGET_2D", "TARGET_EXTERNAL_OES", "String drainSummary()"):
    if token not in STATE:
        raise SystemExit(f"Texture state helper is missing {token!r}")
if "drainTextureStateSummary()" not in VIDEO or "gpu.drainTextureStateSummary()" not in ENGINE:
    raise SystemExit("Texture-cache suppression counters must be connected to the existing 5-second diagnostic")
if "finally {\n            textureState.invalidateAll();" not in VIDEO:
    raise SystemExit("Texture cache must be invalidated as part of context teardown")

# The main interpolation/presentation path reuses uniform locations across rendered frames.
for token in ('warpBeforeLocation = warp.location("before")',
              'warpMotionAvailableLocation = warp.location("motionAvailable")',
              'presentImageLocation = present.location("image")',
              'presentHdrWindowLocation = present.location("hdrWindow")',
              'warp.texture(warpBeforeLocation, 0, GL_TEXTURE_2D, first)',
              'warp.texture(warpAfterLocation, 1, GL_TEXTURE_2D, second)',
              'warp.scalar(warpPhaseLocation, t)'):
    if token not in VIDEO:
        raise SystemExit(f"Presentation uniform cache missing: {token}")
warp_start = VIDEO.index("private void drawWarp(")
warp_end = VIDEO.index("private void disableMotionForReconstruction(", warp_start)
warp_body = VIDEO[warp_start:warp_end]
if any(f'warp.{method}("' in warp_body for method in ("texture", "integer", "scalar", "vector")):
    raise SystemExit("drawWarp must not perform string-based uniform lookups per frame")
present_start = VIDEO.index("private void prepareImage(")
present_end = VIDEO.index("void target(", present_start)
present_body = VIDEO[present_start:present_end]
if any(f'present.{method}("' in present_body for method in ("texture", "integer", "scalar", "vector")):
    raise SystemExit("prepareImage must not perform string-based uniform lookups per frame")

# SurfaceTexture capture selects pre-resolved uniform locations for both external and YUV variants.
for token in ('externalCaptureLocations = new CaptureLocations(externalProgram)',
              'externalYuvCaptureLocations = yuv == null ? null : new CaptureLocations(yuv)',
              'CaptureLocations locations = useYuv ? externalYuvCaptureLocations : externalCaptureLocations',
              'p.texture(locations.source, 0, GL_TEXTURE_EXTERNAL_OES, externalTexture)',
              'p.matrix4(locations.transform, matrix, 0)',
              'p.integer(locations.limited, signal.limited ? 1 : 0)'):
    if token not in VIDEO:
        raise SystemExit(f"Capture uniform cache missing: {token}")
capture_start = VIDEO.index("int capture(")
capture_end = VIDEO.index("void demo(", capture_start)
capture_body = VIDEO[capture_start:capture_end]
if any(f'p.{method}("' in capture_body for method in ("texture", "integer", "scalar", "vector", "matrix4")):
    raise SystemExit("capture() must not perform string-based uniform lookups per frame")

# The optional per-source-frame signature/probe path uses its own resolved uniform locations.
for token in ('signatureTransformLocation = signature.location("transform")',
              'probeCurrentFrameLocation = probe.location("currentFrame")',
              'probePreviousFrameLocation = probe.location("previousFrame")',
              'probeTestBlackLocation = probe.location("testBlack")',
              'probeLevelLocation = probe.location("level")',
              'signature.matrix4(signatureTransformLocation, matrix, 0)',
              'probe.integer(probeTestBlackLocation, testBlack)',
              'probe.scalar(probeLevelLocation, level)'):
    if token not in VIDEO:
        raise SystemExit(f"Signature/probe uniform cache missing: {token}")
probe_start = VIDEO.index("void submitProbe(")
probe_end = VIDEO.index("int pollProbe()", probe_start)
probe_body = VIDEO[probe_start:probe_end]
for program_name in ("signature", "probe"):
    if any(f'{program_name}.{method}("' in probe_body for method in ("texture", "integer", "scalar", "vector", "matrix4")):
        raise SystemExit(f"{program_name} path must not perform string-based uniform lookups per source frame")

# The lazily-created demo preview resolves its uniforms once, outside repeated preview draws.
for token in ('demoTimeLocation = demoProgram.location("time")',
              'demoHdrLocation = demoProgram.location("hdr")',
              'demoSdrWhiteLocation = demoProgram.location("sdrWhite")',
              'demoProgram.scalar(demoTimeLocation, time)',
              'demoProgram.integer(demoHdrLocation, hdr ? 1 : 0)',
              'demoProgram.scalar(demoSdrWhiteLocation, sdrWhite)'):
    if token not in VIDEO:
        raise SystemExit(f"Demo preview uniform cache missing: {token}")
demo_start = VIDEO.index("void demo(")
demo_end = VIDEO.index("void submitProbe(", demo_start)
demo_body = VIDEO[demo_start:demo_end]
if any(f'demoProgram.{method}("' in demo_body for method in ("texture", "integer", "scalar", "vector", "matrix4")):
    raise SystemExit("demo preview must not perform string-based uniform lookups per draw")

# Motion-analysis shaders also cache locations once per GL program.
for token in ('lumaSourceLocation = luma.location("source")',
              'flowBeforeLocation = flow.location("before")',
              'sceneCoarseMotionLocation = scene.location("coarseMotion")',
              'validateMotionLocation = validateMotion.location("motion")',
              'luma.texture(lumaSourceLocation, 0, GL_TEXTURE_2D, source)',
              'flow.texture(flowBeforeLocation, 0, GL_TEXTURE_2D, a)',
              'scene.texture(sceneBeforeLocation, 0, GL_TEXTURE_2D, coarseLuma[a])',
              'validateMotion.texture(validateMotionLocation, 2, GL_TEXTURE_2D, fineVectors)'):
    if token not in VIDEO:
        raise SystemExit(f"Motion-stage uniform cache missing: {token}")
downsample_start = VIDEO.index("private void downsample(")
downsample_end = VIDEO.index("boolean probeSupported()", downsample_start)
downsample_body = VIDEO[downsample_start:downsample_end]
if any(f'luma.{method}("' in downsample_body for method in ("texture", "integer", "scalar", "vector")):
    raise SystemExit("downsample must not perform string-based uniform lookups")
estimate_start = VIDEO.index("private void estimateLegacy(")
estimate_end = VIDEO.index("long takeEstimateStageNs(", estimate_start)
estimate_body = VIDEO[estimate_start:estimate_end]
for program_name in ("flow", "scene", "validateMotion"):
    if any(f'{program_name}.{method}("' in estimate_body for method in ("texture", "integer", "scalar", "vector")):
        raise SystemExit(f"{program_name} must not perform string-based uniform lookups in estimateLegacy")
bind_flow_start = VIDEO.index("private void bindFlow(")
bind_flow_end = VIDEO.index("private int compactFlowEncoding(", bind_flow_start)
bind_flow_body = VIDEO[bind_flow_start:bind_flow_end]
if any(f'flow.{method}("' in bind_flow_body for method in ("texture", "integer", "scalar", "vector")):
    raise SystemExit("bindFlow must not perform string-based uniform lookups")

print("GL texture state source guard passed: transactional shared unit/target cache, sampler reuse, deletion invalidation and interval diagnostics.")
