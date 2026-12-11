#!/usr/bin/env python3
"""Source guards for the optional, non-blocking GLES GPU timer-query adapter."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = (ROOT / "app/java/dev/lsiwo/motionfg/EngineGlesTimerQueryAdapter.java").read_text(
    encoding="utf-8"
)

pending_check = SOURCE.split("boolean hasPendingSamples() {", 1)[1].split(
    "boolean usesCostModel", 1)[0]
assert "for (boolean samplePending : pending)" in pending_check
assert "if (samplePending) return true;" in pending_check
assert "glGet" not in pending_check and "glWait" not in pending_check

for token in (
    'private static final String TIMER_EXTENSION = "GL_EXT_disjoint_timer_query"',
    "TIME_ELAPSED_EXT = 0x88BF",
    "QUERY_COUNTER_BITS_EXT = 0x8864",
    "QUERY_RESULT_AVAILABLE_EXT = 0x8867",
    "GPU_DISJOINT_EXT = 0x8FBB",
    "MIN_TIMER_COUNTER_BITS = 30",
    "SLOTS_PER_STAGE = 3",
    "glGetStringi(GL_EXTENSIONS, i)",
    "glGetQueryiv(TIME_ELAPSED_EXT, QUERY_COUNTER_BITS_EXT",
    "glBeginQuery(TIME_ELAPSED_EXT",
    "glEndQuery(TIME_ELAPSED_EXT)",
    "glGetQueryObjectuiv(queries[i], QUERY_RESULT_AVAILABLE_EXT",
    "glGetQueryObjectuiv(queries[i], QUERY_RESULT_EXT",
    "Integer.toUnsignedLong(scratch[0])",
    "costModel.recordGpuDurationNanos(EngineGpuStageCostModel.BIDIRECTIONAL_FLOW",
    "void abandonContext()",
    "glDeleteQueries(QUERY_COUNT, queries, 0)",
):
    if token not in SOURCE:
        raise SystemExit(f"GPU timer-query adapter guard failed: missing {token!r}")

poll_start = SOURCE.index("int poll()")
poll_end = SOURCE.index("boolean begin(", poll_start)
poll = SOURCE[poll_start:poll_end]
if poll.index("QUERY_RESULT_AVAILABLE_EXT") > poll.index("QUERY_RESULT_EXT"):
    raise SystemExit("Timer query result must not be read before non-blocking availability is confirmed")
if "GPU_DISJOINT_EXT" not in poll or "discard[i] = true" not in poll:
    raise SystemExit("Disjoint timer events must invalidate every pending query sample")

for forbidden in ("glFinish(", "glClientWaitSync(", "glReadPixels(", "Thread.sleep(", "while ("):
    if forbidden in SOURCE:
        raise SystemExit(f"Timer-query adapter must never block or read back pixels: {forbidden}")

for method_name, end_name in (("int poll()", "boolean begin("),
                              ("boolean begin(", "void end()"),
                              ("void end()", "void abandonContext()")):
    start = SOURCE.index(method_name)
    end = SOURCE.index(end_name, start)
    body = SOURCE[start:end]
    # Exception construction on a misuse path is allowed; per-frame arrays/buffers are not.
    for allocation in ("new int[", "new long[", "new boolean[", "new float[",
                       "new byte[", "new StringBuilder(", "new ArrayList"):
        if allocation in body:
            raise SystemExit(f"Per-frame timer-query method allocates: {method_name} ({allocation})")

if "extensionCount > 4096" not in SOURCE or "counterBits < MIN_TIMER_COUNTER_BITS" not in SOURCE:
    raise SystemExit("Timer-query capabilities must be bounded and counter precision must be checked")

print("GLES timer-query adapter source checks passed: optional extension probe, bounded query rings, non-blocking polling, disjoint invalidation and context-loss abandonment.")
