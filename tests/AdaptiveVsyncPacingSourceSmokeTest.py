#!/usr/bin/env python3
"""Source-level guard for vsync-paced adaptive output and drift-free timeline commits."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
ENGINE = (ROOT / "app/java/dev/lsiwo/motionfg/MotionEngine.java").read_text(encoding="utf-8")
PACER = (ROOT / "app/java/dev/lsiwo/motionfg/FramePacer.java").read_text(encoding="utf-8")
STALE_POLICY = (ROOT / "app/java/dev/lsiwo/motionfg/SourceFrameStalenessPolicy.java").read_text(encoding="utf-8")


def require(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


# Adaptive generation must be scheduled by display callbacks, not Handler's
# millisecond timer. Fixed-multiplier mode retains its existing timer path.
require("private final Choreographer.FrameCallback adaptiveFrame" in ENGINE,
        "Adaptive mode must have a dedicated Choreographer callback")
require("drawTick(frameTimeNanos);" in ENGINE,
        "Adaptive draw ticks must use the display frame timestamp")
request_start = ENGINE.index("private void requestDraw()")
request_end = ENGINE.index("private void cancelDraw()", request_start)
request = ENGINE[request_start:request_end]
require("if (adaptive && choreographer != null)" in request
        and "choreographer.postFrameCallback(adaptiveFrame);" in request,
        "Adaptive mode must enqueue one frame callback per display refresh")
require("choreographer.removeFrameCallback(adaptiveFrame);" in ENGINE,
        "Adaptive callbacks must be cancelled when the renderer is stopped or mode changes")
require("pacer.advanceFree(now, factor)" in ENGINE,
        "The pacer must use the callback timestamp rather than a second wall-clock sample")

# Late callbacks may skip output deadlines, but source-content phases advance
# only one target period per successfully presented frame.
advance_start = PACER.index("private boolean advanceAdaptive(long now)")
advance_end = PACER.index("private void beginAdaptivePair(long scheduledContentTime, long now)", advance_start)
advance = PACER[advance_start:advance_end]
require("pendingContentTime = scheduledContentTime;" in advance
        and "pendingOutputTime = outputAt;" in advance,
        "Adaptive phase and output deadline must be staged as one transaction")
require("long scheduledContentTime = contentTime;" in advance
        and "saturatingAdd(contentTime, skippedNs)" not in advance,
        "Late VSync callbacks may skip output deadlines but must not jump source-content phases")
require("pendingMissedDeadlines = skipped;" in advance,
        "Missed display periods must be retained until presentation succeeds")
require("private void beginAdaptivePair(long scheduledContentTime, long now)" in PACER,
        "Source-pair promotion must receive queue age clock")
require(PACER.count("SourceFrameStalenessPolicy.isStale(arrival, now, staleThreshold)") >= 2,
        "Adaptive and ordinary pacing must reject stale queued frames using local monotonic arrival time")
require("nowNanos - arrivalNanos > maxAgeNanos" in STALE_POLICY,
        "The stale-frame policy must compare timestamps from one local clock domain")
require("displayWindowExpired" not in PACER and "now - nextTime" not in PACER,
        "Source timestamps must not be compared to the app local clock")
require(re.search(r"\bnextOutputAt\s*=(?!=)", advance) is None,
        "A failed output submission must not consume the next output deadline")
presented_start = PACER.index("void presented()")
presented_end = PACER.index("private void commitPair()", presented_start)
presented = PACER[presented_start:presented_end]
require("pendingContentAdvance = pair != NONE;" in advance,
        "Idle hold frames must not consume source-content time")
require("contentTime = pendingContentAdvance" in presented
        and "nextOutputAt = saturatingAdd(pendingOutputTime, targetPeriod);" in presented,
        "Output cadence must advance independently while content time waits for a source pair")
require("missedOutputDeadlines = saturatingAdd(missedOutputDeadlines, pendingMissedDeadlines);" in presented,
        "Only committed output skips may feed adaptive quality pressure")

print("AdaptiveVsyncPacingSourceSmokeTest: PASS")
