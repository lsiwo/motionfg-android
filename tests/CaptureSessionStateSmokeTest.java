package dev.lsiwo.motionfg;

public final class CaptureSessionStateSmokeTest {
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        CaptureSessionState session = new CaptureSessionState();
        require(session.current() == CaptureSessionState.State.IDLE, "new session must start idle");
        require(!session.isActive(), "idle session must not be active");

        require(!session.transition(CaptureSessionState.State.CAPTURING),
                "capture cannot start without consent and initial sizing");
        require(session.current() == CaptureSessionState.State.IDLE,
                "rejected transition must not mutate state");

        require(session.transition(CaptureSessionState.State.CONSENT), "idle -> consent");
        require(session.transition(CaptureSessionState.State.RESIZING), "consent -> resizing");
        require(session.isActive(), "resizing is an active session");
        require(session.transition(CaptureSessionState.State.CAPTURING), "resizing -> capturing");
        require(session.transition(CaptureSessionState.State.RESIZING), "capturing -> resizing");
        require(session.transition(CaptureSessionState.State.SUSPENDED), "resizing -> suspended");
        require(session.transition(CaptureSessionState.State.CAPTURING), "suspended -> capturing");
        require(session.transition(CaptureSessionState.State.SUSPENDED), "capturing -> suspended");
        require(session.transition(CaptureSessionState.State.STOPPING), "suspended -> stopping");
        require(session.isStopping(), "stopping state must be observable");
        require(session.transition(CaptureSessionState.State.STOPPING), "stop transition is idempotent");
        require(!session.transition(CaptureSessionState.State.CAPTURING),
                "stopped session must never restart in the same service instance");
        require(session.current() == CaptureSessionState.State.STOPPING,
                "post-stop transition must not mutate state");

        System.out.println("CaptureSessionState smoke test passed");
    }
}
