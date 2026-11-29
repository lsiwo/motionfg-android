package dev.lsiwo.motionfg;

/**
 * Main-thread-owned state machine for one MediaProjection capture session.
 *
 * This class contains no Android objects so the transition contract can be
 * verified with a plain JVM test. CaptureService serializes all transitions
 * on the main looper (including MediaProjection callbacks).
 */
final class CaptureSessionState {
    enum State {
        IDLE,
        CONSENT,
        CAPTURING,
        RESIZING,
        SUSPENDED,
        STOPPING
    }

    private State current = State.IDLE;

    State current() {
        return current;
    }

    boolean isActive() {
        return current == State.CAPTURING
                || current == State.RESIZING
                || current == State.SUSPENDED;
    }

    boolean isStopping() {
        return current == State.STOPPING;
    }

    boolean transition(State next) {
        if (next == null) return false;
        if (next == current) return true;

        // Use explicit enum identity comparisons instead of an enum switch.
        // javac versions lower enum switches differently (some emit a synthetic
        // CaptureSessionState$1 switch-map class). That compiler-generated class
        // is not part of the state machine and made strict Gradle/legacy class
        // parity dependent on the JDK version. These branches preserve the same
        // transition table without generating a synthetic switch-map class.
        final boolean allowed;
        if (current == State.IDLE) {
            allowed = next == State.CONSENT || next == State.STOPPING;
        } else if (current == State.CONSENT) {
            allowed = next == State.RESIZING || next == State.STOPPING;
        } else if (current == State.CAPTURING) {
            allowed = next == State.RESIZING || next == State.SUSPENDED || next == State.STOPPING;
        } else if (current == State.RESIZING) {
            allowed = next == State.CAPTURING || next == State.SUSPENDED || next == State.STOPPING;
        } else if (current == State.SUSPENDED) {
            allowed = next == State.CAPTURING || next == State.RESIZING || next == State.STOPPING;
        } else {
            // STOPPING is terminal; unknown future states are rejected safely.
            allowed = false;
        }
        if (allowed) current = next;
        return allowed;
    }
}
