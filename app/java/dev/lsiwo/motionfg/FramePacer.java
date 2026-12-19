package dev.lsiwo.motionfg;

/** Schedules source-pair phases and, in adaptive mode, keeps a stable output cadence. */
final class FramePacer {
    private static final long SECOND = 1_000_000_000L;
    private static final long TIMER_TOLERANCE = 500_000L;
    // Bound adaptive synthesis to the same six-frame ceiling as the Apex profile.
    // Bound per-pair synthesis work even when the presentation target is much higher than the source.
    private static final int MAX_ADAPTIVE_PHASES = GenerationLimits.MAX_FACTOR;
    // Below this progress the reconstructed picture is the front capture itself.
    private static final double PHASE_EPSILON = 1.0e-4;
    static final int NONE = -1;

    private long rateLimit, capturePeriod, lastCapture, captureDue, start;
    // A single long gap is treated as a dropped/stalled source frame, not as a new
    // steady-state FPS. Slower cadence is accepted only after repeated agreement.
    private long slowCadenceCandidate;
    private int slowCadenceCandidateCount;
    private long phasePeriod, pairDuration;
    private long targetPeriod, nextOutputAt, pendingArrival, pairStartedAt;
    private int pending, pair, factor, step;
    private boolean periodMeasured, lowLatency, adaptive;
    boolean holdFrame;
    private long frontTime, pendingTime, pairTime;
    // Adaptive mode displays a source-timeline instant that advances by exactly one
    // target period per emitted frame. Carrying that clock (instead of re-anchoring
    // it on every capture) keeps the output cadence drift-free for any input rate.
    private long contentTime;
    // Commit adaptive timeline advancement only after the output submission succeeds.
    private long pendingOutputTime, pendingContentTime, pendingMissedDeadlines;
    private boolean adaptiveAdvancePending, pendingContentAdvance;
    private long missedOutputDeadlines, replacedPendingSourceFrames;

    int front, target;
    float time;
    boolean startPair;

    FramePacer(int baseFps) {
        reset();
        setLimit(baseFps);
    }

    void reset() {
        front = pending = pair = target = NONE;
        frontTime = pairTime = pendingTime = pendingArrival = pairStartedAt = 0;
        lastCapture = captureDue = start = 0;
        nextOutputAt = 0;
        contentTime = 0;
        pendingOutputTime = pendingContentTime = pendingMissedDeadlines = 0L;
        adaptiveAdvancePending = false;
        pendingContentAdvance = false;
        phasePeriod = pairDuration = 0;
        slowCadenceCandidate = 0L;
        slowCadenceCandidateCount = 0;
        periodMeasured = false;
        capturePeriod = rateLimit == 0 ? SECOND / 30 : rateLimit;
        factor = step = 0;
        holdFrame = startPair = false;
        missedOutputDeadlines = replacedPendingSourceFrames = 0L;
    }

    void setLimit(int baseFps) {
        long limit = baseFps > 0 ? SECOND / baseFps : 0;
        if (rateLimit == limit) return;
        rateLimit = limit;
        captureDue = 0;
        capturePeriod = effectiveInputPeriod() == 0 ? SECOND / 30 : effectiveInputPeriod();
        periodMeasured = false;
        slowCadenceCandidate = 0L;
        slowCadenceCandidateCount = 0;
        if (!adaptive) reschedule();
    }

    void setAdaptive(boolean enabled, int requestedFps) {
        int normalized = Math.max(AdaptiveBudgetPolicy.MIN_FPS,
                Math.min(AdaptiveBudgetPolicy.MAX_FPS, requestedFps));
        long period = SECOND / normalized;
        if (adaptive == enabled && targetPeriod == period) return;

        // Re-anchor the adaptive clock on the newest available source frame.
        // This avoids carrying an interpolation phase calculated for the old target.
        if (pair != NONE) {
            front = pair;
            frontTime = pairTime;
        }
        if (pending != NONE) {
            front = pending;
            frontTime = pendingTime;
        }
        pair = pending = NONE;
        pairDuration = pairStartedAt = pendingArrival = 0;
        contentTime = front == NONE ? 0L : frontTime;
        step = 0;
        holdFrame = startPair = false;
        nextOutputAt = 0;
        pendingOutputTime = pendingContentTime = pendingMissedDeadlines = 0L;
        adaptiveAdvancePending = false;
        pendingContentAdvance = false;
        adaptive = enabled;
        targetPeriod = period;
        captureDue = 0;
    }

