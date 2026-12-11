#include "frame_lease.h"
#include <assert.h>
#include <stdio.h>

static int status;
static int query(int fd, struct sync_file_info *info) {
    assert(fd == 10 || fd == 11);
    info->num_fences = 1;
    info->status = status;
    return 0;
}
int main(void) {
    struct motionfg_lease_pool pool = {0};
    struct motionfg_lease_return out = {0};
    int a, b, c, d;
    assert(!motionfg_lease_adopt(&pool, NULL, -1));
    assert(!motionfg_lease_adopt(&pool, &a, -2));
    uint64_t x = motionfg_lease_adopt(&pool, &a, 10);
    assert(x == 1);
    assert(!motionfg_lease_adopt(&pool, &a, -1));
    assert(!motionfg_lease_adopt(&pool, &b, 10));
    uint64_t y = motionfg_lease_adopt(&pool, &b, -1);
    uint64_t z = motionfg_lease_adopt(&pool, &c, 11);
    assert(y == 2 && z == 3);
    assert(!motionfg_lease_adopt(&pool, &d, -1));
    assert(!motionfg_lease_begin_gpu(&pool, x));
    assert(!motionfg_lease_take(&pool, x, 0, &out));
    assert(motionfg_lease_poll_acquire_with_query(&pool, x, query));
    assert(!motionfg_lease_begin_gpu(&pool, x));
    status = 1;
    assert(motionfg_lease_poll_acquire_with_query(&pool, x, query));
    assert(!motionfg_lease_poll_acquire_with_query(&pool, x, query));
    assert(motionfg_lease_begin_gpu(&pool, x));
    assert(!motionfg_lease_begin_gpu(&pool, x));
    assert(!motionfg_lease_take(&pool, x, 1, &out));
    assert(motionfg_lease_observe_gpu(&pool, x, MOTIONFG_FENCE_PENDING));
    assert(!motionfg_lease_take(&pool, x, 1, &out));
    assert(motionfg_lease_observe_gpu(&pool, x, MOTIONFG_FENCE_READY));
    assert(motionfg_lease_take(&pool, x, 0, &out));
    assert(out.image == &a && out.acquire_fd == 10 && !out.preserve_acquire);
    assert(!motionfg_lease_take(&pool, x, 1, &out));
    uint64_t w = motionfg_lease_adopt(&pool, &d, 10);
    assert(w == 4);
    assert(!motionfg_lease_observe_gpu(&pool, x, MOTIONFG_FENCE_READY));
    assert(!motionfg_lease_begin_gpu(&pool, x));
    assert(!motionfg_lease_take(&pool, w, 0, &out));
    assert(motionfg_lease_take(&pool, w, 1, &out));
    assert(out.image == &d && out.acquire_fd == 10 && out.preserve_acquire);
    status = -1;
    assert(motionfg_lease_poll_acquire_with_query(&pool, z, query));
    assert(!motionfg_lease_begin_gpu(&pool, z));
    assert(!motionfg_lease_take(&pool, z, 0, &out));
    assert(motionfg_lease_take(&pool, z, 1, &out));
    assert(out.image == &c && out.acquire_fd == 11 && out.preserve_acquire);
    assert(motionfg_lease_poll_acquire(&pool, y));
    assert(motionfg_lease_begin_gpu(&pool, y));
    assert(motionfg_lease_observe_gpu(&pool, y, MOTIONFG_FENCE_ERROR));
    assert(!motionfg_lease_take(&pool, y, 1, &out));
    assert(!motionfg_lease_observe_gpu(&pool, y, MOTIONFG_FENCE_READY));
    uint64_t q = motionfg_lease_adopt(&pool, &a, -1);
    assert(q == 5 && motionfg_lease_poll_acquire(&pool, q));
    assert(motionfg_lease_take(&pool, q, 0, &out));
    assert(out.image == &a && out.acquire_fd == -1 && !out.preserve_acquire);
    pool.last_ticket = UINT64_MAX - 1;
    q = motionfg_lease_adopt(&pool, &a, -1);
    assert(q == UINT64_MAX);
    assert(!motionfg_lease_adopt(&pool, &c, -1));
    assert(motionfg_lease_take(&pool, q, 1, &out));
    assert(!motionfg_lease_adopt(&pool, &c, -1));
    puts("frame_lease: all assertions passed");
    return 0;
}
