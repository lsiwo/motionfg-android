#!/usr/bin/env python3
"""Source-level guards for M2.8 A/V timestamp normalization and monotonic muxing."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
EXPORT = (ROOT / "app/java/dev/lsiwo/motionfg/VideoExport.java").read_text(encoding="utf-8")
TIMELINE = (ROOT / "app/java/dev/lsiwo/motionfg/VideoTimeline.java").read_text(encoding="utf-8")

required_export = (
    "samples.getSampleTrackIndex() >= 0",
    "long firstSamplePts = hadInitialSample ? samples.getSampleTime() : 0L;",
    "samples.seekTo(firstSamplePts, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);",
    "VideoTimeline.estimateFrameRate(times, count, metadataRate)",
    "VideoTimeline.interpolationSegments(span, settings.factor)",
    "VideoTimeline.interpolatePts(lastSource, pts, step, segments)",
    "VideoTimeline.relativePts(t, firstPts)",
    "VideoTimeline.clipEndPts(duration, firstPts, lastSource, lastSpan, fps)",
    "VideoTimeline.toPresentationTimeNs(pts)",
    "lastSubmittedPts = pts;",
    "if (encodedPts < 0 || encodedPts <= lastWritten)",
    "lastWritten = encodedPts;",
    "if (pts <= lastAudioWritten)",
    "lastAudioWritten = pts;",
    "copyAudio(encodedPts);",
)
for token in required_export:
    if token not in EXPORT:
        raise SystemExit(f"Video export timeline guard failed: missing {token!r}")

required_math = (
    "KEY_FRAME_RATE, which is only nominal for VFR media",
    "Arrays.sort(sorted)",
    "deltas[used / 2]",
    "static long relativePts(long sourcePtsUs, long originPtsUs)",
    "static long clipEndPts(",
    "static long toPresentationTimeNs(long ptsUs)",
    "ptsUs > Long.MAX_VALUE / 1_000L",
)
for token in required_math:
    if token not in TIMELINE:
        raise SystemExit(f"Video timeline math guard failed: missing {token!r}")

rate_source = EXPORT[EXPORT.index("private static int sourceRate"):EXPORT.index("private static int alignEven")]
if "return VideoTimeline.estimateFrameRate(times, count, metadataRate)" not in rate_source or "return Math.round(rate)" in rate_source:
    raise SystemExit("sourceRate must use measured sample PTS first and treat KEY_FRAME_RATE only as fallback metadata")

audio_copy = EXPORT[EXPORT.index("    private void copyAudio("):EXPORT.index("    private void check()", EXPORT.index("    private void copyAudio("))]
if "audio.getSampleTrackIndex() >= 0" not in audio_copy:
    raise SystemExit("Audio extraction must use trackIndex for EOS so negative preroll PTS are not mistaken for EOF")
if "if (time < firstPts)" not in audio_copy or "VideoTimeline.relativePts(time, firstPts)" not in audio_copy:
    raise SystemExit("Audio packets must be trimmed and normalized against the first emitted video PTS")

print("Video export timeline guard passed: measured VFR cadence, shared audio/video origin, strictly increasing submitted/encoded/audio PTS, and bounded EGL timestamp conversion.")