    int factor() { return factor; }

    /** Number of scheduled output phases skipped since the previous drain. */
    long takeMissedOutputDeadlines() {
        long value = missedOutputDeadlines;
        missedOutputDeadlines = 0L;
        return value;
    }

    /** Source frames replaced while a previously captured frame was still pending. */
    long takeReplacedPendingSourceFrames() {
        long value = replacedPendingSourceFrames;
        replacedPendingSourceFrames = 0L;
        return value;
    }

    void reschedule() {
        if (lowLatency && pair != NONE && step > 0) {
            front = pair;
            frontTime = pairTime;
        } else if (pair != NONE && pending == NONE) {
            pending = pair;
            pendingTime = pairTime;
        }
        pair = NONE;
        phasePeriod = pairDuration = pairStartedAt = 0;
        step = 0;
        holdFrame = startPair = false;
    }

    void setLowLatency(boolean enabled) {
        if (lowLatency == enabled) return;
        // Adaptive mode uses a continuously increasing phase. Changing the
        // reconstruction policy must not disturb its output clock.
        if (!adaptive) reschedule();
        lowLatency = enabled;
    }

    private long effectiveInputPeriod() {
        return Math.max(rateLimit, adaptive ? targetPeriod : 0L);
    }

    boolean accepts(long captureTime) {
        long minimum = effectiveInputPeriod();
        return captureTime > lastCapture && (minimum == 0 || captureDue == 0
                || captureTime >= captureDue - Math.min(5_000_000L, minimum / 4));
    }

    int captureSlot(int count) {
        for (int i = 0; i < count; ++i) {
            if (i != front && i != pending && i != pair) return i;
        }
        // The latest frame replaces a queued frame while the displayed pair is still busy.
        return pending;
    }

    void submit(int slot, long timestamp) {
        submit(slot, timestamp, timestamp);
    }

    void submit(int slot, long timestamp, long arrivalTime) {
        if (pending != NONE) replacedPendingSourceFrames = saturatingAdd(replacedPendingSourceFrames, 1L);
        if (lastCapture != 0) {
            long separation = timestamp - lastCapture;
            if (separation >= 2_000_000 && separation <= 250_000_000) {
                // Faster cadence changes are unambiguous and can be adopted at once.
                // A slower interval is ambiguous: it may be a genuine FPS reduction,
                // or one isolated game stall. Do not let one hitch inflate the cadence
                // estimate and make the scheduler interpolate across the whole gap.
                if (!periodMeasured || separation * 2 < capturePeriod) {
                    capturePeriod = separation;
                    slowCadenceCandidate = 0L;
                    slowCadenceCandidateCount = 0;
                } else if (separation > capturePeriod * 2) {
                    if (slowCadenceCandidate == 0L
                            || Math.abs(separation - slowCadenceCandidate)
                                    > Math.max(2_000_000L, slowCadenceCandidate / 4)) {
                        slowCadenceCandidate = separation;
                        slowCadenceCandidateCount = 1;
                    } else {
                        slowCadenceCandidate = (slowCadenceCandidate * 3 + separation) / 4;
                        slowCadenceCandidateCount++;
                    }
                    if (slowCadenceCandidateCount >= 2) {
                        capturePeriod = slowCadenceCandidate;
                        slowCadenceCandidate = 0L;
                        slowCadenceCandidateCount = 0;
                    }
                } else {
                    // Ordinary cadence and jitter retain a low-pass estimate. A
                    // normal interval also cancels a pending slow-cadence candidate.
                    slowCadenceCandidate = 0L;
                    slowCadenceCandidateCount = 0;
                    capturePeriod = (capturePeriod * 3 + separation) / 4;
                }
                periodMeasured = true;
            }
        }
        long minimum = effectiveInputPeriod();
        if (minimum != 0) {
            captureDue = captureDue == 0 || timestamp - captureDue >= minimum
                    ? timestamp + minimum : captureDue + minimum;
        }
        lastCapture = timestamp;
        pending = slot;
        pendingTime = timestamp;
        pendingArrival = arrivalTime;
    }

