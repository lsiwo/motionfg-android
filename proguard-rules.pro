# Release shrinking is intentionally disabled until device/instrumentation coverage
# validates Compose, AccessibilityService, MediaProjection and codec lifecycle.
# Keep these component entry points if minification is enabled in a future release.
-keep public class dev.lsiwo.motionfg.CaptureService { *; }
-keep public class dev.lsiwo.motionfg.MotionOverlay { *; }
-keep public class dev.lsiwo.motionfg.MainActivity { *; }
-keep public class dev.lsiwo.motionfg.VideoActivity { *; }
-keep public class dev.lsiwo.motionfg.DemoActivity { *; }
