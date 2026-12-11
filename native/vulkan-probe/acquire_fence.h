#ifndef MOTIONFG_VULKAN_ACQUIRE_FENCE_H
#define MOTIONFG_VULKAN_ACQUIRE_FENCE_H

#include <linux/sync_file.h>
#include <sys/ioctl.h>

/* Borrowed acquire fence: -1 means no fence to wait for. Never consumes the
 * descriptor, never waits for the producer, and never grants ownership of
 * the AHardwareBuffer. A real GPU import still needs ownership barriers. */
enum motionfg_fence_state {
    MOTIONFG_FENCE_ERROR = -1,
    MOTIONFG_FENCE_PENDING = 0,
    MOTIONFG_FENCE_READY = 1
};

typedef int (*motionfg_fence_query)(int, struct sync_file_info *);

static inline int motionfg_query_sync_file(int fd, struct sync_file_info *info) {
    return ioctl(fd, SYNC_IOC_FILE_INFO, info);
}

/* Separate query for deterministic tests; production uses the kernel ioctl.
 * Any failure (including EINTR) is fail closed for this observation. */
static inline enum motionfg_fence_state motionfg_acquire_fence_with_query(
        int fd, motionfg_fence_query query) {
    if (fd == -1) return MOTIONFG_FENCE_READY;
    if (fd < -1 || !query) return MOTIONFG_FENCE_ERROR;
    struct sync_file_info info = {0};
    if (query(fd, &info) != 0 || info.num_fences == 0)
        return MOTIONFG_FENCE_ERROR;
    if (info.status == 1) return MOTIONFG_FENCE_READY;
    if (info.status == 0) return MOTIONFG_FENCE_PENDING;
    return MOTIONFG_FENCE_ERROR;
}

static inline enum motionfg_fence_state motionfg_acquire_fence(int fd) {
    return motionfg_acquire_fence_with_query(fd, motionfg_query_sync_file);
}
#endif