    boolean hasWork() {
        return pair != NONE || pending != NONE || adaptive && front != NONE;
    }

    boolean hasFreshSource() { return pending != NONE; }

    /** Latest retained genuine frame; a deferred presentation may outlive its pair. */
    int newestSourceSlot() {
        int latest = front;
        long latestTime = frontTime;
        if (pair != NONE && (latest == NONE || pairTime >= latestTime)) {
            latest = pair;
            latestTime = pairTime;
        }
        if (pending != NONE && (latest == NONE || pendingTime >= latestTime)) latest = pending;
        return latest;
    }

    /** True while an input pair is being used for interpolation. */
    boolean hasActivePair() { return pair != NONE; }

    /** Motion analysis owns the active source pair, not the current output target.
     * An adaptive pair can begin by holding the front frame at phase zero. */
    int motionPairTarget() {
        return startPair && front != NONE && pair != NONE && front != pair ? pair : NONE;
    }

    /**
     * Selects the source slot that will be the reference endpoint for the next pair.
     * The active pair becomes the next front endpoint once its interval is committed.
     */
    int motionReferenceSlot() {
        if (pair != NONE) {
            if (!adaptive && lowLatency && step == 0) return front;
            return pair;
        }
        return front;
    }

    /**
     * Luma pyramids are useful only when the pending interval contains a generated
     * presentation phase. Avoid two downsample passes per source frame at 1x playback
     * or when the source already meets/exceeds the adaptive output cadence.
     */
    boolean needsMotionAnalysis(int requestedFactor) {
        int reference = motionReferenceSlot();
        if (reference == NONE || pending == NONE) return false;
        long referenceTime = pair != NONE && reference == pair ? pairTime : frontTime;
        long span = pendingTime - referenceTime;
        long cadence = Math.max(1L, Math.max(capturePeriod, effectiveInputPeriod()));
        if (span <= 0L || span > 3L * cadence) return false;
        if (adaptive) return span > targetPeriod + TIMER_TOLERANCE;
        return requestedFactor > 1;
    }

    boolean advanceFree(long now, int requested) {
        if (adaptive) return advanceAdaptive(now);
        startPair = false;
        holdFrame = false;
        if (pair == NONE && pending == NONE) return false;
        if (!beginPair(now, requested) || now + TIMER_TOLERANCE < nextFreePhase(now)) return false;
        if (lowLatency && step > 0 && now - start >= pairDuration) {
            // Drop expired intermediate phases, not the newest genuine endpoint.
            // MotionEngine uses holdFrame to avoid blending and only commits the
            // endpoint after the output path accepts it.
            holdFrame = true;
            target = pair;
            time = 1f;
            return true;
        }
        int desired = phasePeriod == 0 ? factor
                : (int) Math.min(factor, 1 + Math.max(0, now + TIMER_TOLERANCE - start) / phasePeriod);
        if (desired > step + 1) {
            missedOutputDeadlines = saturatingAdd(missedOutputDeadlines, desired - step - 1L);
        }
        return desired > step && phase(now, desired);
    }

    long nextFreePhase(long now) {
        if (adaptive) {
            if (pending == NONE && pair == NONE && front == NONE) return Long.MAX_VALUE;
            return nextOutputAt == 0 ? now : nextOutputAt;
        }
        if (pending != NONE && (pair == NONE || lowLatency)) return now;
        if (pair != NONE) return start + (long) step * phasePeriod;
        if (pending != NONE) return now;
        return Long.MAX_VALUE;
    }

    boolean outrunsDisplay(long displayPeriod, int multiplier) {
        if (adaptive) return targetPeriod + TIMER_TOLERANCE < displayPeriod;
        return Math.max(capturePeriod, effectiveInputPeriod()) + TIMER_TOLERANCE
                < displayPeriod * Math.max(1, multiplier);
    }

