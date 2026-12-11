#include "acquire_fence.h"
#include <assert.h>
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <unistd.h>

static int calls, result, status;
static unsigned int count;
static int query(int fd, struct sync_file_info *info) {
    assert(fd == 42);
    assert(info->num_fences == 0 && info->sync_fence_info == 0);
    ++calls;
    info->status = status;
    info->num_fences = count;
    return result;
}

int main(void) {
    assert(motionfg_acquire_fence_with_query(-1, query) == MOTIONFG_FENCE_READY);
    assert(motionfg_acquire_fence_with_query(-2, query) == MOTIONFG_FENCE_ERROR);
    assert(calls == 0);
    assert(motionfg_acquire_fence_with_query(42, NULL) == MOTIONFG_FENCE_ERROR);
    count = 1;
    assert(motionfg_acquire_fence_with_query(42, query) == MOTIONFG_FENCE_PENDING);
    status = 1;
    assert(motionfg_acquire_fence_with_query(42, query) == MOTIONFG_FENCE_READY);
    status = -EIO;
    assert(motionfg_acquire_fence_with_query(42, query) == MOTIONFG_FENCE_ERROR);
    status = 2;
    assert(motionfg_acquire_fence_with_query(42, query) == MOTIONFG_FENCE_ERROR);
    status = 1; count = 0;
    assert(motionfg_acquire_fence_with_query(42, query) == MOTIONFG_FENCE_ERROR);
    count = 1; result = -1;
    assert(motionfg_acquire_fence_with_query(42, query) == MOTIONFG_FENCE_ERROR);
    assert(calls == 6);

    /* Real ioctl negative cases. Even a readable non-fence FD must fail.
     * The helper must not consume or close the caller-owned descriptor. */
    int fds[2];
    assert(pipe(fds) == 0);
    assert(write(fds[1], "x", 1) == 1);
    assert(motionfg_acquire_fence(fds[0]) == MOTIONFG_FENCE_ERROR);
    assert(fcntl(fds[0], F_GETFD) != -1);
    char byte = 0;
    assert(read(fds[0], &byte, 1) == 1 && byte == 'x');
    assert(close(fds[0]) == 0);
    assert(motionfg_acquire_fence(fds[0]) == MOTIONFG_FENCE_ERROR);
    assert(close(fds[1]) == 0);
    assert(motionfg_acquire_fence(-1) == MOTIONFG_FENCE_READY);
    puts("acquire_fence: all assertions passed (mocked sync status + real invalid-FD ioctl)");
    return 0;
}
