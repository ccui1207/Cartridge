#include "ArmCpuFeatures.h"

#if defined(__aarch64__) && (defined(__ANDROID__) || defined(__linux__))
#include <sys/auxv.h>

#ifndef HWCAP_FPHP
#define HWCAP_FPHP (1UL << 9)
#endif
#ifndef HWCAP_ASIMDDP
#define HWCAP_ASIMDDP (1UL << 20)
#endif
#ifndef HWCAP2_I8MM
#define HWCAP2_I8MM (1UL << 13)
#endif
#endif

extern "C" int cartridge_has_arm_i8mm(void) {
#if defined(__aarch64__) && (defined(__ANDROID__) || defined(__linux__))
    static const int cached = []() -> int {
        const unsigned long hwcap = getauxval(AT_HWCAP);
        const unsigned long hwcap2 = getauxval(AT_HWCAP2);
        const bool has_fp16 = (hwcap & HWCAP_FPHP) != 0;
        const bool has_dotprod = (hwcap & HWCAP_ASIMDDP) != 0;
        const bool has_i8mm = (hwcap2 & HWCAP2_I8MM) != 0;
        return (has_fp16 && has_dotprod && has_i8mm) ? 1 : 0;
    }();
    return cached;
#else
    return 0;
#endif
}