    /** Emits exactly one frame per target interval; source pairs only control phase. */
    private boolean advanceAdaptive(long now) {
        startPair = false;
        pendingContentAdvance = false;
        holdFrame = false;
        long due = nextOutputAt == 0 ? now : nextOutputAt;
        if (now + TIMER_TOLERANCE < due) return false;

        // A late display callback may skip expired *output deadlines*, but it must
        // not jump the source-content clock by the same amount. Doing both caused a
        // slow source (15-30 FPS) to leap over several interpolation phases after a
        // delayed callback, which looked like a visible hitch. Keep content advancing
        // by one target period per successfully presented frame; re-anchor only the
        // output deadline and retain the missed count for adaptive pressure telemetry.
        long late = Math.max(0L, now - due);
        long skipped = late <= TIMER_TOLERANCE ? 0L
                : (late + TIMER_TOLERANCE) / Math.max(1L, targetPeriod);
        skipped = Math.min(skipped, Long.MAX_VALUE / Math.max(1L, targetPeriod));
        long skippedNs = skipped * targetPeriod;
        long outputAt = saturatingAdd(due, skippedNs);
        long scheduledContentTime = contentTime;

        if (front == NONE) {
            if (pending == NONE) return false;
            front = pending;
            frontTime = pendingTime;
            pending = NONE;
            pendingArrival = 0;
            pair = NONE;
            pairDuration = 0;
            contentTime = frontTime;
            scheduledContentTime = frontTime;
        }

        // Promote intervals already passed by the scheduled content instant. Using
        // the same corrected instant for promotion and phase calculation prevents a
        // late tick from displaying an old phase after its source interval expired.
        while (pair != NONE && scheduledContentTime + TIMER_TOLERANCE >= pairTime) {
            front = pair;
            frontTime = pairTime;
            pair = NONE;
            pairDuration = 0;
            if (pending != NONE) beginAdaptivePair(scheduledContentTime, now);
        }
        if (pair == NONE && pending != NONE) beginAdaptivePair(scheduledContentTime, now);

        if (pair == NONE) {
            // No live interval is available. Hold the latest genuine capture and keep
            // content time anchored to it; advancing without a second endpoint would
            // let the scheduler outrun the source and skip the next useful motion pair.
            target = front;
            time = 1f;
            factor = 1;
            step = 0;
            holdFrame = true;
            scheduledContentTime = frontTime;
        } else {
            long span = pairTime - frontTime;
            double progress = span > 0
                    ? (scheduledContentTime - (double) frontTime) / span : 0.0;
            if (progress < 0.0) progress = 0.0;
            if (progress >= 1.0) progress = 1.0 - 1.0e-6;
            step = Math.min(factor, (int) Math.floor(progress * factor + 1.0e-6));
            if (progress <= PHASE_EPSILON) {
                target = front;
                time = 1f;
                holdFrame = true;
            } else {
                target = pair;
                time = (float) progress;
            }
        }

        // Commit content time only while a valid source pair is active. When the
        // next capture is not available, holding the front frame must not advance
        // beyond the last known source timestamp.
        pendingContentAdvance = pair != NONE;
        pendingOutputTime = outputAt;
        pendingContentTime = scheduledContentTime;
        pendingMissedDeadlines = skipped;
        adaptiveAdvancePending = true;
        return true;
    }

