#ifndef MOTIONFG_VULKAN_FRAME_LEASE_H
#define MOTIONFG_VULKAN_FRAME_LEASE_H
#include <stdint.h>
#include <stddef.h>
#include "acquire_fence.h"

/* Single-owner-thread reference for at most three acquired images. The caller
 * transfers the opaque image lease and acquire FD on successful adoption.
 * This component never closes FDs, deletes images or submits GPU commands.
 * Initialize once with {0}; never reset/reinitialize a live pool. */
#define MOTIONFG_LEASE_CAPACITY 3u

enum motionfg_lease_state {
    MOTIONFG_LEASE_FREE = 0, MOTIONFG_LEASE_ACQUIRED, MOTIONFG_LEASE_READY,
    MOTIONFG_LEASE_REJECTED, MOTIONFG_LEASE_IN_FLIGHT,
    MOTIONFG_LEASE_COMPLETE, MOTIONFG_LEASE_QUARANTINED
};
struct motionfg_lease {
    uint64_t ticket;
    void *image;
    int acquire_fd;
    enum motionfg_lease_state state;
};
struct motionfg_lease_pool {
    uint64_t last_ticket;
    struct motionfg_lease slots[MOTIONFG_LEASE_CAPACITY];
};
struct motionfg_lease_return {
    void *image;
    int acquire_fd;
    /* True: return to producer preserving original acquire dependency;
     * never treat as immediately reusable or as a completed GPU image. */
    int preserve_acquire;
};

static inline struct motionfg_lease *motionfg_lease_find(
        struct motionfg_lease_pool *pool, uint64_t ticket) {
    if (!pool || !ticket) return NULL;
    for (unsigned i = 0; i < MOTIONFG_LEASE_CAPACITY; ++i)
        if (pool->slots[i].state != MOTIONFG_LEASE_FREE &&
                pool->slots[i].ticket == ticket) return &pool->slots[i];
    return NULL;
}

/* 0 means no adoption; caller retains both resources. No eviction, no wrap. */
static inline uint64_t motionfg_lease_adopt(struct motionfg_lease_pool *pool,
        void *image, int acquire_fd) {
    if (!pool || !image || acquire_fd < -1 || pool->last_ticket == UINT64_MAX)
        return 0;
    struct motionfg_lease *free_slot = NULL;
    for (unsigned i = 0; i < MOTIONFG_LEASE_CAPACITY; ++i) {
        struct motionfg_lease *s = &pool->slots[i];
        if (s->state == MOTIONFG_LEASE_FREE) {
            if (!free_slot) free_slot = s;
        } else if (s->image == image || (acquire_fd >= 0 && s->acquire_fd == acquire_fd)) {
            return 0;
        }
    }
    if (!free_slot) return 0;
    *free_slot = (struct motionfg_lease){++pool->last_ticket, image, acquire_fd,
        MOTIONFG_LEASE_ACQUIRED};
    return free_slot->ticket;
}

/* Observe actual acquire status on the owned FD, using a single kernel query. */
static inline int motionfg_lease_poll_acquire_with_query(struct motionfg_lease_pool *pool,
        uint64_t ticket, motionfg_fence_query query) {
    struct motionfg_lease *s = motionfg_lease_find(pool, ticket);
    if (!s || s->state != MOTIONFG_LEASE_ACQUIRED) return 0;
    enum motionfg_fence_state state = motionfg_acquire_fence_with_query(s->acquire_fd, query);
    if (state == MOTIONFG_FENCE_READY) s->state = MOTIONFG_LEASE_READY;
    else if (state != MOTIONFG_FENCE_PENDING) s->state = MOTIONFG_LEASE_REJECTED;
    return 1;
}
static inline int motionfg_lease_poll_acquire(struct motionfg_lease_pool *pool, uint64_t ticket) {
    return motionfg_lease_poll_acquire_with_query(pool, ticket, motionfg_query_sync_file);
}

/* Reserve BEFORE submission. If submission outcome is uncertain, retain
 * the lease until confirmed completion; never roll back to READY. */
static inline int motionfg_lease_begin_gpu(struct motionfg_lease_pool *pool, uint64_t ticket) {
    struct motionfg_lease *s = motionfg_lease_find(pool, ticket);
    if (!s || s->state != MOTIONFG_LEASE_READY) return 0;
    s->state = MOTIONFG_LEASE_IN_FLIGHT;
    return 1;
}

/* Caller must observe completion of THIS submission, not a different fence.
 * Error quarantines the lease; recovery requires an external teardown proof.
 * Pending and invalid observations never authorize a return. */
static inline int motionfg_lease_observe_gpu(struct motionfg_lease_pool *pool,
        uint64_t ticket, enum motionfg_fence_state observed) {
    struct motionfg_lease *s = motionfg_lease_find(pool, ticket);
    if (!s || s->state != MOTIONFG_LEASE_IN_FLIGHT) return 0;
    if (observed == MOTIONFG_FENCE_READY) s->state = MOTIONFG_LEASE_COMPLETE;
    else if (observed != MOTIONFG_FENCE_PENDING) s->state = MOTIONFG_LEASE_QUARANTINED;
    return 1;
}

/* Return ownership exactly once. Pending/rejected images may only be handed
 * back if the caller can preserve the original acquire dependency; the
 * actual Android return adapter is deliberately not implemented here. */
static inline int motionfg_lease_take(struct motionfg_lease_pool *pool,
        uint64_t ticket, int can_preserve_acquire, struct motionfg_lease_return *out) {
    struct motionfg_lease *s = motionfg_lease_find(pool, ticket);
    if (!s || !out) return 0;
    int preserve = s->state == MOTIONFG_LEASE_ACQUIRED || s->state == MOTIONFG_LEASE_REJECTED;
    if (preserve ? !can_preserve_acquire :
            (s->state != MOTIONFG_LEASE_READY && s->state != MOTIONFG_LEASE_COMPLETE)) return 0;
    *out = (struct motionfg_lease_return){s->image, s->acquire_fd, preserve};
    *s = (struct motionfg_lease){0};
    return 1;
}
#endif
