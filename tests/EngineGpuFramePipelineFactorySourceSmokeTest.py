#!/usr/bin/env python3
"""Source guards for all-or-nothing construction of the experimental GPU pipeline."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
FACTORY = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuFramePipelineFactory.java").read_text(
    encoding="utf-8"
)
PIPELINE = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuFramePipeline.java").read_text(
    encoding="utf-8"
)
MEMORY = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGpuFrameMemoryPlan.java").read_text(
    encoding="utf-8"
)

for token in (
    "static EngineGpuFramePipeline create(GlContext context, EngineGpuFrameMemoryPlan memoryPlan,",
    "if (context == null) throw new IllegalArgumentException(\"Owning EGL context is required\")",
    "GlContext.ensureCurrent(context, \"GPU frame-pipeline factory\")",
    "context.isContextLost() || causedByContextLoss(failure)",
    "context.markContextLostFromGl()",
    "private static boolean causedByContextLoss(Throwable failure)",
    "abandon(reconstruction)",
    "abandon(consistency)",
    "bidirectionalFlow.abandonContext()",
    "timerQueries.abandonContext()",
    "EngineGpuFrameMemoryPlan memoryPlan",
    "lumaPair.configure(memoryPlan)",
    "pyramidA.configure(memoryPlan.pyramidPlan)",
    "pyramidB.configure(memoryPlan.pyramidPlan)",
    "forwardFlow.configure(memoryPlan.flowPlan)",
    "backwardFlow.configure(memoryPlan.flowPlan)",
    "consistency.configure(memoryPlan.consistencyPlan)",
    "reconstruction.configure(width, height, memoryPlan.flowPlan.tileSize)",
    "timerQueries.configure(width, height, formatKey, contextGeneration)",
    "new EngineGpuBidirectionalFlow(",
    "return new EngineGpuFramePipeline(context, memoryPlan,",
    "catch (RuntimeException | Error failure)",
    "closeOnFailure(bidirectionalFlow, failure)",
    "closeOnFailure(reconstruction, failure)",
    "closeOnFailure(consistency, failure)",
    "closeOnFailure(backwardFlow, failure)",
    "closeOnFailure(forwardFlow, failure)",
    "closeOnFailure(pyramidB, failure)",
    "closeOnFailure(pyramidA, failure)",
    "closeOnFailure(lumaPair, failure)",
    "closeOnFailure(timerQueries, failure)",
    "failure.addSuppressed(cleanupFailure)",
):
    if token not in FACTORY:
        raise SystemExit(f"GPU pipeline factory guard failed: missing {token!r}")

create_start = FACTORY.index("static EngineGpuFramePipeline create(")
catch_start = FACTORY.index("} catch (RuntimeException | Error failure)", create_start)
create_body = FACTORY[create_start:catch_start]
required_order = (
    "GlContext.ensureCurrent(context, \"GPU frame-pipeline factory\")",
    "lumaPair.configure(memoryPlan)",
    "pyramidA.configure(memoryPlan.pyramidPlan)",
    "pyramidB.configure(memoryPlan.pyramidPlan)",
    "forwardFlow.configure(memoryPlan.flowPlan)",
    "backwardFlow.configure(memoryPlan.flowPlan)",
    "consistency.configure(memoryPlan.consistencyPlan)",
    "reconstruction.configure(width, height, memoryPlan.flowPlan.tileSize)",
    "timerQueries.configure(width, height, formatKey, contextGeneration)",
    "new EngineGpuBidirectionalFlow(",
    "return new EngineGpuFramePipeline(context, memoryPlan,",
)
positions = [create_body.index(token) for token in required_order]
if positions != sorted(positions):
    raise SystemExit("GPU owners must be configured from one memory plan before the frame pipeline is returned")

catch_end = FACTORY.index("\n        }\n    }", catch_start)
catch_body = FACTORY[catch_start:catch_end]
if catch_body.index("closeOnFailure(reconstruction, failure)") > catch_body.index("closeOnFailure(consistency, failure)"):
    raise SystemExit("Reconstruction output must be released before consistency masks")
if catch_body.index("closeOnFailure(bidirectionalFlow, failure)") > catch_body.index("closeOnFailure(timerQueries, failure)"):
    raise SystemExit("Timer-query resources must be released after all rendering resources")

# Locate the outer context-loss branch's else, not the nested bidirectional-flow else.
catch_open = catch_body.index("{")
brace_depth = 0
context_loss_end = -1
for offset in range(catch_open, len(catch_body)):
    character = catch_body[offset]
    if character == "{":
        brace_depth += 1
    elif character == "}":
        brace_depth -= 1
        if brace_depth == 1 and catch_body.startswith(" else {", offset + 1):
            context_loss_end = offset
            break
if context_loss_end < 0:
    raise SystemExit("Could not locate the outer context-loss rollback else branch")
context_loss_body = catch_body[:context_loss_end]
normal_rollback_body = catch_body[context_loss_end:]
if not (
    "abandon(reconstruction)" in context_loss_body
    and "abandon(consistency)" in context_loss_body
    and "bidirectionalFlow.abandonContext()" in context_loss_body
    and "timerQueries.abandonContext()" in context_loss_body
):
    raise SystemExit("Context-loss rollback must abandon every GL owner without deletion calls")
if not (
    normal_rollback_body.index("closeOnFailure(reconstruction, failure)")
    < normal_rollback_body.index("closeOnFailure(consistency, failure)")
    < normal_rollback_body.index("if (bidirectionalFlow != null)")
    < normal_rollback_body.index("closeOnFailure(bidirectionalFlow, failure)")
    < normal_rollback_body.index("closeOnFailure(timerQueries, failure)")
):
    raise SystemExit("Normal rollback must close resources in reverse dependency order")

if "context.isContextLost() || causedByContextLoss(failure)" not in FACTORY:
    raise SystemExit("Factory rollback must recognize both EGL and typed GL context-loss failures")
if "timerQueries.abandonContext()" not in FACTORY:
    raise SystemExit("Factory must abandon timer-query names after EGL context loss")
if "memoryPlan.totalBytes > memoryPlan.budgetBytes" not in FACTORY:
    raise SystemExit("Factory must reject an over-budget memory plan before creating any GL resources")
if "implements AutoCloseable" not in PIPELINE or "void abandonContext()" not in PIPELINE:
    raise SystemExit("Factory product must expose normal and context-loss teardown")
if "sourceLumaBytes" not in MEMORY or "reconstructionBytes" not in MEMORY:
    raise SystemExit("Factory must rely on the complete pre-allocation memory plan")

print("GPU pipeline factory source checks passed: shared memory plan, ordered configuration, rollback cleanup and fail-closed lifecycle.")
