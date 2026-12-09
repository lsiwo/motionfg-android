#include <assert.h>
#include <stdio.h>
#include "memory_type.h"

int main(void) {
    uint32_t flags[32] = {0};
    flags[1] = 1;
    flags[31] = 1;
    assert(motionfg_memory_type(3, 32, flags, 1) == 1);
    assert(motionfg_memory_type(1, 32, flags, 1) == 0);
    assert(motionfg_memory_type(UINT32_C(1) << 31, 32, flags, 1) == 31);
    assert(motionfg_memory_type(UINT32_C(1) << 31, 31, flags, 1) == -1);
    assert(motionfg_memory_type(0, 32, flags, 1) == -1);
    assert(motionfg_memory_type(1, 0, flags, 1) == -1);
    assert(motionfg_memory_type(1, 33, flags, 1) == -1);
    assert(motionfg_memory_type(1, 32, NULL, 1) == -1);
    for (uint32_t i = 0; i < 32; ++i)
        assert(motionfg_memory_type(UINT32_C(1) << i, 32, flags, 1) == (int)i);
    puts("memory_type: 40 assertions passed");
    return 0;
}
