#ifndef MOTIONFG_VULKAN_MEMORY_TYPE_H
#define MOTIONFG_VULKAN_MEMORY_TYPE_H
#include <stdint.h>

/* Vulkan's memoryTypeBits is a 32-bit allowlist. Prefer a matching local
 * memory type, never manufacture a type outside the imported buffer's mask. */
static inline int motionfg_memory_type(uint32_t allowed, uint32_t count,
        const uint32_t *flags, uint32_t preferred) {
    if (!flags || count == 0 || count > 32) return -1;
    int fallback = -1;
    for (uint32_t i = 0; i < count; ++i) {
        if (!(allowed & (UINT32_C(1) << i))) continue;
        if (fallback < 0) fallback = (int)i;
        if ((flags[i] & preferred) == preferred) return (int)i;
    }
    return fallback;
}
#endif
