#ifndef MOTIONFG_VULKAN_SUBMISSION_TRACKER_H
#define MOTIONFG_VULKAN_SUBMISSION_TRACKER_H
#include "frame_lease.h"

/* Single owner thread. Initialize once with {0}. The adapter uses the
 * embedded pool for adoption/acquire/return, and ONLY this tracker for GPU
 * transitions. A nonzero fence key names an exact backend fence instance;
 * no resetting/reusing/destroying it while registered. No Vulkan calls here. */
enum motionfg_submission_state {
    MOTIONFG_SUBMISSION_FREE = 0, MOTIONFG_SUBMISSION_RESERVED,
    MOTIONFG_SUBMISSION_SENT, MOTIONFG_SUBMISSION_QUARANTINED
};
struct motionfg_submission {
    uint64_t ticket, fence_key;
    enum motionfg_submission_state state;
};
struct motionfg_submission_tracker {
    struct motionfg_lease_pool leases;
    struct motionfg_submission slots[MOTIONFG_LEASE_CAPACITY];
};
typedef enum motionfg_fence_state (*motionfg_completion_query)(void *, uint64_t);

static inline struct motionfg_submission *motionfg_submission_find(
        struct motionfg_submission_tracker *tracker, uint64_t ticket) {
    if (!tracker || !ticket) return NULL;
    for (unsigned i = 0; i < MOTIONFG_LEASE_CAPACITY; ++i) {
        struct motionfg_submission *s = &tracker->slots[i];
        if (s->state != MOTIONFG_SUBMISSION_FREE && s->ticket == ticket) return s;
    }
    return NULL;
}

/* Call before queue submission. A unique, unsignalled fence must already
 * exist; the adapter is responsible for its initial state and lifetime. */
static inline int motionfg_submission_reserve(struct motionfg_submission_tracker *tracker,
        uint64_t ticket, uint64_t fence_key) {
    if (!tracker || !ticket || !fence_key) return 0;
    struct motionfg_submission *free_slot = NULL;
    for (unsigned i = 0; i < MOTIONFG_LEASE_CAPACITY; ++i) {
        struct motionfg_submission *s = &tracker->slots[i];
        if (s->state == MOTIONFG_SUBMISSION_FREE) {
            if (!free_slot) free_slot = s;
        } else if (s->ticket == ticket || s->fence_key == fence_key) return 0;
    }
    if (!free_slot || !motionfg_lease_begin_gpu(&tracker->leases, ticket)) return 0;
    *free_slot = (struct motionfg_submission){ticket, fence_key, MOTIONFG_SUBMISSION_RESERVED};
    return 1;
}

/* Call once with the outcome of this exact queue submission. A failure or
 * uncertain result quarantines both registrations; no unsafe rollback. */
static inline int motionfg_submission_sent(struct motionfg_submission_tracker *tracker,
        uint64_t ticket, int success) {
    struct motionfg_submission *s = motionfg_submission_find(tracker, ticket);
    if (!s || s->state != MOTIONFG_SUBMISSION_RESERVED) return 0;
    if (success == 1) s->state = MOTIONFG_SUBMISSION_SENT;
    else {
        s->state = MOTIONFG_SUBMISSION_QUARANTINED;
        motionfg_lease_observe_gpu(&tracker->leases, ticket, MOTIONFG_FENCE_ERROR);
    }
    return 1;
}

/* Query only the registered fence after confirmed submission. The callback
 * must map the key to that exact backend fence and return a real status.
 * READY releases the association, not the image lease; take it separately.
 * On error retain association and image pending proven safe teardown. */
static inline int motionfg_submission_poll(struct motionfg_submission_tracker *tracker,
        uint64_t ticket, motionfg_completion_query query, void *context) {
    struct motionfg_submission *s = motionfg_submission_find(tracker, ticket);
    if (!s || s->state != MOTIONFG_SUBMISSION_SENT || !query) return 0;
    enum motionfg_fence_state observed = query(context, s->fence_key);
    if (observed == MOTIONFG_FENCE_PENDING) return 1;
    if (observed == MOTIONFG_FENCE_READY &&
            motionfg_lease_observe_gpu(&tracker->leases, ticket, MOTIONFG_FENCE_READY)) {
        *s = (struct motionfg_submission){0};
    } else {
        s->state = MOTIONFG_SUBMISSION_QUARANTINED;
        motionfg_lease_observe_gpu(&tracker->leases, ticket, MOTIONFG_FENCE_ERROR);
    }
    return 1;
}
#endif