    /**
     * Starts an interval between the front capture and the newest one. A source
     * frame that has been sitting in the input queue for multiple output periods is
     * no longer useful for motion reconstruction: promote that genuine frame instead
     * of spending a full optical-flow pass on a stale pair. Fresh pairs retain the
     * normal phase-accurate interpolation path.
     */
    private void beginAdaptivePair(long scheduledContentTime, long now) {
        int next = pending;
        long nextTime = pendingTime;
        long arrival = pendingArrival;
        pending = NONE;
        pendingArrival = 0;

        long staleThreshold = Math.max(targetPeriod * 3L,
                Math.max(1L, Math.max(capturePeriod, effectiveInputPeriod()) / 2L));
        boolean sourceAlreadyConsumed = scheduledContentTime + TIMER_TOLERANCE >= nextTime;
        boolean displayWindowExpired = now > nextTime
                && now - nextTime > 2L * Math.max(1L, targetPeriod);
        boolean inputQueueStale = arrival > 0L && now > arrival
                && now - arrival > staleThreshold;
        if (sourceAlreadyConsumed || displayWindowExpired || inputQueueStale) {
            front = next;
            frontTime = nextTime;
            pair = NONE;
            pairDuration = 0;
            factor = 1;
            step = 0;
            return;
        }

        pair = next;
        pairTime = nextTime;
        long span = pairTime - frontTime;
        long cadence = Math.max(capturePeriod, effectiveInputPeriod());
        double ratio = span > 0 ? span / (double) Math.max(1L, targetPeriod) : 0.0;
        // Any span is interpolatable. A pair shorter than one target period still gives
        // a well-defined phase for a content clock that lands inside it, which is what
        // happens when the source runs faster than the target. Only a zero-length or
        // discontinuous interval must be shown as a genuine frame instead.
        boolean interpolatable = span > 0 && span <= 3L * Math.max(1L, cadence);
        if (!interpolatable) {
            // After a discontinuity, use the actual source frame rather than
            // manufacturing an intermediate across the gap.
            front = pair;
            frontTime = pairTime;
            pair = NONE;
            pairDuration = 0;
            factor = 1;
            step = 0;
            return;
        }

        pairDuration = span;
        factor = Math.max(1, Math.min(MAX_ADAPTIVE_PHASES, (int) Math.ceil(ratio - 1.0e-7)));
        step = 0;
        // Motion vectors must exist before the first interpolated output of the pair.
        startPair = true;
    }

    private boolean beginPair(long now, int requested) {
        if (lowLatency && pending != NONE && pair != NONE) {
            // A fresher source supersedes forecasts that have not yet been displayed.
            if (step > 0) {
                front = pair;
                frontTime = pairTime;
            }
            pair = NONE;
        }
        if (pair != NONE) return true;
        if (pending == NONE) return false;

        pair = pending;
        pairTime = pendingTime;
        pending = NONE;
        long pairSpan = pairTime - frontTime;
        long cadence = Math.max(capturePeriod, effectiveInputPeriod());
        boolean continuous = front != NONE && pairSpan > 0
                && pairSpan <= 3 * Math.max(1L, cadence);
        pairDuration = continuous ? Math.min(cadence, pairSpan) : cadence;
        factor = continuous ? requested : 1;
        phasePeriod = continuous ? Math.max(1L, pairDuration / factor) : 0L;
        start = now;
        step = 0;
        holdFrame = false;
        // Motion vectors must exist before the first predictive/interpolated output.
        startPair = factor > 1;
        return true;
    }

    private boolean phase(long now, int desired) {
        step = desired;
        target = pair;
        // Predictive low-latency reconstruction must also advance monotonically:
        // 0 -> 1, never jump to the future and then rewind through the interval.
        time = (float) step / factor;
        return true;
    }

    void presented() {
        if (adaptive) {
            holdFrame = false;
            startPair = false;
            if (!adaptiveAdvancePending) return;
            // Commit the output clock and content clock together, and only after the
            // renderer accepted this frame. A failed swap therefore retries the same
            // content instant instead of silently consuming an output deadline.
            contentTime = pendingContentAdvance
                    ? saturatingAdd(pendingContentTime, targetPeriod) : pendingContentTime;
            nextOutputAt = saturatingAdd(pendingOutputTime, targetPeriod);
            missedOutputDeadlines = saturatingAdd(missedOutputDeadlines, pendingMissedDeadlines);
            pendingOutputTime = pendingContentTime = pendingMissedDeadlines = 0L;
            adaptiveAdvancePending = false;
            pendingContentAdvance = false;
            return;
        }
        if (holdFrame) {
            missedOutputDeadlines = saturatingAdd(missedOutputDeadlines,
                    Math.max(0L, factor - step - 1L));
            holdFrame = false;
            commitPair();
            return;
        }
        if (step == factor) commitPair();
    }

    private void commitPair() {
        front = pair;
        frontTime = pairTime;
        pair = NONE;
        startPair = false;
    }

    private static long saturatingAdd(long left, long right) {
        if (right <= 0L) return left;
        return left > Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
    }

}
