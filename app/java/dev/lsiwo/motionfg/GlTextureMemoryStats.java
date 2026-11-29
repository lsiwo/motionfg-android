package dev.lsiwo.motionfg;

import java.util.HashMap;
import java.util.Map;

/**
 * Approximate accounting for GlVideo-owned 2D texture storage.
 * Driver tiling, alignment, compression, and external SurfaceTexture buffers are excluded.
 */
final class GlTextureMemoryStats {
    private static final class Allocation {
        final long bytes;
        final boolean external;

        Allocation(long bytes, boolean external) {
            this.bytes = bytes;
            this.external = external;
        }
    }

    private final Map<Integer, Allocation> live = new HashMap<>();
    private long liveBytes;
    private long peakBytes;
    private long allocations;
    private long deletions;
    private long unknownDeletes;
    private long unknownFormats;
    private int externalTextures;

    void allocated2d(int texture, int width, int height, int bytesPerPixel) {
        if (texture <= 0) throw new IllegalArgumentException("Texture id must be positive");
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Texture dimensions must be positive");
        if (bytesPerPixel <= 0) throw new IllegalArgumentException("Bytes per pixel must be positive");
        long bytes = saturatedMultiply(saturatedMultiply(width, height), bytesPerPixel);
        put(texture, new Allocation(bytes, false));
        liveBytes = saturatedAdd(liveBytes, bytes);
        if (liveBytes > peakBytes) peakBytes = liveBytes;
        allocations++;
    }

    /** Track the GL name without claiming ownership of the SurfaceTexture's producer storage. */
    void allocatedExternal(int texture) {
        if (texture <= 0) throw new IllegalArgumentException("Texture id must be positive");
        put(texture, new Allocation(0L, true));
        externalTextures++;
    }

    private void put(int texture, Allocation allocation) {
        if (live.containsKey(texture)) {
            throw new IllegalStateException("Texture id is already tracked: " + texture);
        }
        live.put(texture, allocation);
    }

    void deleted(int texture) {
        if (texture <= 0) return;
        Allocation allocation = live.remove(texture);
        if (allocation == null) {
            unknownDeletes++;
        } else {
            liveBytes = Math.max(0L, liveBytes - allocation.bytes);
            if (allocation.external) externalTextures = Math.max(0, externalTextures - 1);
        }
        deletions++;
    }

    void unknownFormatAllocation(int texture) {
        if (texture <= 0) throw new IllegalArgumentException("Texture id must be positive");
        put(texture, new Allocation(0L, false));
        allocations++;
        unknownFormats++;
    }

    String drainSummary() {
        String summary = "textureMemory{liveBytes=" + liveBytes
                + ",peakBytes=" + peakBytes
                + ",live2d=" + (live.size() - externalTextures)
                + ",externalNames=" + externalTextures
                + ",allocations=" + allocations
                + ",deletions=" + deletions
                + ",unknownFormats=" + unknownFormats
                + ",unknownDeletes=" + unknownDeletes + "}";
        allocations = deletions = unknownDeletes = unknownFormats = 0L;
        return summary;
    }

    void invalidateAll() {
        live.clear();
        liveBytes = 0L;
        externalTextures = 0;
    }

    private static long saturatedMultiply(long a, long b) {
        if (a == 0L || b == 0L) return 0L;
        if (a > Long.MAX_VALUE / b) return Long.MAX_VALUE;
        return a * b;
    }

    private static long saturatedAdd(long a, long b) {
        if (Long.MAX_VALUE - a < b) return Long.MAX_VALUE;
        return a + b;
    }
}
