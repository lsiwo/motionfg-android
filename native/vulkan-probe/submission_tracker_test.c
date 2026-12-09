#include "submission_tracker.h"
#include <assert.h>
#include <stdio.h>

struct fake_backend { uint64_t key; enum motionfg_fence_state state; unsigned calls; };
static enum motionfg_fence_state query(void *context, uint64_t key) {
    struct fake_backend *backend = context;
    assert(key == backend->key);
    ++backend->calls;
    return backend->state;
}
static uint64_t adopt_ready(struct motionfg_submission_tracker *tracker, void *image) {
    uint64_t ticket = motionfg_lease_adopt(&tracker->leases, image, -1);
    assert(ticket && motionfg_lease_poll_acquire(&tracker->leases, ticket));
    return ticket;
}
int main(void) {
    struct motionfg_submission_tracker tracker = {0};
    struct motionfg_lease_return out = {0};
    struct fake_backend a = {101, MOTIONFG_FENCE_PENDING, 0};
    struct fake_backend b = {202, MOTIONFG_FENCE_READY, 0};
    int images[4] = {0};
    uint64_t x = adopt_ready(&tracker, &images[0]);
    uint64_t y = adopt_ready(&tracker, &images[1]);
    uint64_t z = adopt_ready(&tracker, &images[2]);
    assert(!motionfg_submission_reserve(&tracker, x, 0));
    assert(motionfg_submission_reserve(&tracker, x, a.key));
    assert(!motionfg_submission_reserve(&tracker, x, b.key));
    assert(!motionfg_submission_reserve(&tracker, y, a.key));
    assert(motionfg_submission_reserve(&tracker, y, b.key));
    assert(!motionfg_submission_poll(&tracker, x, query, &a));
    assert(a.calls == 0);
    assert(!motionfg_lease_take(&tracker.leases, x, 1, &out));
    assert(motionfg_submission_sent(&tracker, x, 1));
    assert(!motionfg_submission_sent(&tracker, x, 1));
    assert(motionfg_submission_sent(&tracker, y, 1));
    assert(!motionfg_submission_poll(&tracker, x, NULL, &a));
    assert(motionfg_submission_poll(&tracker, x, query, &a));
    assert(a.calls == 1 && !motionfg_lease_take(&tracker.leases, x, 1, &out));
    assert(motionfg_submission_poll(&tracker, y, query, &b));
    assert(b.calls == 1 && motionfg_lease_take(&tracker.leases, y, 0, &out));
    assert(out.image == &images[1]);
    assert(!motionfg_submission_poll(&tracker, y, query, &b));
    assert(!motionfg_lease_take(&tracker.leases, x, 1, &out));
    /* Reuse a completed key only after the backend has reset its fence. */
    b.state = MOTIONFG_FENCE_PENDING;
    assert(motionfg_submission_reserve(&tracker, z, b.key));
    assert(motionfg_submission_sent(&tracker, z, 1));
    assert(!motionfg_submission_poll(&tracker, y, query, &b));
    assert(motionfg_submission_poll(&tracker, z, query, &b));
    assert(!motionfg_lease_take(&tracker.leases, z, 1, &out));
    b.state = MOTIONFG_FENCE_ERROR;
    assert(motionfg_submission_poll(&tracker, z, query, &b));
    assert(!motionfg_submission_poll(&tracker, z, query, &b));
    assert(!motionfg_lease_take(&tracker.leases, z, 1, &out));
    a.state = MOTIONFG_FENCE_READY;
    assert(motionfg_submission_poll(&tracker, x, query, &a));
    assert(motionfg_lease_take(&tracker.leases, x, 0, &out));
    assert(out.image == &images[0]);
    uint64_t w = adopt_ready(&tracker, &images[3]);
    assert(!motionfg_submission_reserve(&tracker, w, b.key));
    assert(motionfg_submission_reserve(&tracker, w, a.key));
    assert(motionfg_submission_sent(&tracker, w, 0));
    assert(!motionfg_submission_poll(&tracker, w, query, &a));
    assert(!motionfg_lease_take(&tracker.leases, w, 1, &out));
    assert(a.calls == 2 && b.calls == 3);
    uint64_t v = adopt_ready(&tracker, &images[0]);
    assert(!motionfg_submission_reserve(&tracker, v, a.key));
    assert(!motionfg_submission_reserve(&tracker, v, b.key));
    assert(motionfg_submission_reserve(&tracker, v, 303));
    assert(motionfg_submission_sent(&tracker, v, 1));
    struct fake_backend malformed = {303, (enum motionfg_fence_state)2, 0};
    assert(motionfg_submission_poll(&tracker, v, query, &malformed));
    assert(!motionfg_lease_take(&tracker.leases, v, 1, &out));
    assert(!motionfg_submission_poll(&tracker, v, query, &malformed));
    puts("submission_tracker: all assertions passed; simulated backend completion only");
    return 0;
}
