package dev.lsiwo.motionfg;

/**
 * Tracks the dimensions of an immutable texture allocation.
 * Dimensions are committed only after every allocation and framebuffer check succeeds.
 */
final class GlTextureSizeState {
    private int width;
    private int height;

    boolean matches(int requestedWidth, int requestedHeight) {
        return width > 0 && height > 0
                && width == requestedWidth && height == requestedHeight;
    }

    void commit(int allocatedWidth, int allocatedHeight) {
        if (allocatedWidth <= 0 || allocatedHeight <= 0) {
            throw new IllegalArgumentException("Texture dimensions must be positive");
        }
        width = allocatedWidth;
        height = allocatedHeight;
    }

    void invalidate() {
        width = 0;
        height = 0;
    }

    int width() { return width; }
    int height() { return height; }

    boolean isValid() { return width > 0 && height > 0; }
}
