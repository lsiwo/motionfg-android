#!/usr/bin/env python3
"""Guards interpolation fallback and exception-safe GL probe query state."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VIDEO = (ROOT / "app/java/dev/lsiwo/motionfg/GlVideo.java").read_text(encoding="utf-8")


def region(start_marker, end_marker):
    start = VIDEO.index(start_marker)
    end = VIDEO.index(end_marker, start)
    return VIDEO[start:end]

output = region("private void outputInternal(", "boolean ensureStage(")
assert "drawWarpSafely(colors[prior], colors[slot], phase, egl.mode, immediate)" in output
assert "drawPresentationImage(colors[slot], w, h);" in output
assert "A failed warp never poisons the session" in output
assert "drawWarpSafely" in VIDEO and "handleWarpFailure(failure)" in VIDEO

fallback = region("void outputSourceOnly(", "void output(")
for bind in ("target(stage[0], w, h);", "bindDefaultFramebuffer(w, h);"):
    assert fallback.index(bind) < fallback.index("drawPresentationImage(colors[slot], w, h);")
assert output.index("!generationWindowOpen(") < output.index("drawExperimentalSafely(")
backend_fallback = output[output.index("if (engineResult == 0"):output.index("if (engineResult == 1)")]
assert "outputSourceOnly(slot, w, h, staged);" in backend_fallback
assert backend_fallback.index("!generationWindowOpen(") < backend_fallback.index("outputSourceOnly(")
legacy_fallback = output[output.index("if (legacyEstimateSubmitted)"):]
assert legacy_fallback.index("!generationWindowOpen(") < legacy_fallback.index("drawWarpSafely(")
assert "outputSourceOnly(slot, w, h, staged);" in legacy_fallback

presentation = region("private void drawPresentationImage(", "private void prepareImage(")
assert "w >= width && h >= height && (w > width || h > height)" in presentation
assert "spatialBudgetAllowed" in presentation
assert presentation.index("if (noGlError())") < presentation.index("spatialPresentation = null")
assert presentation.index("spatialPresentation = null") < presentation.index("prepareImage(tex, egl.mode)")
assert "prepareImage(stage[0], GlContext.RAW)" in region("void copyStage()", "void discardStage()")
assert "drawPresentationImage(result.outputTexture(), w, h)" in VIDEO

query = region("private void drawProbeQuery(", "int pollProbe()")
assert query.index("glBeginQuery(GL_ANY_SAMPLES_PASSED, query)") < query.index("try {")
assert "try {\n            draw();\n        } finally {\n            glEndQuery(GL_ANY_SAMPLES_PASSED);\n        }" in query
submit = region("void submitProbe()", "private void drawProbeQuery(")
assert "glColorMask(false, false, false, false);\n        try {" in submit
assert "glColorMask(true, true, true, true);" in submit
assert submit.index("} finally {") < submit.index("probePending = true;")
assert "drawProbeQuery(queries[0], 1, 0.0079f);" in submit
assert "drawProbeQuery(queries[1], 0, 0.0039f);" in submit

for forbidden in ("drawGsr2", "drawFsr", "drawRcas", "fsrUpscale", "gsr2Upscale"):
    assert forbidden not in VIDEO, f"Retired spatial pass remains: {forbidden}"

print("Render-pass safety guard passed: generated frames use the motion interpolator; failed warp falls back to the real source image; GL query/color-mask state is exception-safe; retired spatial passes remain excluded.")
