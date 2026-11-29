package dev.lsiwo.motionfg;

/** Host-side checks for aspect preservation and the adaptive GPU memory budget. */
public final class CaptureGeometrySmokeTest {
    public static void main(String[] args) {
        CaptureGeometry nativeSize = CaptureGeometry.source(1920, 1080, 100, 0, 0, 8192);
        if (nativeSize.width != 1920 || nativeSize.height != 1080) {
            throw new AssertionError("Native geometry changed unexpectedly: "
                    + nativeSize.width + "x" + nativeSize.height);
        }

        CaptureGeometry largeRequest = CaptureGeometry.source(3840, 2160, 100,
                16384, 9216, 4096);
        if (largeRequest.width > 4096 || largeRequest.height > 4096) {
            throw new AssertionError("Texture limit was exceeded");
        }
        long pixels = (long) largeRequest.width * largeRequest.height;
        if (pixels > 8_294_400L) {
            throw new AssertionError("GPU pixel budget was exceeded: " + pixels);
        }
        double expectedAspect = 3840.0 / 2160.0;
        double actualAspect = (double) largeRequest.width / largeRequest.height;
        if (Math.abs(expectedAspect - actualAspect) > 0.002) {
            throw new AssertionError("Aspect ratio drifted: " + actualAspect);
        }

        CaptureGeometry constrained = CaptureGeometry.source(3840, 2160, 100,
                0, 0, 8192, 524_288L);
        if ((long) constrained.width * constrained.height > 524_288L) {
            throw new AssertionError("Per-device pixel budget was exceeded: "
                    + constrained.width + "x" + constrained.height);
        }
        double constrainedAspect = (double) constrained.width / constrained.height;
        if (Math.abs(expectedAspect - constrainedAspect) > 0.004) {
            throw new AssertionError("Per-device budget distorted aspect ratio: " + constrainedAspect);
        }
        CaptureGeometry unknownTextureLimit = CaptureGeometry.source(1920, 1080, 100,
                0, 0, 0, 524_288L);
        if (unknownTextureLimit.width <= 2 || unknownTextureLimit.height <= 2
                || (long) unknownTextureLimit.width * unknownTextureLimit.height > 524_288L) {
            throw new AssertionError("Unknown max texture query was treated as a two-pixel limit or ignored the pixel budget");
        }

        CaptureGeometry lowerEndGpu = CaptureGeometry.source(3840, 2160, 100,
                16384, 9216, 2048);
        if (lowerEndGpu.width > 2048 || lowerEndGpu.height > 2048) {
            throw new AssertionError("Fallback geometry exceeded a smaller GPU limit");
        }
        System.out.println("CaptureGeometry smoke test passed; adaptive buffer="
                + largeRequest.width + "x" + largeRequest.height);
    }
}
